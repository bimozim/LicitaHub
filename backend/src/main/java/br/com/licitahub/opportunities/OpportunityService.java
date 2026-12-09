package br.com.licitahub.opportunities;

import br.com.licitahub.business.SimulationWorkspaceAccess;
import br.com.licitahub.business.SimulationWorkspaceAccess.Scope;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import static br.com.licitahub.opportunities.Opportunity.*;

@Service
@Transactional
class OpportunityService {
    private final JdbcClient db;
    private final SimulationWorkspaceAccess access;
    private final JsonMapper json;

    OpportunityService(JdbcClient db, SimulationWorkspaceAccess access, JsonMapper json) {
        this.db=db; this.access=access; this.json=json;
    }

    private static String scopeColumn(Scope scope) { return scope.personal() ? "personal_workspace_id" : "business_id"; }

    SimulationWorkspaceAccess.FinancialVisibility financialVisibility(UUID user, UUID workspace) {
        return access.financialVisibility(user, workspace);
    }

    @Transactional(readOnly=true)
    Page list(UUID user, UUID workspace, String search, Stage stage, UUID responsible, Priority priority,
              Source source, boolean archived, String deadline, Sort sort, int page, int size) {
        Scope scope=access.resolve(user,workspace,false); validatePage(search,page,size);
        String where=where(scope,search,stage,responsible,priority,source,archived,deadline);
        Map<String,Object> params=params(scope,search,stage,responsible,priority,source,archived,deadline);
        long total=db.sql("SELECT count(*) FROM commercial_opportunities o WHERE "+where).params(params).query(Long.class).single();
        List<Summary> items=db.sql(summarySelect()+" WHERE "+where+" ORDER BY "+orderBy(sort)+" LIMIT :limit OFFSET :offset")
                .params(params).param("limit",size).param("offset",(long)page*size).query(this::summary).list();
        return new Page(items,total,page,size);
    }

    @Transactional(readOnly=true)
    Board board(UUID user, UUID workspace, String search, UUID responsible, Priority priority, Source source,
                boolean archived, String deadline) {
        Scope scope=access.resolve(user,workspace,false); validatePage(search,0,1);
        String where=where(scope,search,null,responsible,priority,source,archived,deadline);
        Map<String,Object> params=params(scope,search,null,responsible,priority,source,archived,deadline);
        long total=db.sql("SELECT count(*) FROM commercial_opportunities o WHERE "+where).params(params).query(Long.class).single();
        Map<Stage,Long> counts=new EnumMap<>(Stage.class);
        db.sql("SELECT o.stage,count(*) FROM commercial_opportunities o WHERE "+where+" GROUP BY o.stage").params(params)
                .query((rs,n)->Map.entry(Stage.valueOf(rs.getString(1)),rs.getLong(2))).list().forEach(e->counts.put(e.getKey(),e.getValue()));
        List<Summary> all=db.sql(summarySelect()+" WHERE "+where+" ORDER BY o.stage,o.sort_order,o.updated_at DESC,o.id LIMIT 500")
                .params(params).query(this::summary).list();
        var columns=Arrays.stream(Stage.values()).map(s->new StageColumn(s,all.stream().filter(i->i.stage()==s).toList(),
                counts.getOrDefault(s,0L))).toList();
        return new Board(columns,total,total>all.size());
    }

    View get(UUID user, UUID workspace, UUID id) {
        Scope scope=access.resolve(user,workspace,false);
        return read(scope,id,false);
    }

    @Transactional(readOnly=true)
    List<Assignee> assignees(UUID user,UUID workspace) {
        Scope scope=access.resolve(user,workspace,false);
        if(scope.personal()) return db.sql("SELECT u.id,u.email FROM personal_workspaces p JOIN users u ON u.id=p.user_id WHERE p.id=? AND u.state='ACTIVE'")
                .param(workspace).query((rs,n)->new Assignee(rs.getObject(1,UUID.class),rs.getString(2))).list();
        return db.sql("SELECT u.id,u.email FROM business_memberships m JOIN users u ON u.id=m.user_id WHERE m.business_id=? AND m.state='ACTIVE' AND u.state='ACTIVE' ORDER BY lower(u.email),u.id")
                .param(workspace).query((rs,n)->new Assignee(rs.getObject(1,UUID.class),rs.getString(2))).list();
    }

    View createManual(UUID user, UUID workspace, CreateInput input) {
        Scope scope=access.resolve(user,workspace,true);
        if(input.source()!=Source.MANUAL||input.fields().estimatedValueSource()!=ValueSource.INTERNAL) throw badRequest();
        return insert(user,scope,input.fields(),Source.MANUAL,null,null,null,null,
                input.fields().estimatedValueSource()==null?ValueSource.INTERNAL:input.fields().estimatedValueSource());
    }

    View fromProcurement(UUID user, UUID workspace, UUID procurementId, String itemKey) {
        Scope scope=access.resolve(user,workspace,true);
        var source=db.sql("SELECT id,object_text,organization_name,estimated_total,proposal_close_at FROM pncp_public_procurements WHERE id=?")
                .param(procurementId).query((rs,n)->new Object[]{rs.getObject("id",UUID.class),rs.getString("object_text"),rs.getString("organization_name"),rs.getBigDecimal("estimated_total"),rs.getObject("proposal_close_at",OffsetDateTime.class)})
                .optional().orElseThrow(()->notFound());
        String title=truncate(defaultText((String)source[1],"Contratação PNCP"),160);
        Fields fields=new Fields(title,"Oportunidade originada de contratação pública do PNCP.",defaultText((String)source[2],""),
                (BigDecimal)source[3],ValueSource.OFFICIAL,null,(OffsetDateTime)source[4],null,Priority.MEDIUM,List.of(),"");
        return insert(user,scope,fields,Source.PNCP,procurementId,null,null,normalizeItemKey(itemKey),ValueSource.OFFICIAL);
    }

    View fromMonitoring(UUID user, UUID workspace, UUID matchId, String itemKey) {
        Scope scope=access.resolve(user,workspace,true);
        String column=scopeColumn(scope);
        UUID procurement=db.sql("SELECT m.procurement_id FROM monitoring_matches m JOIN monitoring_profiles p ON p.id=m.profile_id WHERE m.id=? AND p."+column+"=?")
                .params(matchId,workspace).query(UUID.class).optional().orElseThrow(()->notFound());
        return createFromMatch(user,scope,procurement,matchId,itemKey);
    }

    private View createFromMatch(UUID user,Scope scope,UUID procurementId,UUID matchId,String itemKey) {
        var source=db.sql("SELECT object_text,organization_name,estimated_total,proposal_close_at FROM pncp_public_procurements WHERE id=?")
                .param(procurementId).query((rs,n)->new Object[]{rs.getString(1),rs.getString(2),rs.getBigDecimal(3),rs.getObject(4,OffsetDateTime.class)})
                .optional().orElseThrow(()->notFound());
        Fields fields=new Fields(truncate(defaultText((String)source[0],"Contratação monitorada"),160),"Oportunidade criada a partir de correspondência do monitoramento.",
                defaultText((String)source[1],""),(BigDecimal)source[2],ValueSource.OFFICIAL,null,(OffsetDateTime)source[3],null,
                Priority.MEDIUM,List.of(),"");
        return insert(user,scope,fields,Source.MONITORING,procurementId,matchId,null,normalizeItemKey(itemKey),ValueSource.OFFICIAL);
    }

    View fromSimulation(UUID user, UUID workspace, UUID simulationId) {
        Scope scope=access.resolve(user,workspace,true); String column=scopeColumn(scope);
        var row=db.sql("SELECT id,title,details,source_pncp_procurement_id FROM bid_simulations WHERE "+column+"=? AND id=? AND status<>'ARCHIVED'")
                .params(workspace,simulationId).query((rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getObject(4,UUID.class)})
                .optional().orElseThrow(()->notFound());
        var details=json.readTree((String)row[2]);
        String object=details.path("object").asString("");
        BigDecimal estimated=null;
        for(var item:details.path("items")) {
            BigDecimal quantity=item.path("quantity").decimalValue(); BigDecimal unit=item.path("estimate").decimalValue();
            if(!item.path("estimate").isMissingNode()) estimated=(estimated==null?BigDecimal.ZERO:estimated).add(quantity.multiply(unit));
        }
        Fields fields=new Fields(truncate(defaultText((String)row[1],"Simulação comercial"),160),object,"",estimated,ValueSource.INTERNAL,null,null,null,
                Priority.MEDIUM,List.of("simulada"),"Oportunidade simulada; não representa contratação pública real.");
        return insert(user,scope,fields,Source.SIMULATION,(UUID)row[3],null,simulationId,null,ValueSource.INTERNAL);
    }

    private View insert(UUID actor,Scope scope,Fields f,Source source,UUID procurement,UUID match,UUID simulation,
                        String itemKey,ValueSource valueSource) {
        validateFields(actor,scope,f);
        UUID id=UUID.randomUUID(); String column=scopeColumn(scope);
        int position=db.sql("SELECT coalesce(max(sort_order)+1,0) FROM commercial_opportunities WHERE "+column+"=? AND stage='IDENTIFIED' AND archived_at IS NULL")
                .param(scope.id()).query(Integer.class).single();
        try {
            db.sql("INSERT INTO commercial_opportunities(id,"+column+",created_by,responsible_user_id,source,source_procurement_id,source_monitoring_match_id,source_simulation_id,source_item_key,title,description,contracting_authority,estimated_value,estimated_value_source,proposed_value,proposal_deadline,priority,labels,notes,stage,sort_order) "
                    +"VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,CAST(? AS jsonb),?,'IDENTIFIED',?)")
                    .params(id,scope.id(),actor,f.responsibleUserId(),source.name(),procurement,match,simulation,itemKey,
                            f.title().strip(),defaultText(f.description(),""),defaultText(f.contractingAuthority(),""),f.estimatedValue(),valueSource.name(),
                            f.proposedValue(),f.proposalDeadline(),f.priority().name(),json.writeValueAsString(cleanLabels(f.labels())),defaultText(f.notes(),""),position).update();
        } catch(org.springframework.dao.DataIntegrityViolationException duplicate) { throw conflict(); }
        history(id,actor,"CREATED",Map.of("source",source.name(),"title",f.title().strip()));
        if(f.responsibleUserId()!=null&&!actor.equals(f.responsibleUserId())) notify(scope,id,f.responsibleUserId(),"ASSIGNED","Oportunidade atribuída",f.title(),"ASSIGNED:"+id+":"+f.responsibleUserId());
        return read(scope,id,false);
    }

    View update(UUID user,UUID workspace,UUID id,UpdateInput input) {
        Scope scope=access.resolve(user,workspace,true); Fields f=input.fields(); validateFields(user,scope,f);
        View before=read(scope,id,true); Summary old=before.summary();
        if(f.estimatedValueSource()==ValueSource.OFFICIAL&&(old.source()!=Source.PNCP&&old.source()!=Source.MONITORING
                ||!Objects.equals(old.estimatedValue(),f.estimatedValue()))) throw badRequest();
        int changed=db.sql("UPDATE commercial_opportunities SET responsible_user_id=?,title=?,description=?,contracting_authority=?,estimated_value=?,estimated_value_source=?,proposed_value=?,proposal_deadline=?,priority=?,labels=CAST(? AS jsonb),notes=?,version=version+1,updated_at=now() WHERE "+scopeColumn(scope)+"=? AND id=? AND version=? AND archived_at IS NULL")
                .params(f.responsibleUserId(),f.title().strip(),defaultText(f.description(),""),defaultText(f.contractingAuthority(),""),f.estimatedValue(),f.estimatedValueSource().name(),f.proposedValue(),f.proposalDeadline(),f.priority().name(),json.writeValueAsString(cleanLabels(f.labels())),defaultText(f.notes(),""),workspace,id,input.version()).update();
        if(changed==0) throw conflict();
        if(!Objects.equals(old.responsibleUserId(),f.responsibleUserId())) {
            history(id,user,"UPDATED",Map.of("field","responsibleUserId","from",nullSafe(old.responsibleUserId()),"to",nullSafe(f.responsibleUserId())));
            if(f.responsibleUserId()!=null&&!user.equals(f.responsibleUserId())) notify(scope,id,f.responsibleUserId(),"ASSIGNED","Oportunidade atribuída",f.title(),"ASSIGNED:"+id+":"+f.responsibleUserId()+":"+input.version());
        }
        if(!Objects.equals(old.estimatedValue(),f.estimatedValue())||!Objects.equals(old.proposedValue(),f.proposedValue()))
            history(id,user,"UPDATED",Map.of("field","values","estimatedFrom",nullSafe(old.estimatedValue()),"estimatedTo",nullSafe(f.estimatedValue()),"proposedFrom",nullSafe(old.proposedValue()),"proposedTo",nullSafe(f.proposedValue())));
        if(!Objects.equals(old.proposalDeadline(),f.proposalDeadline())) history(id,user,"UPDATED",Map.of("field","proposalDeadline","from",nullSafe(old.proposalDeadline()),"to",nullSafe(f.proposalDeadline())));
        return read(scope,id,false);
    }

    View move(UUID user,UUID workspace,UUID id,MoveInput input) {
        Scope scope=access.resolve(user,workspace,true); View before=read(scope,id,true); Summary old=before.summary();
        if(old.archived()) throw conflict();
        if(old.stage()==input.stage()) return reorder(user,scope,id,old,input.position(),input.version());
        if(terminal(old.stage())||!allowed(old.stage(),input.stage())) throw badRequest();
        if((input.stage()==Stage.LOST||input.stage()==Stage.DISCARDED)&&blank(input.reason())) throw badRequest();
        return reorder(user,scope,id,old,input.position(),input.version(),input.stage(),defaultText(input.reason(),""),false);
    }

    View reopen(UUID user,UUID workspace,UUID id,ReopenInput input) {
        Scope scope=access.resolve(user,workspace,true); requireReopenRole(user,scope);
        View before=read(scope,id,true); Summary old=before.summary();
        if(!terminal(old.stage())||input.stage()==Stage.WON||input.stage()==Stage.LOST||input.stage()==Stage.DISCARDED) throw badRequest();
        return reorder(user,scope,id,old,0,input.version(),input.stage(),input.reason().strip(),true);
    }

    private View reorder(UUID user,Scope scope,UUID id,Summary old,int position,long version) {
        return reorder(user,scope,id,old,position,version,old.stage(),"",false);
    }
    private View reorder(UUID user,Scope scope,UUID id,Summary old,int position,long version,Stage target,String reason,boolean reopening) {
        if(old.version()!=version) throw conflict();
        String column=scopeColumn(scope); UUID workspace=scope.id();
        List<Slot> slots=db.sql("SELECT id,stage,sort_order,version FROM commercial_opportunities WHERE "+column+"=? AND archived_at IS NULL AND stage IN (?,?) ORDER BY stage,sort_order,id FOR UPDATE")
                .params(workspace,old.stage().name(),target.name()).query((rs,n)->new Slot(rs.getObject(1,UUID.class),Stage.valueOf(rs.getString(2)),rs.getInt(3),rs.getLong(4))).list();
        Slot current=slots.stream().filter(s->s.id().equals(id)).findFirst().orElseThrow(()->notFound());
        if(current.version()!=version) throw conflict();
        List<Slot> source=slots.stream().filter(s->s.stage()==old.stage()&&!s.id().equals(id)).sorted(Comparator.comparingInt(Slot::position)).toList();
        List<Slot> destination=old.stage()==target?new ArrayList<>(source):new ArrayList<>(slots.stream().filter(s->s.stage()==target).sorted(Comparator.comparingInt(Slot::position)).toList());
        int targetPosition=Math.max(0,Math.min(position,destination.size()));
        destination=new ArrayList<>(destination); destination.add(targetPosition,current);
        for(int i=0;i<source.size();i++) updatePosition(source.get(i),i,column,workspace);
        for(int i=0;i<destination.size();i++) {
            Slot slot=destination.get(i); if(slot.id().equals(id)) continue;
            updatePosition(slot,i,column,workspace);
        }
        int changed=db.sql("UPDATE commercial_opportunities SET stage=?,sort_order=?,version=version+1,updated_at=now() WHERE "+column+"=? AND id=? AND version=? AND archived_at IS NULL")
                .params(target.name(),targetPosition,workspace,id,version).update();
        if(changed==0) throw conflict();
        String event=reopening?"REOPENED":old.stage()==target?"UPDATED":"STAGE_CHANGED";
        history(id,user,event,Map.of("from",old.stage().name(),"to",target.name(),"reason",reason,"position",targetPosition));
        return read(scope,id,false);
    }
    private record Slot(UUID id,Stage stage,int position,long version) { }
    private void updatePosition(Slot slot,int position,String column,UUID workspace) {
        if(slot.position()==position) return;
        int changed=db.sql("UPDATE commercial_opportunities SET sort_order=?,version=version+1,updated_at=now() WHERE "+column+"=? AND id=? AND version=?")
                .params(position,workspace,slot.id(),slot.version()).update(); if(changed==0) throw conflict();
    }

    View archive(UUID user,UUID workspace,UUID id,long version) {
        Scope scope=access.resolve(user,workspace,true);
        int changed=db.sql("UPDATE commercial_opportunities SET archived_at=now(),archived_by=?,version=version+1,updated_at=now() WHERE "+scopeColumn(scope)+"=? AND id=? AND version=? AND archived_at IS NULL")
                .params(user,workspace,id,version).update(); if(changed==0) throw conflict();
        history(id,user,"ARCHIVED",Map.of()); return read(scope,id,true);
    }
    View restore(UUID user,UUID workspace,UUID id,long version) {
        Scope scope=access.resolve(user,workspace,true);
        int changed=db.sql("UPDATE commercial_opportunities SET archived_at=NULL,archived_by=NULL,version=version+1,updated_at=now() WHERE "+scopeColumn(scope)+"=? AND id=? AND version=? AND archived_at IS NOT NULL")
                .params(workspace,id,version).update(); if(changed==0) throw conflict();
        history(id,user,"RESTORED",Map.of()); return read(scope,id,false);
    }
    void comment(UUID user,UUID workspace,UUID id,CommentInput input) {
        Scope scope=access.resolve(user,workspace,true); read(scope,id,true); history(id,user,"COMMENTED",Map.of("comment",input.comment().strip()));
        db.sql("UPDATE commercial_opportunities SET updated_at=now() WHERE "+scopeColumn(scope)+"=? AND id=?").params(workspace,id).update();
    }
    List<HistoryEvent> timeline(UUID user,UUID workspace,UUID id) {
        Scope scope=access.resolve(user,workspace,false); read(scope,id,false);
        return db.sql("SELECT h.id,h.event_type,h.actor_user_id,u.email,h.details,h.created_at FROM opportunity_history h JOIN users u ON u.id=h.actor_user_id JOIN commercial_opportunities o ON o.id=h.opportunity_id WHERE o."+scopeColumn(scope)+"=? AND o.id=? ORDER BY h.created_at DESC,h.id DESC LIMIT 200")
                .params(workspace,id).query((rs,n)->new HistoryEvent(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,UUID.class),rs.getString(4),json.readTree(rs.getString(5)),rs.getObject(6,OffsetDateTime.class))).list();
    }

    @Transactional(readOnly=true)
    NotificationInbox notifications(UUID user,UUID workspace,int page,int size) {
        Scope scope=access.resolve(user,workspace,false); if(page<0||size<1||size>50) throw badRequest();
        String column=scopeColumn(scope); String where=column+"=? AND recipient_user_id=?";
        long total=db.sql("SELECT count(*) FROM opportunity_notifications WHERE "+where).params(workspace,user).query(Long.class).single();
        long unread=db.sql("SELECT count(*) FROM opportunity_notifications WHERE "+where+" AND read_at IS NULL").params(workspace,user).query(Long.class).single();
        var items=db.sql("SELECT id,notification_type,opportunity_id,title,body,created_at,read_at FROM opportunity_notifications WHERE "+where+" ORDER BY created_at DESC,id LIMIT ? OFFSET ?")
                .params(workspace,user,size,(long)page*size).query((rs,n)->new Notification(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,UUID.class),rs.getString(4),rs.getString(5),rs.getObject(6,OffsetDateTime.class),rs.getObject(7,OffsetDateTime.class))).list();
        return new NotificationInbox(items,unread,total,page,size);
    }
    void markNotification(UUID user,UUID workspace,UUID id,boolean all) {
        Scope scope=access.resolve(user,workspace,false); String column=scopeColumn(scope);
        db.sql("UPDATE opportunity_notifications SET read_at=coalesce(read_at,now()) WHERE "+column+"=? AND recipient_user_id=? AND (? OR id=?)")
                .params(workspace,user,all,id).update();
    }

    private void validateFields(UUID actor,Scope scope,Fields f) {
        if(f.title()==null||f.priority()==null||f.estimatedValueSource()==null||f.labels()==null) throw badRequest();
        if(f.estimatedValueSource()==ValueSource.OFFICIAL&&f.estimatedValue()==null) throw badRequest();
        if(f.responsibleUserId()!=null) {
            boolean allowed=scope.personal()?scope.id()!=null&&db.sql("SELECT EXISTS(SELECT 1 FROM personal_workspaces WHERE id=? AND user_id=?)").params(scope.id(),f.responsibleUserId()).query(Boolean.class).single()
                    :db.sql("SELECT EXISTS(SELECT 1 FROM business_memberships WHERE business_id=? AND user_id=? AND state='ACTIVE') AND EXISTS(SELECT 1 FROM users WHERE id=? AND state='ACTIVE')")
                        .params(scope.id(),f.responsibleUserId(),f.responsibleUserId()).query(Boolean.class).single();
            if(!allowed) throw badRequest();
        }
    }
    private void requireReopenRole(UUID user,Scope scope) {
        if(scope.personal()) return;
        String role=db.sql("SELECT role FROM business_memberships WHERE business_id=? AND user_id=? AND state='ACTIVE'").params(scope.id(),user).query(String.class).optional().orElse("");
        if(!Set.of("OWNER","ADMIN","MANAGER").contains(role)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
    private static boolean terminal(Stage s) { return s==Stage.WON||s==Stage.LOST||s==Stage.DISCARDED; }
    private static boolean allowed(Stage from,Stage to) {
        return switch(from) {
            case IDENTIFIED -> Set.of(Stage.ANALYSIS,Stage.DISCARDED).contains(to);
            case ANALYSIS -> Set.of(Stage.IDENTIFIED,Stage.PREPARATION,Stage.DISCARDED,Stage.LOST).contains(to);
            case PREPARATION -> Set.of(Stage.ANALYSIS,Stage.PROPOSAL_SENT,Stage.DISCARDED,Stage.LOST).contains(to);
            case PROPOSAL_SENT -> Set.of(Stage.IN_DISPUTE,Stage.WAITING_RESULT,Stage.WON,Stage.LOST).contains(to);
            case IN_DISPUTE -> Set.of(Stage.WAITING_RESULT,Stage.WON,Stage.LOST).contains(to);
            case WAITING_RESULT -> Set.of(Stage.WON,Stage.LOST).contains(to);
            default -> false;
        };
    }
    private void notify(Scope scope,UUID opportunity,UUID recipient,String type,String title,String body,String key) {
        String column=scopeColumn(scope);
        db.sql("INSERT INTO opportunity_notifications(id,"+column+",recipient_user_id,opportunity_id,notification_type,dedupe_key,title,body) VALUES (?,?,?,?,?,?,?,?) ON CONFLICT(dedupe_key) DO NOTHING")
                .params(UUID.randomUUID(),scope.id(),recipient,opportunity,type,key,title,body).update();
    }
    private void history(UUID opportunity,UUID actor,String type,Map<String,?> details) {
        db.sql("INSERT INTO opportunity_history(id,opportunity_id,actor_user_id,event_type,details) VALUES (?,?,?, ?,CAST(? AS jsonb))")
                .params(UUID.randomUUID(),opportunity,actor,type,json.writeValueAsString(details)).update();
    }
    private View read(Scope scope,UUID id,boolean includeArchived) {
        return db.sql(viewSelect()+" WHERE o."+scopeColumn(scope)+"=? AND o.id=?"+(includeArchived?"":" AND o.archived_at IS NULL"))
                .params(scope.id(),id).query((rs,n)->new View(summary(rs,n),scope.id(),rs.getString("description"),rs.getString("notes"),
                        rs.getObject("source_procurement_id",UUID.class),rs.getObject("source_monitoring_match_id",UUID.class),rs.getObject("source_simulation_id",UUID.class),rs.getString("source_item_key"),
                        rs.getString("source_control_number"),rs.getString("source_url")))
                .optional().orElseThrow(()->notFound());
    }
    private Summary summary(java.sql.ResultSet rs,int row) throws java.sql.SQLException {
        List<String> labels=json.readValue(rs.getString("labels"),json.getTypeFactory().constructCollectionType(List.class,String.class));
        return new Summary(rs.getObject("id",UUID.class),Source.valueOf(rs.getString("source")),rs.getString("title"),rs.getString("contracting_authority"),rs.getBigDecimal("estimated_value"),
                ValueSource.valueOf(rs.getString("estimated_value_source")),rs.getBigDecimal("proposed_value"),rs.getObject("proposal_deadline",OffsetDateTime.class),
                rs.getObject("responsible_user_id",UUID.class),rs.getString("responsible_name"),Priority.valueOf(rs.getString("priority")),labels,Stage.valueOf(rs.getString("stage")),
                rs.getInt("sort_order"),Source.SIMULATION.name().equals(rs.getString("source")),rs.getObject("archived_at",OffsetDateTime.class)!=null,
                rs.getLong("version"),rs.getObject("created_at",OffsetDateTime.class),rs.getObject("updated_at",OffsetDateTime.class));
    }
    private static String viewSelect() { return selectColumns()+",o.description,o.notes,o.source_procurement_id,o.source_monitoring_match_id,o.source_simulation_id,o.source_item_key,q.control_number AS source_control_number,q.source_url AS source_url FROM commercial_opportunities o LEFT JOIN users u ON u.id=o.responsible_user_id LEFT JOIN pncp_public_procurements q ON q.id=o.source_procurement_id"; }
    private static String summarySelect() { return selectColumns()+" FROM commercial_opportunities o LEFT JOIN users u ON u.id=o.responsible_user_id"; }
    private static String selectColumns() { return "SELECT o.id,o.source,o.title,o.contracting_authority,o.estimated_value,o.estimated_value_source,o.proposed_value,o.proposal_deadline,o.responsible_user_id,u.email AS responsible_name,o.priority,o.labels,o.stage,o.sort_order,o.archived_at,o.version,o.created_at,o.updated_at"; }
    private static String orderBy(Sort sort) { return switch (sort==null?Sort.UPDATED_DESC:sort) {
        case UPDATED_DESC -> "o.stage,o.sort_order,o.updated_at DESC,o.id";
        case DEADLINE_ASC -> "o.proposal_deadline ASC NULLS LAST,o.updated_at DESC,o.id";
        case ESTIMATED_VALUE_DESC -> "o.estimated_value DESC NULLS LAST,o.updated_at DESC,o.id";
        case PROPOSED_VALUE_DESC -> "o.proposed_value DESC NULLS LAST,o.updated_at DESC,o.id";
        case TITLE_ASC -> "lower(o.title),o.id";
    }; }
    private static String where(Scope scope,String search,Stage stage,UUID responsible,Priority priority,Source source,boolean archived,String deadline) {
        String w="o."+scopeColumn(scope)+"=:workspace AND "+(archived?"o.archived_at IS NOT NULL":"o.archived_at IS NULL");
        if(search!=null&&!search.isBlank()) w+=" AND (strpos(lower(o.title),lower(:search))>0 OR strpos(lower(o.description),lower(:search))>0 OR strpos(lower(o.contracting_authority),lower(:search))>0)";
        if(stage!=null)w+=" AND o.stage=:stage"; if(responsible!=null)w+=" AND o.responsible_user_id=:responsible";
        if(priority!=null)w+=" AND o.priority=:priority";if(source!=null)w+=" AND o.source=:source";
        if("UPCOMING".equals(deadline))w+=" AND o.proposal_deadline BETWEEN now() AND now()+interval '30 days'";
        if("OVERDUE".equals(deadline))w+=" AND o.proposal_deadline<now() AND o.stage NOT IN ('WON','LOST','DISCARDED')";
        return w;
    }
    private static Map<String,Object> params(Scope scope,String search,Stage stage,UUID responsible,Priority priority,Source source,boolean archived,String deadline) {
        var p=new HashMap<String,Object>(); p.put("workspace",scope.id());
        if(search!=null&&!search.isBlank())p.put("search",search.strip().toLowerCase(Locale.ROOT));
        if(stage!=null)p.put("stage",stage.name());if(responsible!=null)p.put("responsible",responsible);
        if(priority!=null)p.put("priority",priority.name());if(source!=null)p.put("source",source.name()); return p;
    }
    private static void validatePage(String search,int page,int size) { if(page<0||size<1||size>100||(search!=null&&search.length()>160))throw badRequest(); }
    private static List<String> cleanLabels(List<String> labels) { return labels.stream().map(String::strip).filter(s->!s.isBlank()).map(s->s.substring(0,Math.min(s.length(),40))).distinct().limit(20).toList(); }
    private static String normalizeItemKey(String key) { if(key==null||key.isBlank())return null;String v=key.strip();if(v.length()>100)throw badRequest();return v; }
    private static String defaultText(String value,String fallback) { return value==null?fallback:value.strip(); }
    private static String truncate(String value,int size) { return value.length()<=size?value:value.substring(0,size); }
    private static boolean blank(String value) { return value==null||value.isBlank(); }
    private static Object nullSafe(Object value) { return value==null?"":value; }
    private static ResponseStatusException notFound(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT,"A oportunidade foi alterada por outra pessoa. Atualize e tente novamente.");}
    private static ResponseStatusException badRequest(){return new ResponseStatusException(HttpStatus.BAD_REQUEST);}
}
