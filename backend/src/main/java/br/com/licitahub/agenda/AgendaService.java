package br.com.licitahub.agenda;

import br.com.licitahub.business.SimulationWorkspaceAccess;
import br.com.licitahub.agenda.Agenda.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Service
class AgendaService {
    private final JdbcClient db;
    private final SimulationWorkspaceAccess access;
    private final ObjectMapper json;
    private final ZoneId zone;

    AgendaService(JdbcClient db, SimulationWorkspaceAccess access, ObjectMapper json,
            @Value("${licitahub.agenda.calendar-zone:${LICITAHUB_CALENDAR_ZONE:America/Campo_Grande}}") String zone) {
        this.db=db; this.access=access; this.json=json; this.zone=ZoneId.of(zone);
    }

    @Transactional(readOnly=true)
    TaskPage tasks(UUID user, UUID workspace, ScopeView view, Status status, Priority priority, Category category,
            UUID responsible, String search, int page, int size, boolean archived, boolean overdue) {
        SimulationWorkspaceAccess.Scope scope=access.resolve(user,workspace,false); paging(page,size);
        String column=scope.personal()?"personal_workspace_id":"business_id";
        String predicate=column+"=? AND archived_at "+(archived?"IS NOT NULL":"IS NULL")
                +(view==ScopeView.MINE?" AND coalesce(responsible_user_id,created_by)=?":"")
                +(status==null?"":" AND status=?")+(priority==null?"":" AND priority=?")+(category==null?"":" AND category=?")
                +(responsible==null?"":" AND responsible_user_id=?")+" AND (?='' OR title ILIKE ? OR description ILIKE ?)";
        if(overdue)predicate+=" AND due_on<? AND status NOT IN ('COMPLETED','CANCELLED')";
        List<Object> args=new ArrayList<>(); args.add(scope.id()); if(view==ScopeView.MINE)args.add(user); if(status!=null)args.add(status.name());if(priority!=null)args.add(priority.name());if(category!=null)args.add(category.name());if(responsible!=null)args.add(responsible);
        String term=search==null?"":search.strip(); args.add(term); args.add("%"+term+"%"); args.add("%"+term+"%"); if(overdue)args.add(LocalDate.now(zone));
        long total=db.sql("SELECT count(*) FROM agenda_tasks WHERE "+predicate).params(args.toArray()).query(Long.class).single();
        args.add(size);args.add((long)page*size);
        List<TaskSummary> rows=db.sql("SELECT * FROM agenda_tasks WHERE "+predicate+" ORDER BY due_on NULLS LAST,priority DESC,updated_at DESC,id LIMIT ? OFFSET ?")
                .params(args.toArray()).query((rs,n)->task(rs,List.of())).list();
        if(rows.isEmpty())return new TaskPage(List.of(),total,page,size);
        String marks=String.join(",",Collections.nCopies(rows.size(),"?"));
        // Build the bounded page with one subtask query, avoiding an N+1 read.
        Map<UUID,List<Subtask>> byTask=new HashMap<>();
        db.sql("SELECT id,task_id,title,completed,sort_order FROM agenda_task_subtasks WHERE task_id IN ("+marks+") ORDER BY task_id,sort_order")
                .params(rows.stream().map(TaskSummary::id).toArray()).query((rs,n)->{
                    byTask.computeIfAbsent(rs.getObject("task_id",UUID.class),ignored->new ArrayList<>())
                            .add(new Subtask(rs.getObject("id",UUID.class),rs.getString("title"),rs.getBoolean("completed"),rs.getInt("sort_order")));
                    return 1;
                }).list();
        List<TaskSummary> result=rows.stream().map(t->withSubtasks(t,byTask.getOrDefault(t.id(),List.of()))).toList();
        return new TaskPage(result,total,page,size);
    }

    @Transactional(readOnly=true)
    TaskSummary get(UUID user,UUID workspace,UUID id){SimulationWorkspaceAccess.Scope scope=access.resolve(user,workspace,false);return load(scope,id);}

    @Transactional
    TaskSummary create(UUID user,UUID workspace,TaskInput input){
        SimulationWorkspaceAccess.Scope scope=access.resolve(user,workspace,true);validate(input,scope,user);
        UUID id=UUID.randomUUID(); String column=scope.personal()?"personal_workspace_id":"business_id";
        db.sql("INSERT INTO agenda_tasks(id,"+column+",created_by,responsible_user_id,title,description,category,priority,starts_on,due_on,due_time,status,labels,notes,source_module,source_record_id,recurrence,recurrence_until,reminder_minutes,notify_email,simulated) VALUES (?,?,?,?,?,?,?,?,?,?,?, ?,CAST(? AS jsonb),?,?,?,?,?,?,?,?)")
                .params(id,scope.id(),user,input.responsibleUserId(),input.title().strip(),clean(input.description()),input.category().name(),input.priority().name(),input.startsOn(),input.dueOn(),input.dueTime(),input.status().name(),labels(input.labels()),clean(input.notes()),name(input.sourceModule()),input.sourceRecordId(),input.recurrence().name(),input.recurrenceUntil(),input.reminderMinutes(),input.notifyEmail(),!scope.personal()&&!scope.realCompany()).update();
        saveSubtasks(id,input.subtasks());history(id,user,"CREATED",Map.of());return load(scope,id);
    }

    @Transactional
    TaskSummary update(UUID user,UUID workspace,UUID id,TaskInput input){
        SimulationWorkspaceAccess.Scope scope=access.resolve(user,workspace,true);TaskSummary before=load(scope,id);validate(input,scope,user);
        String column=scope.personal()?"personal_workspace_id":"business_id";
        int changed=db.sql("UPDATE agenda_tasks SET responsible_user_id=?,title=?,description=?,category=?,priority=?,starts_on=?,due_on=?,due_time=?,status=?,labels=CAST(? AS jsonb),notes=?,source_module=?,source_record_id=?,recurrence=?,recurrence_until=?,reminder_minutes=?,notify_email=?,version=version+1,updated_at=now() WHERE "+column+"=? AND id=? AND version=? AND archived_at IS NULL")
                .params(input.responsibleUserId(),input.title().strip(),clean(input.description()),input.category().name(),input.priority().name(),input.startsOn(),input.dueOn(),input.dueTime(),input.status().name(),labels(input.labels()),clean(input.notes()),name(input.sourceModule()),input.sourceRecordId(),input.recurrence().name(),input.recurrenceUntil(),input.reminderMinutes(),input.notifyEmail(),scope.id(),id,input.version()).update();
        if(changed==0)throw conflict("STALE_OR_ARCHIVED_TASK");
        db.sql("DELETE FROM agenda_task_subtasks WHERE task_id=?").param(id).update();saveSubtasks(id,input.subtasks());
        history(id,user,"UPDATED",Map.of("previousStatus",before.status().name(),"status",input.status().name()));return load(scope,id);
    }

    @Transactional
    TaskSummary duplicate(UUID user,UUID workspace,UUID id){SimulationWorkspaceAccess.Scope scope=access.resolve(user,workspace,true);TaskSummary t=load(scope,id);
        TaskInput copy=new TaskInput(t.title()+" (cópia)",t.description(),t.category(),t.responsibleUserId(),t.priority(),t.startsOn(),t.dueOn(),t.dueTime(),Status.PENDING,t.labels(),t.notes(),t.sourceModule(),t.sourceRecordId(),t.recurrence(),t.recurrenceUntil(),t.reminderMinutes(),t.notifyEmail(),0,t.subtasks().stream().map(s->new SubtaskInput(null,s.title(),false)).toList());
        TaskSummary duplicated=create(user,workspace,copy);history(duplicated.id(),user,"DUPLICATED",Map.of("sourceTask",id.toString()));return load(scope,duplicated.id());
    }

    @Transactional
    TaskSummary archive(UUID user,UUID workspace,UUID id,long version,boolean restore){SimulationWorkspaceAccess.Scope scope=access.resolve(user,workspace,true);load(scope,id);String col=scope.personal()?"personal_workspace_id":"business_id";
        int changed=db.sql("UPDATE agenda_tasks SET archived_at="+(restore?"NULL":"now()")+",version=version+1,updated_at=now() WHERE "+col+"=? AND id=? AND version=? AND archived_at "+(restore?"IS NOT NULL":"IS NULL"))
                .params(scope.id(),id,version).update();if(changed==0)throw conflict("STALE_OR_ARCHIVED_TASK");history(id,user,restore?"RESTORED":"ARCHIVED",Map.of());return load(scope,id);}

    @Transactional
    TaskSummary complete(UUID user,UUID workspace,UUID id,long version,Status status){if(status!=Status.COMPLETED&&status!=Status.CANCELLED&&status!=Status.PENDING&&status!=Status.IN_PROGRESS)throw badRequest("INVALID_TASK_STATUS");SimulationWorkspaceAccess.Scope scope=access.resolve(user,workspace,true);load(scope,id);String col=scope.personal()?"personal_workspace_id":"business_id";
        int changed=db.sql("UPDATE agenda_tasks SET status=?,version=version+1,updated_at=now() WHERE "+col+"=? AND id=? AND version=? AND archived_at IS NULL")
                .params(status.name(),scope.id(),id,version).update();if(changed==0)throw conflict("STALE_TASK");history(id,user,status==Status.PENDING||status==Status.IN_PROGRESS?"REOPENED":"COMPLETED",Map.of("status",status.name()));return load(scope,id);}

    @Transactional
    TaskSummary occurrence(UUID user,UUID workspace,UUID id,LocalDate date,boolean completed){SimulationWorkspaceAccess.Scope scope=access.resolve(user,workspace,true);TaskSummary task=load(scope,id);
        if(task.recurrence()==Recurrence.NONE||task.dueOn()==null||date.isBefore(task.dueOn())||(task.recurrenceUntil()!=null&&date.isAfter(task.recurrenceUntil()))||!occurs(task.dueOn(),task.recurrence(),date))throw badRequest("INVALID_TASK_OCCURRENCE");
        if(completed)db.sql("INSERT INTO agenda_task_occurrences(task_id,occurrence_on,status,actor_user_id) VALUES (?,?,'COMPLETED',?) ON CONFLICT(task_id,occurrence_on) DO UPDATE SET status='COMPLETED',actor_user_id=excluded.actor_user_id,updated_at=now()").params(id,date,user).update();
        else db.sql("DELETE FROM agenda_task_occurrences WHERE task_id=? AND occurrence_on=?").params(id,date).update();
        history(id,user,completed?"OCCURRENCE_COMPLETED":"OCCURRENCE_REOPENED",Map.of("occurrenceOn",date.toString()));return load(scope,id);}

    @Transactional(readOnly=true)
    List<History> history(UUID user,UUID workspace,UUID id){SimulationWorkspaceAccess.Scope scope=access.resolve(user,workspace,false);load(scope,id);return db.sql("SELECT id,event_type,actor_user_id,details,created_at FROM agenda_task_history WHERE task_id=? ORDER BY created_at DESC,id LIMIT 200").param(id).query((rs,n)->new History(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,UUID.class),json.readTree(rs.getString(4)),rs.getObject(5,OffsetDateTime.class))).list();}

    @Transactional(readOnly=true)
    AgendaView events(UUID user,UUID workspace,LocalDate from,LocalDate to,ScopeView view){
        SimulationWorkspaceAccess.Scope scope=access.resolve(user,workspace,false);
        if(from==null||to==null||to.isBefore(from)||to.isAfter(from.plusDays(61)))throw badRequest("AGENDA_RANGE_MUST_BE_WITHIN_62_DAYS");
        List<AgendaEvent> result=new ArrayList<>();boolean truncated=false;
        List<TaskSummary> tasks=taskRange(scope,user,view,from,to);
        for(TaskSummary task:tasks){if(task.status()==Status.CANCELLED||task.archived())continue;
            if(task.recurrence()==Recurrence.NONE){if(task.dueOn()!=null&&!task.dueOn().isBefore(from)&&!task.dueOn().isAfter(to))result.add(taskEvent(task,task.dueOn(),task.status(),scope));}
            else {LocalDate date=task.dueOn();int guard=0;while(date!=null&&!date.isAfter(to)&&guard++<100){if(!date.isBefore(from)){Status status=occurrenceStatus(task.id(),date).orElse(task.status());if(status!=Status.CANCELLED)result.add(taskEvent(task,date,status,scope));}date=next(task.dueOn(),date,task.recurrence());if(task.recurrenceUntil()!=null&&date.isAfter(task.recurrenceUntil()))break;}}
        }
        String col=scope.personal()?"personal_workspace_id":"business_id";
        addEvents(result,"SELECT m.id::text id,'PROCUREMENT' source,p.object_text title,coalesce(p.organization_name,'') description,(p.proposal_close_at AT TIME ZONE ?)::date due_on,(p.proposal_close_at AT TIME ZONE ?)::time due_time,'PENDING' status,false simulated,'/licitacoes' source_path FROM monitoring_profiles mp JOIN monitoring_matches m ON m.profile_id=mp.id JOIN pncp_public_procurements p ON p.id=m.procurement_id WHERE mp."+col+"=? AND mp.enabled AND m.state<>'DISMISSED' AND p.proposal_close_at >= ((?::date)::timestamp AT TIME ZONE ?) AND p.proposal_close_at < (((?::date+1))::timestamp AT TIME ZONE ?) ORDER BY p.proposal_close_at LIMIT 250",scope.id(),from,to);
        addEvents(result,"SELECT o.id::text AS id,'OPPORTUNITY' AS source,o.title AS title,o.description AS description,(o.proposal_deadline AT TIME ZONE ?)::date AS due_on,(o.proposal_deadline AT TIME ZONE ?)::time AS due_time,o.stage AS status,(o.source='SIMULATION') AS simulated,'/oportunidades/'||o.id AS source_path FROM commercial_opportunities o WHERE o."+col+"=? AND o.archived_at IS NULL AND o.proposal_deadline >= ((?::date)::timestamp AT TIME ZONE ?) AND o.proposal_deadline < (((?::date+1))::timestamp AT TIME ZONE ?) ORDER BY o.proposal_deadline LIMIT 250",scope.id(),from,to);
        addEvents(result,"SELECT p.id::text AS id,'PROPOSAL' AS source,p.title AS title,'Validade da proposta' AS description,p.valid_until AS due_on,NULL::time AS due_time,p.status AS status,p.simulated AS simulated,'/propostas' AS source_path FROM commercial_proposals p WHERE p."+col+"=? AND p.archived_at IS NULL AND p.valid_until BETWEEN ? AND ? ORDER BY p.valid_until LIMIT 200",scope.id(),from,to);
        addEvents(result,"SELECT d.id::text AS id,'DOCUMENT' AS source,d.title AS title,d.category AS description,d.expires_on AS due_on,NULL::time AS due_time,'PENDING' AS status,false AS simulated,'/documentos' AS source_path FROM workspace_documents d WHERE d."+col+"=? AND d.archived_at IS NULL AND d.expires_on BETWEEN ? AND ? ORDER BY d.expires_on LIMIT 200",scope.id(),from,to);
        addEvents(result,"SELECT r.id::text AS id,'CHECKLIST' AS source,r.title AS title,coalesce(r.notes,'') AS description,(r.due_at AT TIME ZONE ?)::date AS due_on,(r.due_at AT TIME ZONE ?)::time AS due_time,r.status AS status,false AS simulated,'/oportunidades/'||c.opportunity_id AS source_path FROM opportunity_document_requirements r JOIN opportunity_document_checklists c ON c.id=r.checklist_id WHERE c."+col+"=? AND r.due_at >= ((?::date)::timestamp AT TIME ZONE ?) AND r.due_at < (((?::date+1))::timestamp AT TIME ZONE ?) ORDER BY r.due_at LIMIT 200",scope.id(),from,to);
        addEvents(result,"SELECT c.id::text AS id,'CONTRACT' AS source,c.contract_number AS title,c.object_description AS description,c.ends_on AS due_on,NULL::time AS due_time,c.status AS status,c.simulated AS simulated,'/contratos/'||c.id AS source_path FROM administrative_contracts c WHERE c."+col+"=? AND c.archived_at IS NULL AND c.ends_on BETWEEN ? AND ? ORDER BY c.ends_on LIMIT 200",scope.id(),from,to);
        addEvents(result,"SELECT d.id::text AS id,'CONTRACT_DELIVERY' AS source,d.description AS title,c.contract_number AS description,d.due_on AS due_on,NULL::time AS due_time,d.status AS status,c.simulated AS simulated,'/contratos/'||c.id AS source_path FROM contract_deliveries d JOIN administrative_contracts c ON c.id=d.contract_id WHERE c."+col+"=? AND c.archived_at IS NULL AND d.due_on BETWEEN ? AND ? AND d.status<>'COMPLETED' ORDER BY d.due_on LIMIT 200",scope.id(),from,to);
        addEvents(result,"SELECT i.id::text AS id,'CONTRACT_PAYMENT' AS source,coalesce(i.reference_number,'Pagamento contratual') AS title,c.contract_number AS description,i.due_on AS due_on,NULL::time AS due_time,i.entry_type AS status,c.simulated AS simulated,'/contratos/'||c.id AS source_path FROM contract_financial_entries i JOIN administrative_contracts c ON c.id=i.contract_id WHERE c."+col+"=? AND c.archived_at IS NULL AND i.due_on BETWEEN ? AND ? ORDER BY i.due_on LIMIT 200",scope.id(),from,to);
        addEvents(result,"SELECT o.id::text AS id,'CONTRACT_OBLIGATION' AS source,o.title AS title,coalesce(o.description,'') AS description,o.due_on AS due_on,NULL::time AS due_time,o.status AS status,c.simulated AS simulated,'/contratos/'||c.id AS source_path FROM contract_obligations o JOIN administrative_contracts c ON c.id=o.contract_id WHERE c."+col+"=? AND c.archived_at IS NULL AND o.due_on BETWEEN ? AND ? AND o.status IN ('PENDING','IN_PROGRESS') ORDER BY o.due_on LIMIT 200",scope.id(),from,to);
        result.sort(Comparator.comparing(AgendaEvent::dueOn).thenComparing(e->e.dueTime()==null?LocalTime.MIDNIGHT:e.dueTime()).thenComparing(AgendaEvent::title));
        if(result.size()>1000){result=new ArrayList<>(result.subList(0,1000));truncated=true;}
        if(!scope.personal()&&!scope.realCompany())result=result.stream().map(e->new AgendaEvent(e.id(),e.source(),e.title(),e.description(),e.dueOn(),e.dueTime(),e.status(),e.overdue(),true,e.personal(),e.sourcePath(),e.taskId(),e.occurrenceOn())).toList();
        else if(scope.personal())result=result.stream().map(e->new AgendaEvent(e.id(),e.source(),e.title(),e.description(),e.dueOn(),e.dueTime(),e.status(),e.overdue(),e.simulated(),true,e.sourcePath(),e.taskId(),e.occurrenceOn())).toList();
        return new AgendaView(List.copyOf(result),from,to,zone.getId(),truncated);
    }

    @Transactional(readOnly=true)
    Inbox notifications(UUID user,UUID workspace,int page,int size){SimulationWorkspaceAccess.Scope s=access.resolve(user,workspace,false);paging(page,size);String col=s.personal()?"personal_workspace_id":"business_id";String where=col+"=? AND recipient_user_id=?";
        long total=db.sql("SELECT count(*) FROM agenda_notifications WHERE "+where).params(s.id(),user).query(Long.class).single();long unread=db.sql("SELECT count(*) FROM agenda_notifications WHERE "+where+" AND read_at IS NULL").params(s.id(),user).query(Long.class).single();
        var items=db.sql("SELECT id,task_id,title,body,created_at,read_at FROM agenda_notifications WHERE "+where+" ORDER BY created_at DESC,id LIMIT ? OFFSET ?").params(s.id(),user,size,(long)page*size).query((rs,n)->new Notification(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4),rs.getObject(5,OffsetDateTime.class),rs.getObject(6,OffsetDateTime.class))).list();return new Inbox(items,unread,total,page,size);}

    @Transactional void markRead(UUID user,UUID workspace,UUID id,boolean all){SimulationWorkspaceAccess.Scope s=access.resolve(user,workspace,true);String col=s.personal()?"personal_workspace_id":"business_id";db.sql("UPDATE agenda_notifications SET read_at=coalesce(read_at,now()) WHERE "+col+"=? AND recipient_user_id=? AND (? OR id=?)").params(s.id(),user,all,id).update();}

    @Transactional(readOnly=true) List<Assignee> assignees(UUID user,UUID workspace){SimulationWorkspaceAccess.Scope s=access.resolve(user,workspace,false);if(s.personal())return db.sql("SELECT id,email FROM users WHERE id=(SELECT user_id FROM personal_workspaces WHERE id=?)").param(s.id()).query((rs,n)->new Assignee(rs.getObject(1,UUID.class),rs.getString(2))).list();return db.sql("SELECT u.id,u.email FROM business_memberships m JOIN users u ON u.id=m.user_id WHERE m.business_id=? AND m.state='ACTIVE' AND u.state='ACTIVE' ORDER BY lower(u.email)").param(s.id()).query((rs,n)->new Assignee(rs.getObject(1,UUID.class),rs.getString(2))).list();}

    private List<TaskSummary> taskRange(SimulationWorkspaceAccess.Scope scope,UUID user,ScopeView view,LocalDate from,LocalDate to){String col=scope.personal()?"personal_workspace_id":"business_id";String mine=view==ScopeView.MINE?" AND coalesce(responsible_user_id,created_by)=?":"";Object[] args=view==ScopeView.MINE?new Object[]{scope.id(),from,to,from,to,user}:new Object[]{scope.id(),from,to,from,to};
        return db.sql("SELECT * FROM agenda_tasks WHERE "+col+"=? AND archived_at IS NULL AND status NOT IN ('CANCELLED') AND ((due_on BETWEEN ? AND ?) OR (recurrence<>'NONE' AND due_on<=? AND (recurrence_until IS NULL OR recurrence_until>=?)))"+mine+" ORDER BY due_on LIMIT 500").params(args).query((rs,n)->task(rs,List.of())).list();}

    private void addEvents(List<AgendaEvent> target,String sql,UUID workspace,LocalDate from,LocalDate to){
        boolean instant=sql.contains("AT TIME ZONE ?");Object[] args;
        if(instant){args=new Object[]{zone.getId(),zone.getId(),workspace,from,zone.getId(),to,zone.getId()};}
        else args=new Object[]{workspace,from,to};
        target.addAll(db.sql(sql).params(args).query((rs,n)->{
            LocalDate date=rs.getObject("due_on",LocalDate.class);boolean simulated=rs.getBoolean("simulated");String source=rs.getString("source");Status status=parseStatus(rs.getString("status"));
            return new AgendaEvent(source+":"+rs.getString("id"),source,rs.getString("title"),rs.getString("description"),date,rs.getObject("due_time",LocalTime.class),status,date!=null&&date.isBefore(LocalDate.now(zone)),simulated,false,rs.getString("source_path"),null,null);
        }).list());
    }
    private TaskSummary task(ResultSet rs,List<Subtask> subtasks)throws SQLException{String raw=rs.getString("labels");List<String> labels=new ArrayList<>();try{json.readTree(raw).forEach(node->labels.add(node.asString()));}catch(Exception ignored){}
        return new TaskSummary(rs.getObject("id",UUID.class),rs.getString("title"),rs.getString("description"),Category.valueOf(rs.getString("category")),rs.getObject("responsible_user_id",UUID.class),Priority.valueOf(rs.getString("priority")),rs.getObject("starts_on",LocalDate.class),rs.getObject("due_on",LocalDate.class),rs.getObject("due_time",LocalTime.class),Status.valueOf(rs.getString("status")),List.copyOf(labels),rs.getString("notes"),rs.getString("source_module")==null?null:SourceModule.valueOf(rs.getString("source_module")),rs.getObject("source_record_id",UUID.class),Recurrence.valueOf(rs.getString("recurrence")),rs.getObject("recurrence_until",LocalDate.class),(Integer)rs.getObject("reminder_minutes"),rs.getBoolean("notify_email"),rs.getBoolean("simulated"),rs.getObject("archived_at",OffsetDateTime.class)!=null,rs.getLong("version"),rs.getObject("created_at",OffsetDateTime.class),rs.getObject("updated_at",OffsetDateTime.class),subtasks);}
    private TaskSummary withSubtasks(TaskSummary t,List<Subtask> s){return new TaskSummary(t.id(),t.title(),t.description(),t.category(),t.responsibleUserId(),t.priority(),t.startsOn(),t.dueOn(),t.dueTime(),t.status(),t.labels(),t.notes(),t.sourceModule(),t.sourceRecordId(),t.recurrence(),t.recurrenceUntil(),t.reminderMinutes(),t.notifyEmail(),t.simulated(),t.archived(),t.version(),t.createdAt(),t.updatedAt(),s);}
    private TaskSummary load(SimulationWorkspaceAccess.Scope s,UUID id){String col=s.personal()?"personal_workspace_id":"business_id";TaskSummary t=db.sql("SELECT * FROM agenda_tasks WHERE "+col+"=? AND id=?").params(s.id(),id).query((rs,n)->task(rs,List.of())).optional().orElseThrow(AgendaService::notFound);List<Subtask> subs=db.sql("SELECT id,title,completed,sort_order FROM agenda_task_subtasks WHERE task_id=? ORDER BY sort_order").param(id).query((rs,n)->new Subtask(rs.getObject(1,UUID.class),rs.getString(2),rs.getBoolean(3),rs.getInt(4))).list();return withSubtasks(t,subs);}
    private void validate(TaskInput x,SimulationWorkspaceAccess.Scope s,UUID user){if(x.title()==null||x.title().isBlank()||x.category()==null||x.priority()==null||x.status()==null||x.recurrence()==null)throw badRequest("INVALID_TASK");if((x.sourceModule()==null)!=(x.sourceRecordId()==null))throw badRequest("INVALID_TASK_SOURCE");if(x.dueOn()!=null&&x.startsOn()!=null&&x.dueOn().isBefore(x.startsOn()))throw badRequest("TASK_DEADLINE_BEFORE_START");if(x.recurrence()!=Recurrence.NONE&&x.dueOn()==null)throw badRequest("RECURRENCE_REQUIRES_DATE");if(x.recurrenceUntil()!=null&&x.dueOn()!=null&&x.recurrenceUntil().isBefore(x.dueOn()))throw badRequest("INVALID_RECURRENCE_END");if(x.reminderMinutes()!=null&&!Set.of(0,15,60,1440,10080).contains(x.reminderMinutes()))throw badRequest("INVALID_REMINDER");if(x.notifyEmail()&&x.reminderMinutes()==null)throw badRequest("EMAIL_REQUIRES_REMINDER");if(x.subtasks()!=null&&x.subtasks().size()>50)throw badRequest("TOO_MANY_SUBTASKS");validateAssignee(s,x.responsibleUserId());validateReference(s,x.sourceModule(),x.sourceRecordId());}
    private void validateAssignee(SimulationWorkspaceAccess.Scope s,UUID id){if(id==null)return;boolean valid=s.personal()?db.sql("SELECT EXISTS(SELECT 1 FROM personal_workspaces WHERE id=? AND user_id=?)").params(s.id(),id).query(Boolean.class).single():db.sql("SELECT EXISTS(SELECT 1 FROM business_memberships WHERE business_id=? AND user_id=? AND state='ACTIVE')").params(s.id(),id).query(Boolean.class).single();if(!valid)throw notFound();}
    private void validateReference(SimulationWorkspaceAccess.Scope s,SourceModule module,UUID id){if(module==null)return;String sql=switch(module){case OPPORTUNITY->"SELECT EXISTS(SELECT 1 FROM commercial_opportunities WHERE id=? AND "+(s.personal()?"personal_workspace_id":"business_id")+"=?)";case PROPOSAL->"SELECT EXISTS(SELECT 1 FROM commercial_proposals WHERE id=? AND "+(s.personal()?"personal_workspace_id":"business_id")+"=?)";case CONTRACT->"SELECT EXISTS(SELECT 1 FROM administrative_contracts WHERE id=? AND "+(s.personal()?"personal_workspace_id":"business_id")+"=?)";case DOCUMENT->"SELECT EXISTS(SELECT 1 FROM workspace_documents WHERE id=? AND "+(s.personal()?"personal_workspace_id":"business_id")+"=?)";case CHECKLIST->"SELECT EXISTS(SELECT 1 FROM opportunity_document_requirements r JOIN opportunity_document_checklists c ON c.id=r.checklist_id WHERE r.id=? AND c."+(s.personal()?"personal_workspace_id":"business_id")+"=?)";case PROCUREMENT->"SELECT EXISTS(SELECT 1 FROM monitoring_matches m JOIN monitoring_profiles p ON p.id=m.profile_id WHERE m.procurement_id=? AND p."+(s.personal()?"personal_workspace_id":"business_id")+"=?)";};if(!db.sql(sql).params(id,s.id()).query(Boolean.class).single())throw notFound();}
    private void saveSubtasks(UUID task,List<SubtaskInput> subtasks){if(subtasks==null)return;int i=0;for(SubtaskInput s:subtasks){if(s.title()==null||s.title().isBlank())throw badRequest("INVALID_SUBTASK");db.sql("INSERT INTO agenda_task_subtasks(id,task_id,title,completed,sort_order) VALUES (?,?,?,?,?)").params(UUID.randomUUID(),task,s.title().strip(),s.completed(),i++).update();}}
    private void history(UUID task,UUID user,String type,Map<String,String> values){try{db.sql("INSERT INTO agenda_task_history(id,task_id,actor_user_id,event_type,details) VALUES (?,?,?, ?,CAST(? AS jsonb))").params(UUID.randomUUID(),task,user,type,json.writeValueAsString(values)).update();}catch(Exception e){throw new IllegalStateException("Could not store task history",e);}}
    private String labels(List<String> values){try{return json.writeValueAsString(values==null?List.of():values.stream().map(String::strip).filter(v->!v.isBlank()).distinct().limit(20).toList());}catch(Exception e){throw new IllegalStateException(e);}}
    private Optional<Status> occurrenceStatus(UUID id,LocalDate date){return db.sql("SELECT status FROM agenda_task_occurrences WHERE task_id=? AND occurrence_on=?").params(id,date).query(String.class).optional().map(v->v.equals("COMPLETED")?Status.COMPLETED:Status.CANCELLED);}
    static boolean occurs(LocalDate anchor,Recurrence recurrence,LocalDate date){if(date.isBefore(anchor))return false;return switch(recurrence){case NONE->date.equals(anchor);case DAILY->true;case WEEKLY->(date.toEpochDay()-anchor.toEpochDay())%7==0;case MONTHLY->{long months=java.time.temporal.ChronoUnit.MONTHS.between(anchor.withDayOfMonth(1),date.withDayOfMonth(1));LocalDate candidate=LocalDate.of(date.getYear(),date.getMonth(),Math.min(anchor.getDayOfMonth(),date.lengthOfMonth()));yield months>=0&&date.equals(candidate);}};}
    static LocalDate next(LocalDate anchor,LocalDate date,Recurrence recurrence){return switch(recurrence){case DAILY->date.plusDays(1);case WEEKLY->date.plusWeeks(1);case MONTHLY->{long n=java.time.temporal.ChronoUnit.MONTHS.between(anchor.withDayOfMonth(1),date.withDayOfMonth(1))+1;YearMonth month=YearMonth.from(anchor).plusMonths(n);yield month.atDay(Math.min(anchor.getDayOfMonth(),month.lengthOfMonth()));}case NONE->date.plusYears(100);};}
    private AgendaEvent taskEvent(TaskSummary t,LocalDate date,Status status,SimulationWorkspaceAccess.Scope scope){return new AgendaEvent("TASK:"+t.id()+":"+date,"TASK",t.title(),t.description(),date,t.dueTime(),status,status!=Status.COMPLETED&&(t.dueTime()!=null?LocalDateTime.of(date,t.dueTime()).atZone(zone).isBefore(ZonedDateTime.now(zone)):date.isBefore(LocalDate.now(zone))),t.simulated(),scope.personal(),t.sourceModule()==null?null:path(t.sourceModule(),t.sourceRecordId()),t.id(),date);}
    private String path(SourceModule m,UUID id){return switch(m){case PROCUREMENT->"/licitacoes";case OPPORTUNITY->"/oportunidades/"+id;case PROPOSAL->"/propostas";case DOCUMENT->"/documentos";case CONTRACT->"/contratos/"+id;case CHECKLIST->"/oportunidades";};}
    private Status parseStatus(String s){try{return Status.valueOf(s);}catch(Exception ignored){return Status.PENDING;}}
    private String name(Enum<?> value){return value==null?null:value.name();} private String clean(String s){return s==null?"":s.strip();}
    private void paging(int p,int s){if(p<0||s<1||s>100)throw badRequest("INVALID_PAGE");}
    private static ResponseStatusException notFound(){return new ResponseStatusException(HttpStatus.NOT_FOUND);} private static ResponseStatusException conflict(String c){return new ResponseStatusException(HttpStatus.CONFLICT,c);} private static ResponseStatusException badRequest(String c){return new ResponseStatusException(HttpStatus.BAD_REQUEST,c);}
}
