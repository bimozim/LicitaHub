package br.com.licitahub.procurement;

import br.com.licitahub.simulation.ProcurementSimulationSource;
import java.math.BigDecimal;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static br.com.licitahub.procurement.PncpModels.*;
import br.com.licitahub.monitoring.MonitoringQueue;

@Service
public class PncpService implements ProcurementSimulationSource {
    private static final Pattern CONTROL_NUMBER = Pattern.compile("^([A-Z0-9]{14})-1-([0-9]{6})/([0-9]{4})$");
    private static final ZoneId PNCP_ZONE = ZoneId.of("America/Sao_Paulo");
    private static final DateTimeFormatter PNCP_DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private final JdbcClient db;
    private final JsonMapper json;
    private final PncpApiClient api;
    private final MonitoringQueue monitoring;

    public PncpService(JdbcClient db, JsonMapper json, PncpApiClient api, MonitoringQueue monitoring) {
        this.db = db; this.json = json; this.api = api; this.monitoring = monitoring;
    }

    SearchPage search(UUID user, int modality, String uf, String search, LocalDate referenceDate, int page, int size) {
        if (modality < 1 || modality > 13 || page < 0 || size < 1 || size > 50
                || search == null || search.length() > 180 || referenceDate == null
                || referenceDate.isBefore(LocalDate.now(PNCP_ZONE).minusDays(180))
                || referenceDate.isAfter(LocalDate.now(PNCP_ZONE).plusDays(30))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String normalizedUf = uf == null || uf.isBlank() ? null : uf.strip().toUpperCase(java.util.Locale.ROOT);
        if (normalizedUf != null && !normalizedUf.matches("[A-Z]{2}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String query = search.strip().toLowerCase(java.util.Locale.ROOT);
        String where = " FROM pncp_public_procurements WHERE modality_id=:modality"
                + " AND proposal_close_at IS NOT NULL AND proposal_close_at >= now()"
                + " AND (proposal_close_at AT TIME ZONE 'America/Sao_Paulo') < (:referenceDate + 1)"
                + (normalizedUf == null ? "" : " AND uf=:uf")
                + (query.isBlank() ? "" : " AND (to_tsvector('simple', lower(object_text)) @@ plainto_tsquery('simple', lower(:query))"
                + " OR strpos(lower(control_number),:query)>0 OR strpos(lower(coalesce(organization_name,'')),:query)>0)");
        var params = new java.util.HashMap<String,Object>();
        params.put("modality", modality); params.put("referenceDate", referenceDate);
        if (normalizedUf != null) params.put("uf", normalizedUf);
        if (!query.isBlank()) params.put("query", query);
        long total = db.sql("SELECT count(*)" + where).params(params).query(Long.class).single();
        List<ProcurementSummary> results = db.sql("SELECT id,control_number,purchase_number,purchase_year,modality_id,modality_name,object_text,organization_name,municipality_name,uf,estimated_total,proposal_open_at,proposal_close_at,published_on,source_url,fetched_at,raw_data" + where
                        + " ORDER BY proposal_close_at ASC NULLS LAST, published_on DESC NULLS LAST, id LIMIT :size OFFSET :offset")
                .params(params).param("size", size).param("offset", (long) page * size)
                .query((rs, row) -> summary(rs)).list();
        SyncStatus sync = syncStatus(user, modality, normalizedUf);
        boolean stale = "FAILED".equals(sync.state()) || "RETRY_WAIT".equals(sync.state());
        return new SearchPage(results, total, page, size, referenceDate,
                (int)Math.min(total, Integer.MAX_VALUE), stale, sync);
    }

    SyncStatus syncStatus(UUID user, int modality, String uf) {
        boolean administrator = user != null && db.sql("SELECT EXISTS(SELECT 1 FROM platform_admin_users WHERE user_id=? "
                        + "AND (last_sync_requested_at IS NULL OR last_sync_requested_at<=now()-interval '15 minutes'))")
                .param(user).query(Boolean.class).single();
        long catalogRecords = db.sql("SELECT count(*) FROM pncp_public_procurements WHERE modality_id=? AND coalesce(uf,'')=coalesce(?,'')")
                .params(modality, uf).query(Long.class).single();
        var latest = db.sql("SELECT state,next_page,total_pages,imported_records,updated_at,completed_at,next_attempt_at FROM pncp_sync_runs "
                        + "WHERE modality_id=? AND coalesce(uf,'')=coalesce(?,'') ORDER BY created_at DESC LIMIT 1")
                .params(modality, uf).query((rs, row) -> new SyncStatus(rs.getString("state"), rs.getInt("next_page"),
                        rs.getObject("total_pages", Integer.class), rs.getLong("imported_records"), catalogRecords,
                        rs.getObject("updated_at", OffsetDateTime.class), rs.getObject("completed_at", OffsetDateTime.class),
                        rs.getObject("next_attempt_at", OffsetDateTime.class), administrator)).optional();
        if (latest.isPresent()) return latest.get();
        return new SyncStatus("IDLE", 1, null, 0, catalogRecords, null, null, null, administrator);
    }

    @org.springframework.transaction.annotation.Transactional
    public void applySyncPage(UUID runId, int page, int totalPages, List<JsonNode> records) {
        if (page < 1 || totalPages < 0 || (totalPages == 0 && (page != 1 || !records.isEmpty()))
                || (totalPages > 0 && page > totalPages)) {
            throw PncpUnavailableException.invalidResponse();
        }
        Integer currentPage = db.sql("SELECT next_page FROM pncp_sync_runs WHERE id=? AND state='PROCESSING' FOR UPDATE")
                .param(runId).query(Integer.class).optional().orElse(null);
        if (currentPage == null || currentPage != page) return;
        for (JsonNode record : records) {
            UUID changedId = persist(record);
            if (changedId != null) monitoring.procurementChanged(changedId, sha256(write(record)));
        }
        boolean complete = page >= totalPages;
        db.sql("UPDATE pncp_sync_runs SET total_pages=?,imported_records=imported_records+?,next_page=?,state=?,next_attempt_at=now(),last_dispatched_at=NULL,lease_until=NULL,failure_code=NULL,updated_at=now(),completed_at=CASE WHEN ? THEN now() ELSE NULL END WHERE id=?")
                .params(totalPages, records.size(), complete ? page : page + 1,
                        complete ? "COMPLETED" : "QUEUED", complete, runId).update();
        db.sql("UPDATE pncp_sync_control SET lease_until=NULL WHERE id=1").update();
    }

    ProcurementDetail detail(UUID id) {
        var row = db.sql("SELECT * FROM pncp_public_procurements WHERE id=?").param(id)
                .query((rs, n) -> new Stored(summary(rs), rs.getString("raw_data"), rs.getString("items"), rs.getString("documents"))).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Matcher control = CONTROL_NUMBER.matcher(row.summary().controlNumber());
        if (!control.matches()) throw PncpUnavailableException.invalidResponse();
        String cnpj = control.group(1);
        int sequence = Integer.parseInt(control.group(2));
        int year = Integer.parseInt(control.group(3));
        JsonNode itemBody = null;
        JsonNode documentBody = null;
        boolean stale = false;
        try {
            itemBody = api.items(cnpj, year, sequence);
            documentBody = api.documents(cnpj, year, sequence);
        } catch (PncpUnavailableException offline) { stale = true; }
        List<JsonNode> rawItems = collection(itemBody, "itens", "data");
        List<JsonNode> rawDocuments = collection(documentBody, "documentos", "data");
        if (stale) {
            rawItems = collection(read(row.items(), null), "itens", "data");
            rawDocuments = collection(read(row.documents(), null), "documentos", "data");
        }
        JsonNode raw = read(row.raw(), null);
        List<PncpModels.Item> items = rawItems.stream().map(this::item).toList();
        List<Document> documents = rawDocuments.stream().map(this::document).toList();
        String itemsJson = write(itemBody == null ? json.createArrayNode() : itemBody);
        String documentsJson = write(documentBody == null ? json.createArrayNode() : documentBody);
        if (!stale) db.sql("UPDATE pncp_public_procurements SET items=CAST(? AS jsonb),documents=CAST(? AS jsonb),fetched_at=now() WHERE id=?")
                .params(itemsJson, documentsJson, id).update();
        return new ProcurementDetail(row.summary(), text(raw, "informacaoComplementar"),
                text(child(raw, "amparoLegal"), "descricao"), items, documents, "https://pncp.gov.br/app/editais", stale);
    }

    @Override
    public Seed loadForSimulation(String procurementId) {
        UUID id;
        try { id = UUID.fromString(procurementId); }
        catch (RuntimeException invalid) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST); }
        var detail = detail(id);
        List<SimulationSeedItem> seedItems = detail.items().stream()
                .filter(i -> i.quantity() != null && i.quantity().signum() > 0)
                .limit(100)
                .map(i -> new SimulationSeedItem("Lote 1", i.description(), i.quantity(),
                        i.estimatedUnitValue() == null ? BigDecimal.ZERO : i.estimatedUnitValue().max(BigDecimal.ZERO)))
                .toList();
        String requirements = "Fonte: PNCP, contratação " + detail.procurement().controlNumber()
                + ". Custos próprios e valores de oferta devem ser informados pelo usuário."
                + (detail.items().stream().anyMatch(PncpModels.Item::budgetConfidential)
                    ? " O PNCP marcou valores de item como orçamento sigiloso; confirme o valor no edital oficial."
                    : "")
                + (detail.procurement().estimatedTotal() == null ? " Valor global não informado." : "");
        return new Seed(id.toString(), detail.procurement().controlNumber(),
                truncate("Simulação · " + detail.procurement().purchaseNumber() + " · " + detail.procurement().organization(), 160),
                detail.procurement().modality(), detail.procurement().object(), requirements,
                seedItems.stream().map(i -> new ProcurementSimulationSource.Item(i.lot(), i.name(), i.quantity(), i.estimatedUnitValue())).toList());
    }

    private UUID persist(JsonNode value) {
        String control = text(value, "numeroControlePNCP");
        Matcher matcher = control == null ? null : CONTROL_NUMBER.matcher(control);
        if (matcher == null || !matcher.matches()) return null;
        String raw = write(value);
        String sourceUrl = safeHttpUrl(text(value, "linkSistemaOrigem"));
        return db.sql("""
                INSERT INTO pncp_public_procurements(id,control_number,agency_cnpj,purchase_year,purchase_sequence,purchase_number,
                    modality_id,modality_name,object_text,organization_name,municipality_name,uf,estimated_total,
                    proposal_open_at,proposal_close_at,published_on,source_url,raw_data,fetched_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,CAST(? AS jsonb),now())
                ON CONFLICT (control_number) DO UPDATE SET purchase_number=excluded.purchase_number,
                    modality_id=excluded.modality_id,modality_name=excluded.modality_name,object_text=excluded.object_text,
                    organization_name=excluded.organization_name,municipality_name=excluded.municipality_name,uf=excluded.uf,
                    estimated_total=excluded.estimated_total,proposal_open_at=excluded.proposal_open_at,
                    proposal_close_at=excluded.proposal_close_at,published_on=excluded.published_on,
                    source_url=excluded.source_url,raw_data=excluded.raw_data,fetched_at=now()
                WHERE pncp_public_procurements.raw_data IS DISTINCT FROM excluded.raw_data
                RETURNING id
                """)
                .params(UUID.randomUUID(), control, matcher.group(1), Integer.parseInt(matcher.group(3)),
                        Integer.parseInt(matcher.group(2)), text(value, "numeroCompra"), integer(value, "modalidadeId"),
                        text(value, "modalidadeNome"), defaultText(value, "objetoCompra", "Objeto não informado pelo PNCP"),
                        text(child(value, "orgaoEntidade"), "razaosocial"), text(child(value, "unidadeOrgao"), "municipioNome"),
                text(child(value, "unidadeOrgao"), "ufSigla"), decimal(value, "valorTotalEstimado"),
                        dateTime(value, "dataAberturaProposta"), dateTime(value, "dataEncerramentoProposta"),
                        date(value, "dataPublicacaoPncp"), sourceUrl, raw).query(UUID.class).optional().orElse(null);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 indisponível", impossible);
        }
    }

    private ProcurementSummary summary(ResultSet rs) throws SQLException {
        JsonNode raw = jsonTree(rs.getString("raw_data"));
        return new ProcurementSummary(rs.getObject("id", UUID.class), rs.getString("control_number"),
                rs.getString("purchase_number"), rs.getInt("purchase_year"), rs.getInt("modality_id"),
                rs.getString("modality_name"), text(raw, "situacaoCompraNome"), rs.getString("object_text"),
                rs.getString("organization_name"), rs.getString("municipality_name"), rs.getString("uf"),
                rs.getBigDecimal("estimated_total"), rs.getObject("proposal_open_at", OffsetDateTime.class),
                rs.getObject("proposal_close_at", OffsetDateTime.class), rs.getObject("published_on", LocalDate.class),
                rs.getString("source_url"), rs.getObject("fetched_at", OffsetDateTime.class));
    }

    private record Stored(ProcurementSummary summary, String raw, String items, String documents) { }
    private PncpModels.Item item(JsonNode value) {
        return new PncpModels.Item(integer(value, "numeroItem"), text(value, "materialOuServicoNome"), text(value, "descricao"),
                decimal(value, "quantidade"), text(value, "unidadeMedida"), decimal(value, "valorUnitarioEstimado"),
                decimal(value, "valorTotal"), booleanValue(value, "orcamentoSigiloso"),
                text(value, "situacaoCompraItemNome"), text(value, "criterioJulgamentoNome"));
    }
    private Document document(JsonNode value) {
        String url = safeDocumentUrl(text(value, "url"));
        return new Document(integer(value, "sequencialDocumento"), integer(value, "tipoDocumentoId"),
                text(value, "tipoDocumentoNome"), text(value, "titulo"), date(value, "dataPublicacaoPncp"), url);
    }
    private static List<JsonNode> collection(JsonNode root, String primary, String fallback) {
        if (root == null || root.isNull()) return List.of();
        JsonNode array = root.isArray() ? root : root.path(primary).isArray() ? root.path(primary) : root.path(fallback);
        if (!array.isArray()) return List.of();
        List<JsonNode> result = new ArrayList<>(); array.forEach(result::add); return result;
    }
    private static String safeHttpUrl(String value) {
        try { URI uri = URI.create(value == null ? "" : value); return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null ? uri.toString() : null; }
        catch (RuntimeException invalid) { return null; }
    }
    private static String safeDocumentUrl(String value) {
        String url = safeHttpUrl(value);
        if (url == null) return null;
        String host = URI.create(url).getHost().toLowerCase(java.util.Locale.ROOT);
        return host.equals("pncp.gov.br") || host.endsWith(".pncp.gov.br") ? url : null;
    }
    private String write(JsonNode value) { try { return json.writeValueAsString(value); } catch (RuntimeException e) { throw PncpUnavailableException.invalidResponse(); } }
    private JsonNode read(String value, JsonNode fallback) { try { return json.readTree(value); } catch (RuntimeException e) { return fallback; } }
    private JsonNode jsonTree(String value) { try { return json.readTree(value); } catch (RuntimeException e) { return null; } }
    private JsonNode child(JsonNode value, String name) { return value == null ? null : value.path(name); }
    private static String text(JsonNode node, String key) { JsonNode value = node == null ? null : node.get(key); return value == null || value.isNull() || value.isObject() || value.isArray() ? null : value.asText(); }
    private static String defaultText(JsonNode node, String key, String fallback) { String value = text(node,key); return value == null || value.isBlank() ? fallback : value; }
    private static Integer integer(JsonNode node, String key) { JsonNode value = node == null ? null : node.get(key); return value == null || value.isNull() ? null : value.asInt(); }
    private static boolean booleanValue(JsonNode node, String key) { JsonNode value = node == null ? null : node.get(key); return value != null && value.asBoolean(); }
    private static BigDecimal decimal(JsonNode node, String key) { JsonNode value = node == null ? null : node.get(key); return value == null || value.isNull() || !value.isNumber() ? null : value.decimalValue(); }
    private static OffsetDateTime dateTime(JsonNode node, String key) {
        String value = text(node,key); if (value == null || value.isBlank()) return null;
        try { return OffsetDateTime.parse(value).atZoneSameInstant(PNCP_ZONE).toOffsetDateTime(); }
        catch (RuntimeException ignored) { try { return LocalDateTime.parse(value).atZone(PNCP_ZONE).toOffsetDateTime(); } catch (RuntimeException invalid) { return null; } }
    }
    private static LocalDate date(JsonNode node, String key) {
        String value = text(node,key); if (value == null || value.isBlank()) return null;
        try { return LocalDate.parse(value); } catch (RuntimeException ignored) { try { return OffsetDateTime.parse(value).toLocalDate(); } catch (RuntimeException invalid) { return null; } }
    }
    private static String truncate(String value, int size) { return value == null ? "Simulação PNCP" : value.substring(0, Math.min(value.length(), size)); }
}
