package br.com.licitahub.monitoring;

import br.com.licitahub.business.SimulationWorkspaceAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import static br.com.licitahub.monitoring.MonitoringModels.*;

@Service
class MonitoringService implements MonitoringQueue {
    private static final int REASSESSMENT_LIMIT = 200;
    private final JdbcClient db;
    private final SimulationWorkspaceAccess access;
    private final JsonMapper json;
    private final CompatibilityEngine engine = new CompatibilityEngine();
    private final MonitoringEmailPort email;

    MonitoringService(JdbcClient db, SimulationWorkspaceAccess access, JsonMapper json, MonitoringEmailPort email) {
        this.db = db; this.access = access; this.json = json; this.email = email;
    }

    @Override
    @Transactional
    public void procurementChanged(UUID procurementId, String revision) {
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO monitoring_jobs(id,job_type,procurement_id,dedupe_key) VALUES (?,'PROCUREMENT',?,?) ON CONFLICT(dedupe_key) DO NOTHING")
                .params(id, procurementId, "PROCUREMENT:" + procurementId + ":" + revision).update();
    }

    @Transactional(readOnly=true)
    List<Profile> profiles(UUID user, UUID workspace) {
        var scope = access.resolve(user, workspace, false);
        return db.sql("SELECT * FROM monitoring_profiles WHERE " + column(scope.personal()) + "=? ORDER BY updated_at DESC,id")
                .param(workspace).query((rs, n) -> profile(rs, workspace)).list();
    }

    @Transactional
    Profile create(UUID user, UUID workspace, Input input) {
        var scope = access.resolve(user, workspace, true);
        validateInput(input);
        long count = db.sql("SELECT count(*) FROM monitoring_profiles WHERE " + column(scope.personal()) + "=?")
                .param(workspace).query(Long.class).single();
        if (count >= 20) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        UUID id = UUID.randomUUID();
        insertProfile(id, user, workspace, scope.personal(), input);
        if (input.enabled()) queueCatalog(id, workspace, scope.personal());
        return getProfile(id, workspace, scope.personal());
    }

    @Transactional
    Profile update(UUID user, UUID workspace, UUID id, long version, Input input) {
        var scope = access.resolve(user, workspace, true);
        validateInput(input);
        int changed;
        try {
            changed = db.sql("UPDATE monitoring_profiles SET name=?,enabled=?,criteria=CAST(? AS jsonb),weights=CAST(? AS jsonb),minimum_score=?,notify_in_app=?,notify_email=?,notification_frequency=?,updated_at=now(),version=version+1 WHERE id=? AND "
                            + column(scope.personal()) + "=? AND version=?")
                    .params(input.name().strip(), input.enabled(), write(input.criteria()), write(input.weights()), input.minimumScore(),
                            input.notifyInApp(), input.notifyEmail(), input.notificationFrequency().name(), id, workspace, version).update();
        } catch (org.springframework.dao.DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Já existe um perfil com esse nome neste espaço.");
        }
        if (changed == 0) throw new ResponseStatusException(HttpStatus.CONFLICT);
        if (input.enabled()) queueCatalog(id, workspace, scope.personal());
        return getProfile(id, workspace, scope.personal());
    }

    @Transactional
    Profile duplicate(UUID user, UUID workspace, UUID id) {
        var scope = access.resolve(user, workspace, true);
        var source = findProfile(id, workspace, scope.personal()).orElseThrow(() -> notFound());
        long count = db.sql("SELECT count(*) FROM monitoring_profiles WHERE " + column(scope.personal()) + "=?").param(workspace).query(Long.class).single();
        if (count >= 20) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        String copyName = uniqueCopyName(source.name(), workspace, scope.personal());
        UUID copyId = UUID.randomUUID();
        var input = new Input(copyName, false, source.criteria(), source.weights(), source.minimumScore(),
                source.notifyInApp(), source.notifyEmail(), source.notificationFrequency());
        insertProfile(copyId, user, workspace, scope.personal(), input);
        return getProfile(copyId, workspace, scope.personal());
    }

    @Transactional
    void delete(UUID user, UUID workspace, UUID id) {
        var scope = access.resolve(user, workspace, true);
        int deleted = db.sql("DELETE FROM monitoring_profiles WHERE id=? AND " + column(scope.personal()) + "=?")
                .params(id, workspace).update();
        if (deleted == 0) throw notFound();
    }

    @Transactional
    Profile setEnabled(UUID user, UUID workspace, UUID id, boolean enabled) {
        var scope = access.resolve(user, workspace, true);
        int changed = db.sql("UPDATE monitoring_profiles SET enabled=?,updated_at=now(),version=version+1 WHERE id=? AND "
                        + column(scope.personal()) + "=?")
                .params(enabled, id, workspace).update();
        if (changed == 0) throw notFound();
        if (enabled) queueCatalog(id, workspace, scope.personal());
        return getProfile(id, workspace, scope.personal());
    }

    @Transactional(readOnly=true)
    MatchPage matches(UUID user, UUID workspace, UUID profileId, MatchState state, int page, int size) {
        var scope = access.resolve(user, workspace, false);
        checkPage(page, size);
        String where = " FROM monitoring_matches m JOIN monitoring_profiles p ON p.id=m.profile_id WHERE p." + column(scope.personal()) + "=:workspace"
                + (profileId == null ? "" : " AND m.profile_id=:profile") + (state == null ? "" : " AND m.state=:state");
        var params = new java.util.HashMap<String,Object>(); params.put("workspace", workspace);
        if (profileId != null) params.put("profile", profileId); if (state != null) params.put("state", state.name());
        long total = db.sql("SELECT count(*)" + where).params(params).query(Long.class).single();
        List<Match> items = db.sql("SELECT m.id,m.profile_id,p.name AS profile_name,m.procurement_id,m.score,m.reasons::text,m.state,m.evaluated_at," + procurementColumns("q")
                        + " FROM monitoring_matches m JOIN monitoring_profiles p ON p.id=m.profile_id JOIN pncp_public_procurements q ON q.id=m.procurement_id WHERE p." + column(scope.personal()) + "=:workspace"
                        + (profileId == null ? "" : " AND m.profile_id=:profile") + (state == null ? "" : " AND m.state=:state")
                        + " ORDER BY m.score DESC,m.evaluated_at DESC,m.id LIMIT :limit OFFSET :offset")
                .params(params).param("limit", size).param("offset", (long)page * size)
                .query((rs, n) -> new Match(rs.getObject("id", UUID.class), rs.getObject("profile_id", UUID.class), rs.getString("profile_name"),
                        rs.getObject("procurement_id", UUID.class), rs.getInt("score"), readReasons(rs.getString("reasons")),
                        MatchState.valueOf(rs.getString("state")), rs.getObject("evaluated_at", OffsetDateTime.class), procurement(rs))).list();
        return new MatchPage(items, total, page, size);
    }

    @Transactional
    void setMatchState(UUID user, UUID workspace, UUID matchId, MatchState state) {
        var scope = access.resolve(user, workspace, true);
        int changed = db.sql("UPDATE monitoring_matches m SET state=?,evaluated_at=CASE WHEN ?='VIEWED' THEN now() ELSE evaluated_at END "
                        + "FROM monitoring_profiles p WHERE p.id=m.profile_id AND m.id=? AND p." + column(scope.personal()) + "=?")
                .params(state.name(), state.name(), matchId, workspace).update();
        if (changed == 0) throw notFound();
    }

    @Transactional(readOnly=true)
    NotificationInbox notifications(UUID user, UUID workspace, boolean unreadOnly, int page, int size) {
        access.resolve(user, workspace, false); checkPage(page, size);
        String scopeCondition = " AND p." + (isPersonal(workspace) ? "personal_workspace_id" : "business_id") + "=:workspace";
        var params = new java.util.HashMap<String,Object>(); params.put("user", user); params.put("workspace", workspace);
        String where = " FROM monitoring_notifications n JOIN monitoring_profiles p ON p.id=n.profile_id "
                + "WHERE n.recipient_user_id=:user AND n.visible_in_app=true" + scopeCondition;
        String filtered = where + (unreadOnly ? " AND n.read_at IS NULL" : "");
        long total = db.sql("SELECT count(*)" + filtered).params(params).query(Long.class).single();
        long unread = db.sql("SELECT count(*)" + where + " AND n.read_at IS NULL")
                .params(params).query(Long.class).single();
        var items = db.sql("SELECT n.id,n.notification_type,n.title,n.body,n.procurement_id,n.profile_id,n.created_at,n.read_at" + filtered
                        + " ORDER BY n.created_at DESC,n.id LIMIT :limit OFFSET :offset")
                .params(params).param("limit", size).param("offset", (long)page * size)
                .query((rs,n) -> new Notification(rs.getObject("id",UUID.class),rs.getString("notification_type"),rs.getString("title"),rs.getString("body"),
                        rs.getObject("procurement_id",UUID.class),rs.getObject("profile_id",UUID.class),rs.getObject("created_at",OffsetDateTime.class),rs.getObject("read_at",OffsetDateTime.class))).list();
        return new NotificationInbox(items, unread, total, page, size);
    }

    @Transactional
    void markNotification(UUID user, UUID workspace, UUID id, boolean all) {
        access.resolve(user, workspace, false);
        String scope = isPersonal(workspace) ? "personal_workspace_id" : "business_id";
        db.sql("UPDATE monitoring_notifications n SET read_at=coalesce(read_at,now()) FROM monitoring_profiles p WHERE p.id=n.profile_id "
                        + "AND n.visible_in_app=true AND n.recipient_user_id=? AND p." + scope + "=? AND (? OR n.id=?)")
                .params(user, workspace, all, id).update();
    }

    @Transactional
    void processJob(UUID jobId) {
        var job = db.sql("UPDATE monitoring_jobs SET state='PROCESSING',lease_until=now()+interval '2 minutes',attempts=attempts+1,updated_at=now() "
                        + "WHERE id=? AND (state='DISPATCHED' OR (state='PROCESSING' AND (lease_until IS NULL OR lease_until<=now()))) "
                        + "RETURNING job_type,procurement_id,profile_id,attempts")
                .param(jobId).query((rs,n) -> new Job(rs.getString(1),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class),rs.getInt(4))).optional().orElse(null);
        if (job == null) return;
        try {
            evaluate(jobId, job);
            db.sql("UPDATE monitoring_jobs SET state='DONE',lease_until=NULL,updated_at=now() WHERE id=? AND state='PROCESSING'").param(jobId).update();
        } catch (RuntimeException failure) {
            boolean terminal = job.attempts() >= 5;
            long delay = Math.min(300, 5L << Math.min(job.attempts()-1, 6));
            db.sql("UPDATE monitoring_jobs SET state=?,next_attempt_at=now()+(? * interval '1 second'),lease_until=NULL,updated_at=now() WHERE id=?")
                    .params(terminal ? "FAILED" : "RETRY", delay, jobId).update();
        }
    }

    @Transactional
    void enqueueSchedule() {
        // Retries/recovery are handled by the dispatcher; no PNCP request is made here.
        db.sql("UPDATE monitoring_jobs SET state='RETRY',lease_until=NULL,next_attempt_at=now(),updated_at=now() WHERE state IN ('DISPATCHED','PROCESSING') AND lease_until<now()").update();
    }

    private void evaluate(UUID jobId, Job job) {
        Procurement p = db.sql("SELECT " + procurementColumns("q") + " FROM pncp_public_procurements q WHERE q.id=?")
                .param(job.procurementId()).query((rs,n) -> procurement(rs)).optional().orElse(null);
        if (p == null) return;
        List<Profile> profiles = job.profileId() == null
                ? db.sql("SELECT * FROM monitoring_profiles WHERE enabled=true ORDER BY updated_at,id")
                    .query((rs,n) -> profile(rs, profileWorkspaceId(rs))).list()
                : db.sql("SELECT * FROM monitoring_profiles WHERE id=? AND enabled=true")
                    .param(job.profileId()).query((rs,n) -> profile(rs, profileWorkspaceId(rs))).list();
        for (Profile profile : profiles) evaluateProfile(jobId, profile, p);
    }

    private void evaluateProfile(UUID jobId, Profile profile, Procurement procurement) {
        var evaluation = engine.evaluate(profile.criteria(), profile.weights(), procurement);
        if (evaluation.eliminated() || !evaluation.comparable() || evaluation.score() < profile.minimumScore()) {
            db.sql("DELETE FROM monitoring_matches WHERE profile_id=? AND procurement_id=? AND state='NEW'")
                    .params(profile.id(), procurement.id()).update();
            return;
        }
        String reasons = write(evaluation.reasons());
        UUID matchId = UUID.randomUUID();
        Optional<UUID> inserted = db.sql("INSERT INTO monitoring_matches(id,profile_id,procurement_id,score,reasons) VALUES (?,?,?, ?,CAST(? AS jsonb)) "
                        + "ON CONFLICT(profile_id,procurement_id) DO NOTHING RETURNING id")
                .params(matchId, profile.id(), procurement.id(), evaluation.score(), reasons).query(UUID.class).optional();
        if (inserted.isPresent()) {
            if (profile.notifyInApp() || profile.notifyEmail()) notifyWorkspace(jobId, profile, procurement, "NEW_MATCH", "Nova licitação compatível", inserted.get());
        } else {
            UUID existing = db.sql("UPDATE monitoring_matches SET score=?,reasons=CAST(? AS jsonb),evaluated_at=now() WHERE profile_id=? AND procurement_id=? "
                            + "AND (score<>? OR reasons<>CAST(? AS jsonb)) RETURNING id")
                    .params(evaluation.score(), reasons, profile.id(), procurement.id(), evaluation.score(), reasons).query(UUID.class).optional().orElse(null);
            if (existing != null && (profile.notifyInApp() || profile.notifyEmail()))
                notifyWorkspace(jobId, profile, procurement, "MATCH_UPDATED", "Uma licitação compatível foi atualizada", existing);
        }
    }

    private void notifyWorkspace(UUID jobId, Profile profile, Procurement procurement, String type, String title, UUID matchId) {
        String scope = "SELECT user_id FROM personal_workspaces WHERE id=?";
        boolean personal = isPersonal(profile.workspaceId());
        List<UUID> recipients = personal
                ? db.sql(scope).param(profile.workspaceId()).query(UUID.class).list()
                : db.sql("SELECT m.user_id FROM business_memberships m JOIN users u ON u.id=m.user_id WHERE m.business_id=? AND m.state='ACTIVE' AND u.state='ACTIVE'")
                    .param(profile.workspaceId()).query(UUID.class).list();
        String body = truncate(procurement.object(), 450);
        for (UUID recipient : recipients) {
            UUID notificationId = UUID.randomUUID();
            String dedupe = jobId + ":" + profile.id() + ":" + recipient + ":" + type;
            Optional<UUID> inserted = db.sql("INSERT INTO monitoring_notifications(id,recipient_user_id,profile_id,procurement_id,notification_type,dedupe_key,title,body,visible_in_app) "
                            + "VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT(dedupe_key) DO NOTHING RETURNING id")
                    .params(notificationId, recipient, profile.id(), procurement.id(), type, dedupe, title, body, profile.notifyInApp()).query(UUID.class).optional();
            if (inserted.isPresent() && profile.notifyEmail() && profile.notificationFrequency() == Frequency.IMMEDIATE
                    && !isDemo(profile.workspaceId()) && recipient.equals(profileCreatedBy(profile.id()))) {
                db.sql("SELECT email FROM users WHERE id=? AND state='ACTIVE'").param(recipient).query(String.class).optional()
                        .ifPresent(address -> {
                            email.queueMatch(recipient, inserted.get(), address, title + ": " + body, procurement.controlNumber(),
                                    java.time.Instant.now().plusSeconds(3 * 24 * 3600L));
                            db.sql("UPDATE monitoring_notifications SET email_sent_at=now() WHERE id=?").param(inserted.get()).update();
                        });
            }
        }
    }

    private int queueCatalog(UUID profileId, UUID workspace, boolean personal) {
        String col = personal ? "personal_workspace_id" : "business_id";
        long version=db.sql("SELECT version FROM monitoring_profiles WHERE id=? AND "+col+"=?").params(profileId,workspace).query(Long.class).optional().orElse(0L);
        var procurements = db.sql("SELECT id FROM pncp_public_procurements WHERE proposal_close_at>=now() ORDER BY fetched_at DESC,id LIMIT " + REASSESSMENT_LIMIT)
                .query(UUID.class).list();
        for (UUID procurement : procurements) {
            UUID job = UUID.randomUUID();
            db.sql("INSERT INTO monitoring_jobs(id,job_type,procurement_id,profile_id,dedupe_key) "
                            + "SELECT ?,'PROFILE',?,id,? FROM monitoring_profiles WHERE id=? AND " + col + "=? ON CONFLICT(dedupe_key) DO NOTHING")
                    .params(job, procurement, "PROFILE:" + profileId + ":" + version + ":" + procurement, profileId, workspace).update();
        }
        return procurements.size();
    }

    private String uniqueCopyName(String sourceName, UUID workspace, boolean personal) {
        String base = sourceName.length() > 88 ? sourceName.substring(0, 88).stripTrailing() : sourceName;
        String scope = column(personal);
        for (int suffix = 1; suffix <= 20; suffix++) {
            String name = base + (suffix == 1 ? " (cópia)" : " (cópia " + suffix + ")");
            boolean exists = db.sql("SELECT EXISTS(SELECT 1 FROM monitoring_profiles WHERE " + scope + "=? AND lower(name)=lower(?))")
                    .params(workspace, name).query(Boolean.class).single();
            if (!exists) return name;
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "Não foi possível criar outro perfil duplicado com um nome disponível.");
    }

    private void insertProfile(UUID id, UUID user, UUID workspace, boolean personal, Input input) {
        try {
            db.sql("INSERT INTO monitoring_profiles(id," + (personal ? "personal_workspace_id" : "business_id")
                            + ",created_by,name,enabled,criteria,weights,minimum_score,notify_in_app,notify_email,notification_frequency) "
                            + "VALUES (?,?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),?,?,?,?)")
                    .params(id, workspace, user, input.name().strip(), input.enabled(), write(normalize(input.criteria())),
                            write(input.weights()), input.minimumScore(), input.notifyInApp(), input.notifyEmail(), input.notificationFrequency().name()).update();
        } catch (org.springframework.dao.DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Já existe um perfil com esse nome neste espaço.");
        }
    }

    private Profile getProfile(UUID id, UUID workspace, boolean personal) {
        return findProfile(id, workspace, personal).orElseThrow(() -> notFound());
    }

    private Optional<Profile> findProfile(UUID id, UUID workspace, boolean personal) {
        return db.sql("SELECT * FROM monitoring_profiles WHERE id=? AND " + column(personal) + "=?")
                .params(id, workspace).query((rs,n) -> profile(rs, workspace)).optional();
    }

    private Profile profile(java.sql.ResultSet rs, UUID workspace) throws java.sql.SQLException {
        return new Profile(rs.getObject("id",UUID.class),workspace,rs.getString("name"),rs.getBoolean("enabled"),
                json.readValue(rs.getString("criteria"),Criteria.class),json.readValue(rs.getString("weights"),Weights.class),
                rs.getInt("minimum_score"),rs.getBoolean("notify_in_app"),rs.getBoolean("notify_email"),
                Frequency.valueOf(rs.getString("notification_frequency")),rs.getLong("version"),
                rs.getObject("created_at",OffsetDateTime.class),rs.getObject("updated_at",OffsetDateTime.class));
    }

    private UUID profileWorkspaceId(java.sql.ResultSet rs) throws java.sql.SQLException {
        UUID personal = rs.getObject("personal_workspace_id",UUID.class);
        return personal == null ? rs.getObject("business_id",UUID.class) : personal;
    }

    private Procurement procurement(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Procurement(rs.getObject("id",UUID.class),rs.getString("control_number"),rs.getString("purchase_number"),
                rs.getObject("modality_id",Integer.class),rs.getString("modality_name"),rs.getString("object_text"),rs.getString("organization_name"),
                rs.getString("municipality_name"),rs.getString("uf"),rs.getBigDecimal("estimated_total"),rs.getObject("proposal_close_at",OffsetDateTime.class),rs.getString("source_url"));
    }

    private static String procurementColumns(String alias) {
        return alias+".id,"+alias+".control_number,"+alias+".purchase_number,"+alias+".modality_id,"+alias+".modality_name,"+alias+".object_text,"+alias+".organization_name,"+alias+".municipality_name,"+alias+".uf,"+alias+".estimated_total,"+alias+".proposal_close_at,"+alias+".source_url";
    }

    private List<Reason> readReasons(String value) { return json.readValue(value, json.getTypeFactory().constructCollectionType(List.class, Reason.class)); }
    private String write(Object value) { return json.writeValueAsString(value); }
    private static Criteria normalize(Criteria c) {
        return new Criteria(clean(c.requiredKeywords()),clean(c.desiredKeywords()),clean(c.excludedKeywords()),clean(c.segments()),clean(c.cnaes()),
                clean(c.states()),clean(c.municipalities()),c.modalities()==null?List.of():c.modalities(),clean(c.agencies()),c.minimumValue(),c.maximumValue(),c.deadlineWithinDays());
    }
    private static List<String> clean(List<String> values) { return values==null?List.of():values.stream().map(String::strip).filter(s->!s.isEmpty()).distinct().toList(); }
    private static void validateInput(Input input) {
        if (input == null || input.criteria() == null || input.weights() == null || input.notificationFrequency() == null
                || input.criteria().minimumValue()!=null && input.criteria().maximumValue()!=null
                    && input.criteria().minimumValue().compareTo(input.criteria().maximumValue())>0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (input.weights().keywords()+input.weights().location()+input.weights().modality()+input.weights().agency()+input.weights().value()+input.weights().deadline() == 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
    private static void checkPage(int page,int size) { if (page<0 || size<1 || size>50) throw new ResponseStatusException(HttpStatus.BAD_REQUEST); }
    private static String column(boolean personal) { return personal?"personal_workspace_id":"business_id"; }
    private boolean isPersonal(UUID workspace) { return db.sql("SELECT EXISTS(SELECT 1 FROM personal_workspaces WHERE id=?)").param(workspace).query(Boolean.class).single(); }
    private boolean isDemo(UUID workspace) { return db.sql("SELECT EXISTS(SELECT 1 FROM businesses WHERE id=? AND workspace_kind='DEMO')").param(workspace).query(Boolean.class).single(); }
    private UUID profileCreatedBy(UUID id) { return db.sql("SELECT created_by FROM monitoring_profiles WHERE id=?").param(id).query(UUID.class).single(); }
    private static String truncate(String value,int max) { if(value==null)return "Objeto não informado"; return value.length()<=max?value:value.substring(0,max); }
    private static ResponseStatusException notFound() { return new ResponseStatusException(HttpStatus.NOT_FOUND); }
    private record Job(String type,UUID procurementId,UUID profileId,int attempts) { }
}
