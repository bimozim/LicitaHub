package br.com.licitahub.simulation;

import br.com.licitahub.business.SimulationWorkspaceAccess;
import br.com.licitahub.business.SimulationWorkspaceAccess.Scope;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import static br.com.licitahub.simulation.Simulation.*;

@Service
@Transactional
class SimulationService {
    private final JdbcClient db;
    private final SimulationWorkspaceAccess access;
    private final JsonMapper json;
    private final ProcurementSimulationSource procurements;
    private final TransactionTemplate transactions;

    SimulationService(JdbcClient db, SimulationWorkspaceAccess access, JsonMapper json,
                      ProcurementSimulationSource procurements,
                      org.springframework.transaction.PlatformTransactionManager transactionManager) {
        this.db = db;
        this.access = access;
        this.json = json;
        this.procurements = procurements;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    private static String scopeColumn(Scope scope) {
        return scope.personal() ? "personal_workspace_id" : "business_id";
    }

    br.com.licitahub.business.SimulationWorkspaceAccess.FinancialVisibility financialVisibility(UUID user, UUID workspace) {
        return access.financialVisibility(user, workspace);
    }

    @Transactional(readOnly=true)
    History history(UUID user, UUID workspace, String search, Status status, Mode mode, int page, int size) {
        var scope = access.resolve(user, workspace, false);
        if (page < 0 || size < 1 || size > 50 || search.length() > 160) throw invalid();
        String where = " FROM bid_simulations WHERE " + scopeColumn(scope) + "=:workspace"
                + " AND strpos(lower(title),lower(:search))>0"
                + (status == null ? "" : " AND status=:status") + (mode == null ? "" : " AND mode=:mode");
        var params = new java.util.HashMap<String,Object>();
        params.put("workspace", workspace);
        params.put("search", search.strip());
        if (mode != null) params.put("mode", mode.name());
        if (status != null) params.put("status", status.name());
        long total = db.sql("SELECT count(*)" + where).params(params).query(Long.class).single();
        var items = db.sql("SELECT id,title,mode,status,version,updated_at" + where
                + " ORDER BY updated_at DESC,id LIMIT :size OFFSET :offset").params(params)
                .param("size", size).param("offset", (long) page * size).query((rs,n) -> summary(rs)).list();
        return new History(items,total);
    }

    @Transactional(readOnly=true)
    View get(UUID user, UUID workspace, UUID id) {
        return read(access.resolve(user, workspace, false), id);
    }

    private View read(Scope scope, UUID id) {
        return db.sql("SELECT id,title,mode,status,version,updated_at,created_at,details,source_pncp_procurement_id FROM bid_simulations WHERE "
                + scopeColumn(scope) + "=? AND id=?").params(scope.id(),id).query((rs,n) -> {
            var details = json.readValue(rs.getString("details"),Details.class);
            return new View(summary(rs),scope.id(),rs.getObject("created_at",OffsetDateTime.class),details,
                    Pricing.calculate(details),rs.getObject("source_pncp_procurement_id",UUID.class));
        }).optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static Summary summary(ResultSet row) throws SQLException {
        return new Summary(row.getObject("id",UUID.class),row.getString("title"),Mode.valueOf(row.getString("mode")),
                Status.valueOf(row.getString("status")),row.getLong("version"),row.getObject("updated_at",OffsetDateTime.class));
    }

    View create(UUID user, UUID workspace, Input input) {
        var scope = access.resolve(user,workspace,true);
        validate(scope,input);
        return insert(user,scope,withoutInternalCosts(user,workspace,input),null);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    View createFromProcurement(UUID user, UUID workspace, UUID procurementId) {
        var source = procurements.loadForSimulation(procurementId.toString());
        return transactions.execute(ignored -> createFromSeed(user, workspace, UUID.fromString(source.procurementId()), source));
    }

    private View createFromSeed(UUID user, UUID workspace, UUID procurementId, ProcurementSimulationSource.Seed source) {
        var scope = access.resolve(user,workspace,true);
        var importedItems = source.items().stream().filter(i -> i.name() != null && !i.name().isBlank())
                .map(i -> new Item(i.lot(),i.name(),i.quantity(),i.estimatedUnitValue(),java.math.BigDecimal.ZERO,java.math.BigDecimal.ZERO)).toList();
        var details = new Details(Source.PNCP_PUBLIC,source.procedure(),source.object(),
                "Valores publicados pelo PNCP não substituem a conferência no portal oficial.",source.requirements(),
                importedItems,java.math.BigDecimal.ZERO,java.math.BigDecimal.ZERO,java.math.BigDecimal.ZERO,List.of());
        Mode mode = scope.realCompany() ? Mode.COMPANY : Mode.FICTIONAL;
        var input = new Input(mode,source.title(),Status.DRAFT,details,null);
        validate(scope,input);
        return insert(user,scope,input,procurementId);
    }

    private View insert(UUID user, Scope scope, Input input, UUID sourceProcurementId) {
        var id = UUID.randomUUID();
        db.sql("INSERT INTO bid_simulations(id," + scopeColumn(scope) + ",created_by,mode,title,status,details,source_pncp_procurement_id)"
                + " VALUES (?,?,?,?,?,?,CAST(? AS jsonb),?)").params(id,scope.id(),user,input.mode().name(),
                input.title().strip(),input.status().name(),json.writeValueAsString(input.details()),sourceProcurementId).update();
        return read(scope,id);
    }

    View update(UUID user, UUID workspace, UUID id, Input input) {
        var scope = access.resolve(user,workspace,true);
        validate(scope,input);
        if (input.version() == null) throw invalid();
        input=withoutInternalCosts(user,workspace,input);
        int changed = db.sql("UPDATE bid_simulations SET title=?,status=?,details=CAST(? AS jsonb),version=version+1,updated_at=now()"
                + " WHERE " + scopeColumn(scope) + "=? AND id=? AND mode=? AND version=? AND status<>'ARCHIVED'")
                .params(input.title().strip(),input.status().name(),json.writeValueAsString(input.details()),workspace,id,
                        input.mode().name(),input.version()).update();
        return afterWrite(scope,id,changed);
    }

    View duplicate(UUID user, UUID workspace, UUID id) {
        var scope = access.resolve(user,workspace,true);
        var original = read(scope,id);
        String title = original.summary().title();
        return insert(user,scope,new Input(original.summary().mode(),"Cópia · " + title.substring(0,Math.min(150,title.length())),
                Status.DRAFT,original.details(),null),original.sourcePncpProcurementId());
    }

    View archive(UUID user, UUID workspace, UUID id, long version) {
        var scope = access.resolve(user,workspace,true);
        int changed = db.sql("UPDATE bid_simulations SET status='ARCHIVED',version=version+1,updated_at=now() WHERE "
                + scopeColumn(scope) + "=? AND id=? AND version=? AND status<>'ARCHIVED'").params(workspace,id,version).update();
        return afterWrite(scope,id,changed);
    }

    private View afterWrite(Scope scope, UUID id, int changed) {
        var result = read(scope,id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.CONFLICT);
        return result;
    }

    private static void validate(Scope scope, Input input) {
        if (input.mode()==Mode.COMPANY && !scope.realCompany()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (input.status()==Status.ARCHIVED) throw invalid();
        if (input.status()==Status.READY && (input.details().items().isEmpty() || input.details().object().isBlank()
                || input.details().procedure().isBlank())) throw invalid();
    }

    private Input withoutInternalCosts(UUID user,UUID workspace,Input input){
        if(access.canReadFinancialData(user,workspace)) return input;
        Details d=input.details();
        var items=d.items().stream().map(i->new Item(i.lot(),i.name(),i.quantity(),i.estimate(),java.math.BigDecimal.ZERO,i.offer())).toList();
        var safe=new Details(d.source(),d.procedure(),d.object(),d.notes(),d.requirements(),items,java.math.BigDecimal.ZERO,
                java.math.BigDecimal.ZERO,java.math.BigDecimal.ZERO,d.competitors());
        return new Input(input.mode(),input.title(),input.status(),safe,input.version());
    }

    private static ResponseStatusException invalid() { return new ResponseStatusException(HttpStatus.BAD_REQUEST); }
}
