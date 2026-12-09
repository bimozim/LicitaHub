package br.com.licitahub.agenda;

import java.time.*;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class AgendaReminderScheduler {
    private final JdbcClient db;
    private final AgendaNotificationPort mail;
    private final ZoneId zone;
    private final int lookbackSeconds;

    AgendaReminderScheduler(JdbcClient db,AgendaNotificationPort mail,
            @Value("${licitahub.agenda.calendar-zone:${LICITAHUB_CALENDAR_ZONE:America/Campo_Grande}}") String zone,
            @Value("${licitahub.agenda.reminder-interval:60000}") int lookbackSeconds){this.db=db;this.mail=mail;this.zone=ZoneId.of(zone);this.lookbackSeconds=Math.max(60,lookbackSeconds/1000);}

    @Scheduled(fixedDelayString="${licitahub.agenda.reminder-interval:60000}")
    @Transactional
    void dispatch(){dispatchAt(ZonedDateTime.now(zone));}

    @Transactional
    void dispatchAt(ZonedDateTime now){
        ZonedDateTime windowStart=now.minusSeconds(lookbackSeconds);
        LocalDate start=windowStart.toLocalDate().minusDays(7),end=now.toLocalDate().plusDays(8);
        var tasks=db.sql("""
            SELECT t.id,t.personal_workspace_id,t.business_id,t.created_by,coalesce(t.responsible_user_id,t.created_by) recipient,
                   u.email,t.title,t.due_on,t.due_time,t.recurrence,t.recurrence_until,t.reminder_minutes,t.notify_email,t.status
            FROM agenda_tasks t JOIN users u ON u.id=coalesce(t.responsible_user_id,t.created_by)
            WHERE t.archived_at IS NULL AND t.status IN ('PENDING','IN_PROGRESS') AND t.reminder_minutes IS NOT NULL
              AND t.due_on<=? AND (t.due_on>=? OR t.recurrence<>'NONE') AND (t.recurrence='NONE' OR t.recurrence_until IS NULL OR t.recurrence_until>=?)
              AND u.state='ACTIVE'
            ORDER BY t.due_on,t.id LIMIT 500 FOR UPDATE OF t SKIP LOCKED
            """).params(end,start,start).query((rs,n)->new Candidate(rs.getObject("id",UUID.class),rs.getObject("personal_workspace_id",UUID.class),rs.getObject("business_id",UUID.class),rs.getObject("created_by",UUID.class),rs.getObject("recipient",UUID.class),rs.getString("email"),rs.getString("title"),rs.getObject("due_on",LocalDate.class),rs.getObject("due_time",LocalTime.class),Agenda.Recurrence.valueOf(rs.getString("recurrence")),rs.getObject("recurrence_until",LocalDate.class),rs.getInt("reminder_minutes"),rs.getBoolean("notify_email"))).list();
        for(Candidate task:tasks){
            LocalDate occurrence=task.dueOn();int guard=0;
            while(occurrence!=null&&!occurrence.isAfter(end)&&guard++<100){
                if(!occurrence.isBefore(start)&&(task.recurrence()==Agenda.Recurrence.NONE?occurrence.equals(task.dueOn()):AgendaService.occurs(task.dueOn(),task.recurrence(),occurrence))){
                    ZonedDateTime due=LocalDateTime.of(occurrence,task.dueTime()==null?LocalTime.of(9,0):task.dueTime()).atZone(zone);
                    ZonedDateTime alert=due.minusMinutes(task.reminderMinutes());
                    boolean alreadyCompleted=db.sql("SELECT EXISTS(SELECT 1 FROM agenda_task_occurrences WHERE task_id=? AND occurrence_on=?)").params(task.id(),occurrence).query(Boolean.class).single();
                    if(!alreadyCompleted&&!alert.isAfter(now)&&alert.isAfter(windowStart)&&due.isAfter(now))enqueue(task,occurrence,due);
                }
                occurrence=AgendaService.next(task.dueOn(),occurrence,task.recurrence());
                if(task.recurrence()==Agenda.Recurrence.NONE||task.recurrenceUntil()!=null&&occurrence.isAfter(task.recurrenceUntil()))break;
            }
        }
    }

    private void enqueue(Candidate task,LocalDate occurrence,ZonedDateTime due){
        String dedupe="AGENDA:"+task.id()+":"+occurrence+":"+task.reminderMinutes()+":"+task.recipient();UUID notification=UUID.randomUUID();
        String title="Lembrete: "+task.title();String body="Prazo em "+occurrence+" às "+(task.dueTime()==null?"09:00":task.dueTime())+" ("+zone.getId()+").";
        int inserted=db.sql("INSERT INTO agenda_notifications(id,personal_workspace_id,business_id,task_id,recipient_user_id,occurrence_on,reminder_minutes,dedupe_key,title,body,email_queued) VALUES (?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(dedupe_key) DO NOTHING")
                .params(notification,task.personal(),task.business(),task.id(),task.recipient(),occurrence,task.reminderMinutes(),dedupe,title,body,task.notifyEmail()).update();
        if(inserted==1&&task.notifyEmail())mail.queueReminder(task.recipient(),notification,task.email(),title,body,due.toInstant());
    }
    private record Candidate(UUID id,UUID personal,UUID business,UUID createdBy,UUID recipient,String email,String title,LocalDate dueOn,LocalTime dueTime,Agenda.Recurrence recurrence,LocalDate recurrenceUntil,int reminderMinutes,boolean notifyEmail){}
}
