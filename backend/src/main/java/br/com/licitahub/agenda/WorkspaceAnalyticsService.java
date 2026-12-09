package br.com.licitahub.agenda;

import br.com.licitahub.business.SimulationWorkspaceAccess;
import br.com.licitahub.business.SimulationWorkspaceAccess.Scope;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static br.com.licitahub.agenda.WorkspaceAnalytics.*;

@Service
class WorkspaceAnalyticsService {
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    private static final Set<String> CRM_REPORT_SECTIONS = Set.of("SUMMARY", "PERFORMANCE", "ACTIVE", "CLOSED",
            "SUCCESS", "VALUES", "FUNNEL", "EVOLUTION", "AUTHORITIES", "DEADLINES");
    private final JdbcClient db;
    private final SimulationWorkspaceAccess access;
    private final AgendaService agenda;
    private final ZoneId zone;

    WorkspaceAnalyticsService(JdbcClient db, SimulationWorkspaceAccess access, AgendaService agenda,
            @Value("${licitahub.agenda.calendar-zone:${LICITAHUB_CALENDAR_ZONE:America/Campo_Grande}}") String zone) {
        this.db=db; this.access=access; this.agenda=agenda; this.zone=ZoneId.of(zone);
    }

    @Transactional(readOnly=true)
    OpportunityCrmMetrics opportunityCrm(UUID user, UUID workspace, LocalDate from, LocalDate to) {
        Scope scope=access.resolve(user,workspace,false); period(from,to,false);
        boolean includeInternal=access.financialVisibility(user,workspace)!=SimulationWorkspaceAccess.FinancialVisibility.PUBLIC_VALUES_ONLY;
        String column=column(scope), name=workspaceName(scope);
        Object[] current=db.sql("""
                SELECT count(*) FILTER (WHERE stage NOT IN ('WON','LOST','DISCARDED')),
                       count(*) FILTER (WHERE stage IN ('PROPOSAL_SENT','IN_DISPUTE','WAITING_RESULT')),
                       coalesce(sum(CASE WHEN estimated_value_source='OFFICIAL' OR ? THEN coalesce(estimated_value,0) ELSE 0 END)
                           FILTER (WHERE stage NOT IN ('WON','LOST','DISCARDED')),0),
                       count(*) FILTER (WHERE stage='WON'),count(*) FILTER (WHERE stage='LOST'),
                       (SELECT count(*) FROM commercial_opportunities s WHERE s.%s=? AND s.archived_at IS NULL AND s.source='SIMULATION')
                FROM commercial_opportunities WHERE %s=? AND archived_at IS NULL AND source<>'SIMULATION'
                """.formatted(column,column)).params(includeInternal,workspace,workspace)
                .query((rs,n)->new Object[]{rs.getLong(1),rs.getLong(2),rs.getBigDecimal(3),rs.getLong(4),rs.getLong(5),rs.getLong(6)}).single();
        List<OpportunityStageMetric> funnel=db.sql("""
                SELECT stage,count(*),coalesce(sum(CASE WHEN estimated_value_source='OFFICIAL' OR ? THEN coalesce(estimated_value,0) ELSE 0 END),0)
                FROM commercial_opportunities WHERE %s=? AND archived_at IS NULL AND source<>'SIMULATION'
                GROUP BY stage ORDER BY array_position(ARRAY['IDENTIFIED','ANALYSIS','PREPARATION','PROPOSAL_SENT','IN_DISPUTE','WAITING_RESULT','WON','LOST','DISCARDED'],stage)
                """.formatted(column)).params(includeInternal,workspace)
                .query((rs,n)->new OpportunityStageMetric(rs.getString(1),rs.getLong(2),money(rs.getBigDecimal(3)))).list();
        Object[] outcomes=db.sql("""
                SELECT count(*) FILTER (WHERE stage='WON'),count(*) FILTER (WHERE stage='LOST')
                FROM commercial_opportunities WHERE %s=? AND archived_at IS NULL AND source<>'SIMULATION'
                  AND stage IN ('WON','LOST') AND updated_at>=? AND updated_at<?
                """.formatted(column)).params(workspace,startAt(from),endExclusive(to))
                .query((rs,n)->new Object[]{rs.getLong(1),rs.getLong(2)}).single();
        long wins=(long)outcomes[0], losses=(long)outcomes[1], denominator=wins+losses;
        BigDecimal success=denominator==0?ZERO:BigDecimal.valueOf(wins).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(denominator),2,RoundingMode.HALF_UP);
        List<OpportunityAuthorityMetric> authorities=db.sql("""
                SELECT coalesce(nullif(btrim(contracting_authority),''),'Não informado'),count(*),
                       coalesce(sum(CASE WHEN estimated_value_source='OFFICIAL' OR ? THEN coalesce(estimated_value,0) ELSE 0 END),0)
                FROM commercial_opportunities WHERE %s=? AND archived_at IS NULL AND source<>'SIMULATION'
                  AND created_at>=? AND created_at<? GROUP BY 1 ORDER BY 2 DESC,1 LIMIT 8
                """.formatted(column)).params(includeInternal,workspace,startAt(from),endExclusive(to))
                .query((rs,n)->new OpportunityAuthorityMetric(rs.getString(1),rs.getLong(2),money(rs.getBigDecimal(3)))).list();
        List<OpportunityTrendPoint> evolution=opportunityEvolution(scope,from,to);
        return new OpportunityCrmMetrics(name,access.isDemoWorkspace(workspace),from,to,includeInternal,
                (long)current[0],(long)current[1],money((BigDecimal)current[2]),(long)current[3],(long)current[4],(long)current[5],
                wins,losses,success,funnel,evolution,authorities,List.of(),List.of(),List.of(),OffsetDateTime.now());
    }

    @Transactional(readOnly=true)
    OpportunityCrmReport opportunityCrmReport(UUID user, UUID workspace, LocalDate from, LocalDate to,
            String chartType, List<String> requestedSections) {
        List<String> sections=requestedSections==null?List.of():requestedSections.stream()
                .map(value->value==null?"":value.toUpperCase(Locale.ROOT)).distinct().toList();
        if(sections.isEmpty()||sections.stream().anyMatch(value->!CRM_REPORT_SECTIONS.contains(value)))throw badRequest();
        String normalizedChart=chartType==null?"LINE":chartType.toUpperCase(Locale.ROOT);
        if(!Set.of("LINE","BAR").contains(normalizedChart))throw badRequest();
        OpportunityCrmMetrics metrics=opportunityCrm(user,workspace,from,to);
        Scope scope=access.resolve(user,workspace,false);String c=column(scope);
        boolean values=metrics.includesInternalEstimates();
        List<OpportunityCrmRow> active=sections.contains("ACTIVE")?crmRows(scope,
                "stage NOT IN ('WON','LOST','DISCARDED') AND created_at>=? AND created_at<?",startAt(from),endExclusive(to),values):List.of();
        List<OpportunityCrmRow> closed=sections.contains("CLOSED")?crmRows(scope,
                "stage IN ('WON','LOST') AND updated_at>=? AND updated_at<?",startAt(from),endExclusive(to),values):List.of();
        List<OpportunityCrmRow> deadlines=sections.contains("DEADLINES")?crmRows(scope,
                "stage NOT IN ('WON','LOST','DISCARDED') AND proposal_deadline>=? AND proposal_deadline<?",startAt(from),endExclusive(to),values):List.of();
        if(active.size()+closed.size()+deadlines.size()>5000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Reduza o período ou selecione menos seções para exportar no máximo 5.000 linhas.");
        return new OpportunityCrmReport(metrics.workspaceName(),metrics.simulatedWorkspace(),from,to,normalizedChart,
                List.copyOf(sections),new OpportunityCrmMetrics(metrics.workspaceName(),metrics.simulatedWorkspace(),from,to,
                metrics.includesInternalEstimates(),metrics.active(),metrics.proposal(),metrics.activeEstimatedValue(),metrics.won(),metrics.lost(),
                metrics.simulated(),metrics.winsInPeriod(),metrics.lossesInPeriod(),metrics.successRate(),metrics.funnel(),metrics.evolution(),
                metrics.authorities(),active,closed,deadlines,metrics.generatedAt()));
    }

    private List<OpportunityTrendPoint> opportunityEvolution(Scope scope,LocalDate from,LocalDate to) {
        boolean daily=ChronoUnit.DAYS.between(from,to)<=31;
        String unit=daily?"day":"month", format=daily?"YYYY-MM-DD":"YYYY-MM";
        String c=column(scope);
        List<Object[]> rows=db.sql("""
                WITH events AS (
                  SELECT date_trunc(?,created_at AT TIME ZONE ?) AS bucket,'CREATED' AS kind
                  FROM commercial_opportunities WHERE %s=? AND archived_at IS NULL AND source<>'SIMULATION' AND created_at>=? AND created_at<?
                  UNION ALL
                  SELECT date_trunc(?,h.created_at AT TIME ZONE ?),h.details->>'to'
                  FROM opportunity_history h JOIN commercial_opportunities o ON o.id=h.opportunity_id
                  WHERE o.%s=? AND o.archived_at IS NULL AND o.source<>'SIMULATION' AND h.event_type='STAGE_CHANGED'
                    AND h.details->>'to' IN ('WON','LOST') AND h.created_at>=? AND h.created_at<?
                ) SELECT to_char(bucket,?),count(*) FILTER (WHERE kind='CREATED'),count(*) FILTER (WHERE kind='WON'),count(*) FILTER (WHERE kind='LOST')
                  FROM events GROUP BY bucket ORDER BY bucket
                """.formatted(c,c)).params(unit,zone.getId(),scope.id(),startAt(from),endExclusive(to),unit,zone.getId(),
                scope.id(),startAt(from),endExclusive(to),format)
                .query((rs,n)->new Object[]{rs.getString(1),rs.getLong(2),rs.getLong(3),rs.getLong(4)}).list();
        Map<String,OpportunityTrendPoint> points=new TreeMap<>();
        if(daily){for(LocalDate date=from;!date.isAfter(to);date=date.plusDays(1)){String key=date.toString();points.put(key,new OpportunityTrendPoint(key,0,0,0));}}
        else {for(YearMonth month=YearMonth.from(from);!month.isAfter(YearMonth.from(to));month=month.plusMonths(1)){String key=month.toString();points.put(key,new OpportunityTrendPoint(key,0,0,0));}}
        for(Object[] row:rows)points.put((String)row[0],new OpportunityTrendPoint((String)row[0],(long)row[1],(long)row[2],(long)row[3]));
        return List.copyOf(points.values());
    }

    private List<OpportunityCrmRow> crmRows(Scope scope,String predicate,
            OffsetDateTime fromAt,OffsetDateTime toAt,boolean includeInternal) {
        String c=column(scope);
        return db.sql("""
                SELECT title,stage,coalesce(nullif(btrim(contracting_authority),''),'Não informado'),source,
                  CASE WHEN estimated_value_source='OFFICIAL' OR ? THEN estimated_value END,estimated_value_source,
                  CASE WHEN ? THEN proposed_value END,proposal_deadline,(created_at AT TIME ZONE ?)::date
                FROM commercial_opportunities WHERE %s=? AND archived_at IS NULL AND source<>'SIMULATION' AND %s
                ORDER BY proposal_deadline NULLS LAST,created_at DESC,id LIMIT 5001
                """.formatted(c,predicate)).params(includeInternal,includeInternal,zone.getId(),scope.id(),fromAt,toAt)
                .query((rs,n)->new OpportunityCrmRow(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                        rs.getBigDecimal(5),rs.getString(6),rs.getBigDecimal(7),rs.getObject(8,OffsetDateTime.class),rs.getObject(9,LocalDate.class))).list();
    }

    @Transactional(readOnly=true)
    Dashboard dashboard(UUID user, UUID workspace, LocalDate from, LocalDate to) {
        Scope scope=access.resolve(user,workspace,false); period(from,to,false);
        boolean demo=access.isDemoWorkspace(workspace); boolean financialAllowed=access.canReadFinancialData(user,workspace);
        String col=column(scope), name=workspaceName(scope);
        long monitored=count("SELECT count(DISTINCT m.procurement_id) FROM monitoring_matches m JOIN monitoring_profiles p ON p.id=m.profile_id WHERE p."+col+"=? AND p.enabled",workspace);
        long compatible=count("SELECT count(DISTINCT m.procurement_id) FROM monitoring_matches m JOIN monitoring_profiles p ON p.id=m.profile_id WHERE p."+col+"=? AND p.enabled AND m.score>=p.minimum_score AND m.state<>'DISMISSED'",workspace);
        long opportunities=count("SELECT count(*) FROM commercial_opportunities WHERE "+col+"=? AND archived_at IS NULL AND source<>'SIMULATION' AND created_at>=? AND created_at<?",workspace,startAt(from),endExclusive(to));
        long simulatedOpp=count("SELECT count(*) FROM commercial_opportunities WHERE "+col+"=? AND archived_at IS NULL AND (source='SIMULATION' OR ?)",workspace,demo);
        long proposals=count("SELECT count(*) FROM commercial_proposals WHERE "+col+"=? AND archived_at IS NULL AND simulated=false AND issued_on BETWEEN ? AND ?",workspace,from,to);
        long simulatedProposals=count("SELECT count(*) FROM commercial_proposals WHERE "+col+"=? AND archived_at IS NULL AND (simulated OR ?)",workspace,demo);
        long activeContracts=count("SELECT count(*) FROM administrative_contracts WHERE "+col+"=? AND archived_at IS NULL AND simulated=false AND status='ACTIVE' AND (starts_on IS NULL OR starts_on<=?) AND (ends_on IS NULL OR ends_on>=?)",workspace,to,to);
        long simulatedContracts=count("SELECT count(*) FROM administrative_contracts WHERE "+col+"=? AND archived_at IS NULL AND (simulated OR ?)",workspace,demo);
        long expiredDocs=count("SELECT count(*) FROM workspace_documents WHERE "+col+"=? AND archived_at IS NULL AND expires_on<?",workspace,to);
        long overdueTasks=count("SELECT count(*) FROM agenda_tasks WHERE "+col+"=? AND archived_at IS NULL AND due_on<? AND status NOT IN ('COMPLETED','CANCELLED')",workspace,LocalDate.now(zone));
        long won=count("SELECT count(*) FROM commercial_opportunities WHERE "+col+"=? AND archived_at IS NULL AND source<>'SIMULATION' AND stage='WON' AND updated_at>=? AND updated_at<?",workspace,startAt(from),endExclusive(to));
        long lost=count("SELECT count(*) FROM commercial_opportunities WHERE "+col+"=? AND archived_at IS NULL AND source<>'SIMULATION' AND stage='LOST' AND updated_at>=? AND updated_at<?",workspace,startAt(from),endExclusive(to));
        long discarded=count("SELECT count(*) FROM commercial_opportunities WHERE "+col+"=? AND archived_at IS NULL AND source<>'SIMULATION' AND stage='DISCARDED' AND updated_at>=? AND updated_at<?",workspace,startAt(from),endExclusive(to));
        long proposalOutcomes=count("SELECT count(*) FROM commercial_proposals WHERE "+col+"=? AND archived_at IS NULL AND simulated=false AND status IN ('SENT','ACCEPTED','REJECTED') AND issued_on BETWEEN ? AND ?",workspace,from,to);
        long accepted=count("SELECT count(*) FROM commercial_proposals WHERE "+col+"=? AND archived_at IS NULL AND simulated=false AND status='ACCEPTED' AND issued_on BETWEEN ? AND ?",workspace,from,to);
        BigDecimal conversion=proposalOutcomes==0?ZERO:BigDecimal.valueOf(accepted).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(proposalOutcomes),2,RoundingMode.HALF_UP);
        List<FunnelStage> funnel=db.sql("SELECT stage,count(*) FROM commercial_opportunities WHERE "+col+"=? AND archived_at IS NULL AND source<>'SIMULATION' GROUP BY stage ORDER BY stage")
                .param(workspace).query((rs,n)->new FunnelStage(rs.getString(1),rs.getLong(2))).list();
        List<MonthlyPoint> monthly=monthly(scope,from,to,demo);
        List<Distribution> modalities=distribution("SELECT coalesce(p.modality_name,'Não informado'),count(DISTINCT o.id) FROM commercial_opportunities o LEFT JOIN pncp_public_procurements p ON p.id=o.source_procurement_id WHERE o."+col+"=? AND o.archived_at IS NULL AND o.source<>'SIMULATION' AND o.created_at>=? AND o.created_at<? GROUP BY 1 ORDER BY 2 DESC,1 LIMIT 8",workspace,startAt(from),endExclusive(to));
        List<Distribution> authorities=distribution("SELECT coalesce(nullif(btrim(o.contracting_authority),''),'Não informado'),count(*) FROM commercial_opportunities o WHERE o."+col+"=? AND o.archived_at IS NULL AND o.source<>'SIMULATION' AND o.created_at>=? AND o.created_at<? GROUP BY 1 ORDER BY 2 DESC,1 LIMIT 8",workspace,startAt(from),endExclusive(to));
        List<Distribution> locations=distribution("SELECT coalesce(nullif(concat_ws(', ',nullif(btrim(p.municipality_name),''),nullif(btrim(p.uf),'')),''),'Não informado'),count(DISTINCT o.id) FROM commercial_opportunities o LEFT JOIN pncp_public_procurements p ON p.id=o.source_procurement_id WHERE o."+col+"=? AND o.archived_at IS NULL AND o.source<>'SIMULATION' AND o.created_at>=? AND o.created_at<? GROUP BY 1 ORDER BY 2 DESC,1 LIMIT 8",workspace,startAt(from),endExclusive(to));
        List<Distribution> proposalStates=distribution("SELECT status,count(*) FROM commercial_proposals WHERE "+col+"=? AND archived_at IS NULL AND simulated=false AND issued_on BETWEEN ? AND ? GROUP BY status ORDER BY 2 DESC,status",workspace,from,to);
        List<Distribution> lossReasons=distribution("SELECT concat(CASE h.details->>'to' WHEN 'LOST' THEN 'Perda' ELSE 'Descarte' END,' · ',coalesce(nullif(btrim(h.details->>'reason'),''),'Não informado')),count(*) FROM opportunity_history h JOIN commercial_opportunities o ON o.id=h.opportunity_id WHERE o."+col+"=? AND o.archived_at IS NULL AND o.source<>'SIMULATION' AND h.event_type='STAGE_CHANGED' AND h.details->>'to' IN ('LOST','DISCARDED') AND h.created_at>=? AND h.created_at<? GROUP BY 1 ORDER BY 2 DESC,1 LIMIT 8",workspace,startAt(from),endExclusive(to));
        LocalDate today=LocalDate.now(zone);
        Agenda.AgendaView agendaView=agenda.events(user,workspace,today.minusDays(30),today.plusDays(31),Agenda.ScopeView.ALL);
        List<Agenda.AgendaEvent> attention=agendaView.items().stream().filter(e->e.overdue()||!e.dueOn().isBefore(today))
                .sorted(java.util.Comparator.comparing(Agenda.AgendaEvent::dueOn).thenComparing(Agenda.AgendaEvent::title)).limit(24).toList();
        long upcoming=agendaView.items().stream().filter(e->!e.overdue()&&!e.dueOn().isBefore(today)&&!e.dueOn().isAfter(today.plusDays(30))).count();
        long personalOpp=scope.personal()?count("SELECT count(*) FROM commercial_opportunities WHERE "+col+"=? AND archived_at IS NULL AND source<>'SIMULATION'",workspace):0;
        long personalProposal=scope.personal()?count("SELECT count(*) FROM commercial_proposals WHERE "+col+"=? AND archived_at IS NULL AND simulated=false",workspace):0;
        long personalTasks=scope.personal()?count("SELECT count(*) FROM agenda_tasks WHERE "+col+"=? AND archived_at IS NULL AND status NOT IN ('COMPLETED','CANCELLED')",workspace):0;
        Financial financial=financialAllowed?financial(scope,from,to,demo):null;
        return new Dashboard(workspace,name,scope.personal()?"PERSONAL":demo?"DEMO":"BUSINESS",from,to,
                new Commercial(monitored,compatible,opportunities,proposals,conversion,activeContracts,expiredDocs,
                        overdueTasks,upcoming,lost,discarded),financial,
                new Personal(personalOpp,personalProposal,personalTasks),
                new Simulated(simulatedOpp,simulatedProposals,simulatedContracts),funnel,monthly,modalities,authorities,locations,proposalStates,lossReasons,attention,
                List.of("Oportunidades: registros não arquivados criados no período; origem SIMULATION fica separada.",
                    "Conversão de propostas = propostas ACCEPTED ÷ (SENT + ACCEPTED + REJECTED) emitidas no período; zero quando o denominador é zero.",
                    "Oportunidades ganhas, perdidas e descartadas refletem o estágio atual com updated_at no período; não são eventos históricos.",
                    "Motivos de perda/descarte contam movimentações históricas do funil cujo destino foi LOST ou DISCARDED; cada movimentação é contada uma vez.",
                    "Modalidade, órgão e localização contam oportunidades distintas vinculadas a contratações PNCP no período; ausência de fonte aparece como Não informado.",
                    "Contratos vigentes: status ACTIVE e vigência que inclui o último dia do período.",
                    "Documentos vencidos: expires_on anterior ao último dia do período; validade não atesta autenticidade.",
                    "Tarefas atrasadas: vencimento anterior à data atual no fuso do calendário e estado não concluído/cancelado.",
                    "A agenda deriva prazos diretamente dos módulos de origem; atenção reúne pendências vencidas e próximos 30 dias.",
                    "Valores de contrato e financeiro são gerenciais, líquidos dos estornos; não constituem demonstração contábil."));
    }

    @Transactional(readOnly=true)
    ReportPage report(UUID user,UUID workspace,String type,LocalDate from,LocalDate to,int page,int pageSize) {
        Scope scope=access.resolve(user,workspace,false);
        String normalized=type==null?"":type.toUpperCase(Locale.ROOT);
        period(from,to,"AGENDA".equals(normalized));
        if(page<0||page>100_000||pageSize<1||pageSize>100)throw badRequest();
        if(!List.of("OPPORTUNITIES","PROPOSALS","CONTRACTS","FINANCIAL","DOCUMENTS","AGENDA","TASKS","PERFORMANCE").contains(normalized))throw badRequest();
        boolean financialType=List.of("OPPORTUNITIES","PROPOSALS","CONTRACTS","FINANCIAL","PERFORMANCE").contains(normalized);
        if(financialType&&!access.canReadFinancialData(user,workspace))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if("AGENDA".equals(normalized)){
            Agenda.AgendaView v=agenda.events(user,workspace,from,to,Agenda.ScopeView.ALL);
            List<String> columns=List.of("Data","Horário","Origem","Compromisso","Estado","Simulado");
            List<List<String>> rows=v.items().stream().skip((long)page*pageSize).limit(pageSize).map(e->List.of(e.dueOn().toString(),e.dueTime()==null?"":e.dueTime().toString(),e.source(),e.title(),e.overdue()?"ATRASADO":e.status().name(),Boolean.toString(e.simulated()))).toList();
            return new ReportPage(normalized,workspaceName(scope),access.isDemoWorkspace(workspace),from,to,columns,rows,v.items().size(),page,pageSize,OffsetDateTime.now());
        }
        boolean demo=access.isDemoWorkspace(workspace);
        ReportQuery query=reportQuery(normalized,demo);String column=column(scope);
        String sql=query.sql().replace("{scope}",column);
        Object periodStart=query.timestampRange()?startAt(from):from;
        Object periodEnd=query.timestampRange()?endExclusive(to):to;
        long total=db.sql("SELECT count(*) FROM ("+sql+") report_rows").params(workspace,periodStart,periodEnd).query(Long.class).single();
        List<List<String>> rows=db.sql(sql+" LIMIT ? OFFSET ?").params(workspace,periodStart,periodEnd,pageSize,(long)page*pageSize)
                .query((rs,n)->row(rs,query.columns().size())).list();
        return new ReportPage(normalized,workspaceName(scope),demo,from,to,query.columns(),rows,total,page,pageSize,OffsetDateTime.now());
    }

    ReportPage export(UUID user,UUID workspace,String type,LocalDate from,LocalDate to){
        ReportPage first=report(user,workspace,type,from,to,0,100);
        if(first.total()>5000)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Selecione um período menor para exportar no máximo 5.000 linhas.");
        if(first.total()<=first.pageSize())return first;
        List<List<String>> rows=new ArrayList<>(first.rows());
        for(int p=1;p*first.pageSize()<first.total();p++)rows.addAll(report(user,workspace,type,from,to,p,100).rows());
        return new ReportPage(first.type(),first.workspaceName(),first.simulated(),from,to,first.columns(),List.copyOf(rows),first.total(),0,rows.size(),first.generatedAt());
    }

    private Financial financial(Scope scope,LocalDate from,LocalDate to,boolean demo){
        String c=column(scope);LocalDate asOf=to;
        BigDecimal[] contractValues=db.sql("SELECT coalesce(sum(original_amount),0),coalesce(sum(current_amount),0) FROM administrative_contracts WHERE "+c+"=? AND archived_at IS NULL AND simulated=false")
                .param(scope.id()).query((rs,n)->new BigDecimal[]{rs.getBigDecimal(1),rs.getBigDecimal(2)}).single();
        BigDecimal[] ledgers=db.sql("""
          WITH scoped AS (SELECT id FROM administrative_contracts WHERE %s=? AND archived_at IS NULL AND simulated=false), entries AS (
            SELECT e.contract_id,e.entry_type,e.amount,e.occurred_on,e.due_on,r.entry_type AS reversed_type
            FROM contract_financial_entries e JOIN scoped c ON c.id=e.contract_id
            LEFT JOIN contract_financial_entries r ON r.id=e.reverses_entry_id
          ) SELECT
            coalesce(sum(CASE WHEN (entry_type='INVOICE' OR (entry_type='REVERSAL' AND reversed_type='INVOICE')) AND occurred_on>=? AND occurred_on<? THEN CASE WHEN entry_type='REVERSAL' THEN -amount ELSE amount END ELSE 0 END),0),
            coalesce(sum(CASE WHEN (entry_type='RECEIPT' OR (entry_type='REVERSAL' AND reversed_type='RECEIPT')) AND occurred_on>=? AND occurred_on<? THEN CASE WHEN entry_type='REVERSAL' THEN -amount ELSE amount END ELSE 0 END),0),
            coalesce(sum(CASE WHEN entry_type='INVOICE' THEN amount WHEN entry_type='REVERSAL' AND reversed_type='INVOICE' THEN -amount ELSE 0 END),0),
            coalesce(sum(CASE WHEN entry_type='RECEIPT' THEN amount WHEN entry_type='REVERSAL' AND reversed_type='RECEIPT' THEN -amount ELSE 0 END),0),
            count(DISTINCT CASE WHEN entry_type='INVOICE' AND due_on<current_date THEN contract_id END)
          FROM entries""".formatted(c)).params(scope.id(),startAt(from),endExclusive(to),startAt(from),endExclusive(to))
                .query((rs,n)->new BigDecimal[]{rs.getBigDecimal(1),rs.getBigDecimal(2),rs.getBigDecimal(3),rs.getBigDecimal(4),BigDecimal.valueOf(rs.getLong(5))}).single();
        long overdue=ledgers[4].longValue();
        long pendingDeliveries=count("SELECT count(*) FROM contract_deliveries d JOIN administrative_contracts c ON c.id=d.contract_id WHERE c."+c+"=? AND c.archived_at IS NULL AND c.simulated=false AND d.status IN ('PENDING','PARTIAL')",scope.id());
        long overdueDeliveries=count("SELECT count(*) FROM contract_deliveries d JOIN administrative_contracts c ON c.id=d.contract_id WHERE c."+c+"=? AND c.archived_at IS NULL AND c.simulated=false AND (d.status='OVERDUE' OR (d.due_on<current_date AND d.status IN ('PENDING','PARTIAL')))",scope.id());
        long pendingObligations=count("SELECT count(*) FROM contract_obligations o JOIN administrative_contracts c ON c.id=o.contract_id WHERE c."+c+"=? AND c.archived_at IS NULL AND c.simulated=false AND o.status IN ('PENDING','IN_PROGRESS')",scope.id());
        BigDecimal proposals=db.sql("SELECT coalesce(sum(round(i.quantity*i.unit_price*(1-i.discount_percent/100),2)),0) FROM commercial_proposals p JOIN commercial_proposal_items i ON i.proposal_id=p.id WHERE p."+c+"=? AND p.archived_at IS NULL AND p.simulated=false AND p.issued_on BETWEEN ? AND ?")
                .params(scope.id(),from,to).query(BigDecimal.class).single();
        BigDecimal balance=ledgers[2].subtract(ledgers[3]).setScale(2,RoundingMode.HALF_UP);
        return new Financial(money(contractValues[0]),money(contractValues[1]),money(ledgers[0]),money(ledgers[1]),balance,overdue,pendingDeliveries,overdueDeliveries,pendingObligations,money(proposals));
    }

    private List<MonthlyPoint> monthly(Scope s,LocalDate from,LocalDate to,boolean demo){
        YearMonth end=YearMonth.from(to),start=YearMonth.from(from);if(java.time.temporal.ChronoUnit.MONTHS.between(start,end)>11)start=end.minusMonths(11);
        String col=column(s);
        var opp=db.sql("SELECT to_char(date_trunc('month',created_at AT TIME ZONE ?),'YYYY-MM') m,count(*) FROM commercial_opportunities WHERE "+col+"=? AND archived_at IS NULL AND source<>'SIMULATION' AND created_at>=? AND created_at<? GROUP BY 1")
                .params(zone.getId(),s.id(),startAt(from),endExclusive(to)).query((rs,n)->new Object[]{rs.getString(1),rs.getLong(2)}).list();
        var money=db.sql("""
          SELECT to_char(date_trunc('month',e.occurred_on AT TIME ZONE ?),'YYYY-MM') m,
          coalesce(sum(CASE WHEN e.entry_type='INVOICE' THEN e.amount WHEN e.entry_type='REVERSAL' AND original.entry_type='INVOICE' THEN -e.amount ELSE 0 END),0),
          coalesce(sum(CASE WHEN e.entry_type='RECEIPT' THEN e.amount WHEN e.entry_type='REVERSAL' AND original.entry_type='RECEIPT' THEN -e.amount ELSE 0 END),0)
          FROM contract_financial_entries e JOIN administrative_contracts c ON c.id=e.contract_id
          LEFT JOIN contract_financial_entries original ON original.id=e.reverses_entry_id
          WHERE c.%s=? AND c.archived_at IS NULL AND c.simulated=false AND e.occurred_on>=? AND e.occurred_on<? GROUP BY 1""".formatted(col))
                .params(zone.getId(),s.id(),startAt(from),endExclusive(to)).query((rs,n)->new Object[]{rs.getString(1),rs.getBigDecimal(2),rs.getBigDecimal(3)}).list();
        List<MonthlyPoint> result=new ArrayList<>();for(YearMonth m=start;!m.isAfter(end);m=m.plusMonths(1)){
            String key=m.toString();long count=opp.stream().filter(r->key.equals(r[0])).mapToLong(r->(long)r[1]).findFirst().orElse(0);
            Object[] amounts=money.stream().filter(r->key.equals(r[0])).findFirst().orElse(new Object[]{key,ZERO,ZERO});
            result.add(new MonthlyPoint(key,count,money((BigDecimal)amounts[1]),money((BigDecimal)amounts[2])));
        }return List.copyOf(result);
    }

    private record ReportQuery(String sql,List<String> columns,boolean timestampRange){
        ReportQuery(String sql,List<String> columns){this(sql,columns,false);}
    }
    private ReportQuery reportQuery(String type,boolean demo){
        String c="{scope}";
        String realOpportunity=demo?"":" AND source<>'SIMULATION'";
        String realProposal=demo?"":" AND simulated=false";
        String realContract=demo?"":" AND simulated=false";
        String calendarZone="'"+zone.getId().replace("'","''").replace("\\","\\\\")+"'";
        String createdLocalDate="(created_at AT TIME ZONE "+calendarZone+")::date";
        return switch(type){
            case "OPPORTUNITIES"->new ReportQuery("SELECT title,stage,source,contracting_authority,coalesce(estimated_value,0)::text,coalesce(proposed_value,0)::text,coalesce(proposal_deadline::text,''),"+createdLocalDate+"::text FROM commercial_opportunities WHERE "+c+"=? AND archived_at IS NULL"+realOpportunity+" AND created_at>=? AND created_at<? ORDER BY created_at DESC,id",List.of("Oportunidade","Etapa","Origem","Órgão","Valor estimado interno (R$)","Valor pretendido (R$)","Prazo","Criada em"),true);
            case "PROPOSALS"->new ReportQuery("SELECT p.proposal_number::text,p.title,p.status,p.source,p.issued_on::text,coalesce(p.valid_until::text,''),coalesce(sum(round(i.quantity*i.unit_price*(1-i.discount_percent/100),2)),0)::text FROM commercial_proposals p LEFT JOIN commercial_proposal_items i ON i.proposal_id=p.id WHERE p."+c+"=? AND p.archived_at IS NULL"+realProposal+" AND p.issued_on BETWEEN ? AND ? GROUP BY p.id ORDER BY p.issued_on DESC,p.proposal_number",List.of("Número","Proposta","Estado","Origem","Emitida em","Validade","Valor ofertado (R$)"));
            case "CONTRACTS"->new ReportQuery("SELECT contract_number,status,contractor_name,contracting_authority,original_amount::text,current_amount::text,coalesce(starts_on::text,''),coalesce(ends_on::text,'') FROM administrative_contracts WHERE "+c+"=? AND archived_at IS NULL"+realContract+" AND coalesce(signed_on,"+createdLocalDate+") BETWEEN ? AND ? ORDER BY created_at DESC,id",List.of("Contrato","Estado informado","Contratada","Órgão","Valor original (R$)","Valor atualizado (R$)","Início","Término"));
            case "FINANCIAL"->new ReportQuery("SELECT c.contract_number,e.entry_type,e.occurred_on::text,coalesce(e.due_on::text,''),CASE WHEN e.entry_type='REVERSAL' THEN -e.amount ELSE e.amount END::text,coalesce(e.reference_number,'') FROM contract_financial_entries e JOIN administrative_contracts c ON c.id=e.contract_id WHERE c."+c+"=? AND c.archived_at IS NULL"+realContract+" AND e.occurred_on>=? AND e.occurred_on<? ORDER BY e.occurred_on DESC,e.id",List.of("Contrato","Lançamento","Ocorrido em","Vencimento","Valor registrado (R$)","Referência"),true);
            case "DOCUMENTS"->new ReportQuery("SELECT title,category,issuer,coalesce(reference_number,''),coalesce(issued_on::text,''),coalesce(expires_on::text,''),CASE WHEN expires_on IS NULL THEN 'SEM VENCIMENTO INFORMADO' WHEN expires_on<current_date THEN 'VENCIDO' WHEN expires_on<=current_date+30 THEN 'PRÓXIMO DO VENCIMENTO' ELSE 'VIGENTE' END FROM workspace_documents WHERE "+c+"=? AND archived_at IS NULL AND created_at>=? AND created_at<? ORDER BY expires_on NULLS LAST,title",List.of("Documento","Categoria","Emissor","Referência","Emitido em","Vencimento","Situação temporal"),true);
            case "TASKS"->new ReportQuery("SELECT title,category,status,priority,coalesce(starts_on::text,''),coalesce(due_on::text,''),CASE WHEN due_on<current_date AND status NOT IN ('COMPLETED','CANCELLED') THEN 'ATRASADA' ELSE 'NO PRAZO/ENCERRADA' END FROM agenda_tasks WHERE "+c+"=? AND archived_at IS NULL AND coalesce(due_on,starts_on,"+createdLocalDate+") BETWEEN ? AND ? ORDER BY due_on NULLS LAST,priority DESC,title",List.of("Tarefa","Categoria","Estado","Prioridade","Início","Prazo","Atraso"));
            case "PERFORMANCE"->new ReportQuery("SELECT stage,count(*)::text,coalesce(round(100.0*count(*)/nullif(sum(count(*)) over(),0),2),0)::text FROM commercial_opportunities WHERE "+c+"=? AND archived_at IS NULL"+realOpportunity+" AND updated_at>=? AND updated_at<? GROUP BY stage ORDER BY stage",List.of("Etapa atual","Oportunidades","Participação no funil (%)"),true);
            default->throw badRequest();
        };
    }

    private List<String> row(ResultSet rs,int size)throws SQLException{List<String> values=new ArrayList<>(size);for(int i=1;i<=size;i++){Object x=rs.getObject(i);values.add(x==null?"":x instanceof BigDecimal b?b.stripTrailingZeros().toPlainString():x.toString());}return List.copyOf(values);}
    private long count(String sql,Object...args){return db.sql(sql).params(args).query(Long.class).single();}
    private List<Distribution> distribution(String sql,Object...args){return db.sql(sql).params(args).query((rs,n)->new Distribution(rs.getString(1),rs.getLong(2))).list();}
    private OffsetDateTime startAt(LocalDate day){return day.atStartOfDay(zone).toOffsetDateTime();}
    private OffsetDateTime endExclusive(LocalDate day){return day.plusDays(1).atStartOfDay(zone).toOffsetDateTime();}
    private String workspaceName(Scope s){if(s.personal())return "Espaço pessoal";return db.sql("SELECT legal_name FROM businesses WHERE id=?").param(s.id()).query(String.class).single();}
    private String column(Scope s){return s.personal()?"personal_workspace_id":"business_id";}
    private BigDecimal money(BigDecimal value){return (value==null?BigDecimal.ZERO:value).setScale(2,RoundingMode.HALF_UP);}
    private void period(LocalDate from,LocalDate to,boolean agendaRange){LocalDate today=LocalDate.now(zone);if(from==null||to==null||to.isBefore(from)||to.isAfter(from.plusDays(365))||agendaRange&&to.isAfter(from.plusDays(61))||from.isBefore(today.minusYears(5))||to.isAfter(today.plusYears(1)))throw badRequest();}
    private ResponseStatusException badRequest(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Período, paginação ou tipo de relatório inválido.");}
}
