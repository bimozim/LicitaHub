package br.com.licitahub.proposals;

import br.com.licitahub.business.SimulationWorkspaceAccess;
import br.com.licitahub.business.SimulationWorkspaceAccess.Scope;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import static br.com.licitahub.proposals.Proposal.*;

@Service
@Transactional
class ProposalService {
    private final JdbcClient db;
    private final SimulationWorkspaceAccess access;
    private final JsonMapper json;

    ProposalService(JdbcClient db, SimulationWorkspaceAccess access, JsonMapper json) {
        this.db=db; this.access=access; this.json=json;
    }
    private static String column(Scope s){return s.personal()?"personal_workspace_id":"business_id";}

    @Transactional(readOnly=true)
    Page list(UUID user,UUID workspace,String search,Status status,Source source,boolean archived,int page,int size,Sort sort){
        Scope s=access.resolve(user,workspace,false); paging(search,page,size);
        Map<String,Object> p=new HashMap<>();p.put("workspace",workspace);p.put("search","%"+safe(search)+"%");
        String where=column(s)+"=:workspace AND archived_at IS "+(archived?"NOT ":"")+"NULL AND (lower(title) LIKE lower(:search) OR lower(object_description) LIKE lower(:search))";
        if(status!=null){where+=" AND status=:status";p.put("status",status.name());}
        if(source!=null){where+=" AND source=:source";p.put("source",source.name());}
        long total=db.sql("SELECT count(*) FROM commercial_proposals WHERE "+where).params(p).query(Long.class).single();
        String order=switch(sort==null?Sort.UPDATED_DESC:sort){case NUMBER_DESC->"proposal_number DESC";case VALIDITY_ASC->"valid_until NULLS LAST,updated_at DESC";case TITLE_ASC->"title";default->"updated_at DESC,id";};
        List<Summary> rows=db.sql(summarySql()+" WHERE "+where+" ORDER BY "+order+" LIMIT :limit OFFSET :offset")
                .params(p).param("limit",size).param("offset",(long)page*size).query((rs,n)->summary(rs)).list()
                .stream().map(row->presentSummary(user,workspace,row)).toList();
        String c=column(s);
        long drafts=count(c,workspace,"status='DRAFT' AND archived_at IS NULL");
        long review=count(c,workspace,"status='IN_REVIEW' AND archived_at IS NULL");
        long approved=count(c,workspace,"status='APPROVED' AND archived_at IS NULL");
        long archivedCount=count(c,workspace,"archived_at IS NOT NULL");
        return new Page(rows,total,page,size,drafts,review,approved,archivedCount);
    }
    private long count(String column,UUID workspace,String filter){return db.sql("SELECT count(*) FROM commercial_proposals WHERE "+column+"=? AND "+filter).param(workspace).query(Long.class).single();}

    View create(UUID user,UUID workspace,CreateInput input){
        Scope s=access.resolve(user,workspace,true);validateSource(s,input);
        Input f=canonicalProponent(s,input.fields());validateDates(f);
        UUID id=UUID.randomUUID();long number=nextNumber(s);String c=column(s);
        boolean simulated=input.simulated()||s.personal()||!s.realCompany()||input.source()==Source.SIMULATION;
        Map<String,Object> financial=Map.of("freight",f.freight(),"operationalExpenses",f.operationalExpenses(),"estimatedTaxPercent",f.estimatedTaxPercent(),"targetMarginPercent",f.targetMarginPercent());
        db.sql("INSERT INTO commercial_proposals(id,"+c+",proposal_number,source,opportunity_id,procurement_id,simulation_id,title,proponent_name,proponent_tax_id,contracting_authority,procurement_reference,object_description,responsible_user_id,issued_on,valid_until,delivery_terms,payment_terms,guarantees,notes,internal_notes,financials,simulated,created_by) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,CAST(? AS jsonb),?,?)")
          .params(id,workspace,number,input.source().name(),input.opportunityId(),input.procurementId(),input.simulationId(),f.title().strip(),f.proponentName().strip(),blank(f.proponentTaxId()),clean(f.contractingAuthority()),clean(f.procurementReference()),f.objectDescription().strip(),user,f.issuedOn(),f.validUntil(),clean(f.deliveryTerms()),clean(f.paymentTerms()),clean(f.guarantees()),clean(f.notes()),clean(f.internalNotes()),json.writeValueAsString(financial),simulated,user).update();
        replaceItems(id,f.items()); replaceDocuments(s,id,user,f.documentIds()); event(id,user,"CREATED",Map.of("number",number,"source",input.source().name()));
        return snapshot(s,id,user);
    }

    View get(UUID user,UUID workspace,UUID id){Scope s=access.resolve(user,workspace,false);return present(user,workspace,read(s,id));}

    View exportPdf(UUID user,UUID workspace,UUID id,Long version){
        var visibility=access.financialVisibility(user,workspace);
        if(visibility==br.com.licitahub.business.SimulationWorkspaceAccess.FinancialVisibility.PUBLIC_VALUES_ONLY)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        Scope s=access.resolve(user,workspace,false);
        View full;
        if(version==null) full=read(s,id);
        else {
            read(s,id);
            full=db.sql("SELECT snapshot::text FROM commercial_proposal_versions WHERE proposal_id=? AND version_number=?")
                    .params(id,version).query(String.class).optional().map(text->json.readValue(text,View.class)).orElseThrow(ProposalService::notFound);
        }
        return present(user,workspace,full);
    }

    View update(UUID user,UUID workspace,UUID id,Input input){
        Scope s=access.resolve(user,workspace,true);input=canonicalProponent(s,input);validateDates(input);View old=read(s,id);
        if(old.summary().archived()||old.summary().version()!=input.version())throw conflict();
        if(access.financialVisibility(user,workspace)!=br.com.licitahub.business.SimulationWorkspaceAccess.FinancialVisibility.FULL)
            input=preservePrivateInputs(input,old);
        Status next=old.summary().status()==Status.APPROVED?Status.IN_PREPARATION:old.summary().status();
        Map<String,Object> financial=Map.of("freight",input.freight(),"operationalExpenses",input.operationalExpenses(),"estimatedTaxPercent",input.estimatedTaxPercent(),"targetMarginPercent",input.targetMarginPercent());
        int changed=db.sql("UPDATE commercial_proposals SET title=?,proponent_name=?,proponent_tax_id=?,contracting_authority=?,procurement_reference=?,object_description=?,issued_on=?,valid_until=?,delivery_terms=?,payment_terms=?,guarantees=?,notes=?,internal_notes=?,financials=CAST(? AS jsonb),status=?,version=version+1,updated_at=now() WHERE "+column(s)+"=? AND id=? AND version=? AND archived_at IS NULL")
          .params(input.title().strip(),input.proponentName().strip(),blank(input.proponentTaxId()),clean(input.contractingAuthority()),clean(input.procurementReference()),input.objectDescription().strip(),input.issuedOn(),input.validUntil(),clean(input.deliveryTerms()),clean(input.paymentTerms()),clean(input.guarantees()),clean(input.notes()),clean(input.internalNotes()),json.writeValueAsString(financial),next.name(),workspace,id,input.version()).update();
        if(changed==0)throw conflict();replaceItems(id,input.items());replaceDocuments(s,id,user,input.documentIds());event(id,user,"UPDATED",Map.of("version",input.version()+1));return snapshot(s,id,user);
    }

    View duplicate(UUID user,UUID workspace,UUID id){Scope s=access.resolve(user,workspace,true);View v=read(s,id);
        Input f=toInput(v,0);CreateInput ci=new CreateInput(v.summary().source(),null,null,null,v.summary().simulated(),f);
        // Duplicates intentionally detach source uniqueness while retaining source labeling as a manual draft.
        ci=new CreateInput(Source.MANUAL,null,null,null,v.summary().simulated(),f);
        View copy=create(user,workspace,ci);event(copy.summary().id(),user,"DUPLICATED",Map.of("sourceProposal",id.toString()));return copy;
    }

    View transition(UUID user,UUID workspace,UUID id,Transition transition){Scope s=access.resolve(user,workspace,true);View current=read(s,id);
        if(current.summary().archived()||current.summary().version()!=transition.version()||!allowed(current.summary().status(),transition.status()))throw conflict();
        if((transition.status()==Status.SENT||transition.status()==Status.ACCEPTED||transition.status()==Status.REJECTED||transition.status()==Status.CANCELLED)&&transition.reason().isBlank())throw badRequest();
        int n=db.sql("UPDATE commercial_proposals SET status=?,version=version+1,updated_at=now() WHERE "+column(s)+"=? AND id=? AND version=? AND archived_at IS NULL").params(transition.status().name(),workspace,id,transition.version()).update();if(n==0)throw conflict();
        event(id,user,"STATUS_CHANGED",Map.of("from",current.summary().status().name(),"to",transition.status().name(),"reason",transition.reason()));return snapshot(s,id,user);
    }

    View archive(UUID user,UUID workspace,UUID id,long version,boolean restore){Scope s=access.resolve(user,workspace,true);int n=db.sql("UPDATE commercial_proposals SET archived_at="+(restore?"NULL":"now()")+",version=version+1,updated_at=now() WHERE "+column(s)+"=? AND id=? AND version=? AND archived_at IS "+(restore?"NOT ":"")+"NULL").params(workspace,id,version).update();if(n==0)throw conflict();event(id,user,restore?"RESTORED":"ARCHIVED",Map.of());return snapshot(s,id,user);}
    List<Version> versions(UUID user,UUID workspace,UUID id){Scope s=access.resolve(user,workspace,false);read(s,id);return db.sql("SELECT version_number,status,created_by,created_at FROM commercial_proposal_versions WHERE proposal_id=? ORDER BY version_number DESC").param(id).query((rs,n)->new Version(rs.getLong(1),Status.valueOf(rs.getString(2)),rs.getObject(3,UUID.class),rs.getObject(4,OffsetDateTime.class))).list();}
    View version(UUID user,UUID workspace,UUID id,long number){Scope s=access.resolve(user,workspace,false);read(s,id);View full=db.sql("SELECT snapshot::text FROM commercial_proposal_versions WHERE proposal_id=? AND version_number=?").params(id,number).query(String.class).optional().map(text->json.readValue(text,View.class)).orElseThrow(ProposalService::notFound);return present(user,workspace,full);}
    List<Event> events(UUID user,UUID workspace,UUID id){Scope s=access.resolve(user,workspace,false);read(s,id);boolean full=access.canReadFinancialData(user,workspace);return db.sql("SELECT id,event_type,actor_user_id,details::text,created_at FROM commercial_proposal_events WHERE proposal_id=? ORDER BY created_at DESC,id DESC LIMIT 200").param(id).query((rs,n)->new Event(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,UUID.class),full?rs.getString(4):null,rs.getObject(5,OffsetDateTime.class))).list();}

    private View snapshot(Scope s,UUID id,UUID user){View view=read(s,id);db.sql("INSERT INTO commercial_proposal_versions(id,proposal_id,version_number,status,snapshot,created_by) VALUES (?,?,?,?,CAST(? AS jsonb),?)").params(UUID.randomUUID(),id,view.summary().version(),view.summary().status().name(),json.writeValueAsString(view),user).update();return present(user,s.id(),view);}

    private Summary presentSummary(UUID user,UUID workspace,Summary value){
        if(access.financialVisibility(user,workspace)==br.com.licitahub.business.SimulationWorkspaceAccess.FinancialVisibility.PUBLIC_VALUES_ONLY)
            return new Summary(value.id(),value.number(),value.title(),value.source(),value.status(),value.simulated(),value.archived(),value.validUntil(),value.version(),null,value.createdAt(),value.updatedAt());
        return value;
    }

    private View present(UUID user,UUID workspace,View value){
        var visibility=access.financialVisibility(user,workspace);
        if(visibility==br.com.licitahub.business.SimulationWorkspaceAccess.FinancialVisibility.FULL)return value;
        boolean proposalValues=visibility==br.com.licitahub.business.SimulationWorkspaceAccess.FinancialVisibility.COMMERCIAL_VALUES;
        Summary summary=presentSummary(user,workspace,value.summary());
        List<Item> items=value.items().stream().map(i->new Item(i.id(),i.description(),i.unit(),i.quantity(),null,
                proposalValues?i.unitPrice():null,proposalValues?i.discountPercent():null,proposalValues?i.total():null)).toList();
        FinancialSummary financials=proposalValues?new FinancialSummary(value.financials().revenue(),null,null,null,null,null):null;
        return new View(summary,value.workspaceId(),value.proponentName(),value.proponentTaxId(),value.responsibleName(),
                value.contractingAuthority(),value.procurementReference(),value.objectDescription(),value.responsibleUserId(),
                value.issuedOn(),value.validUntil(),value.deliveryTerms(),value.paymentTerms(),value.guarantees(),value.notes(),
                null,null,null,null,null,items,financials,visibleDocuments(value.documents(),false));
    }

    private List<DocumentAlert> visibleDocuments(List<DocumentAlert> documents,boolean proposalValues){
        return documents.stream().filter(d->proposalValues||!"ECONOMIC".equals(d.category()))
                .map(d->new DocumentAlert(d.id(),d.title(),null,d.expiresOn(),d.scanStatus(),d.archived(),d.expired(),d.uninspected())).toList();
    }

    private Input preservePrivateInputs(Input input,View current){
        Map<String,java.util.ArrayDeque<BigDecimal>> costs=new HashMap<>();
        for(Item item:current.items())costs.computeIfAbsent(item.description().strip()+"\u0000"+item.unit().strip(),ignored->new java.util.ArrayDeque<>()).add(item.unitCost());
        List<ItemInput> items=input.items().stream().map(item->{
            var values=costs.get(item.description().strip()+"\u0000"+item.unit().strip());
            BigDecimal cost=values==null||values.isEmpty()?BigDecimal.ZERO:values.removeFirst();
            return new ItemInput(item.description(),item.unit(),item.quantity(),cost,item.unitPrice(),item.discountPercent());
        }).toList();
        return new Input(input.title(),input.proponentName(),input.proponentTaxId(),input.contractingAuthority(),input.procurementReference(),
                input.objectDescription(),input.issuedOn(),input.validUntil(),input.deliveryTerms(),input.paymentTerms(),input.guarantees(),input.notes(),
                current.internalNotes(),current.freight(),current.operationalExpenses(),current.estimatedTaxPercent(),current.targetMarginPercent(),items,input.documentIds(),input.version());
    }
    private View read(Scope s,UUID id){return db.sql(summarySql()+" WHERE p."+column(s)+"=? AND p.id=?").params(s.id(),id).query((rs,n)->map(s,rs)).optional().orElseThrow(ProposalService::notFound);}
    private View map(Scope s,ResultSet rs)throws SQLException{
        UUID id=rs.getObject("id",UUID.class);List<Item> items=db.sql("SELECT id,description,unit,quantity,unit_cost,unit_price,discount_percent FROM commercial_proposal_items WHERE proposal_id=? ORDER BY sort_order").param(id).query((r,n)->{ItemInput i=new ItemInput(r.getString(2),r.getString(3),r.getBigDecimal(4),r.getBigDecimal(5),r.getBigDecimal(6),r.getBigDecimal(7));Item x=ProposalPricing.item(i);return new Item(r.getObject(1,UUID.class),x.description(),x.unit(),x.quantity(),x.unitCost(),x.unitPrice(),x.discountPercent(),x.total());}).list();
        var fin=json.readValue(rs.getString("financials"),Map.class);BigDecimal freight=decimal(fin,"freight"),ops=decimal(fin,"operationalExpenses"),tax=decimal(fin,"estimatedTaxPercent"),target=decimal(fin,"targetMarginPercent");FinancialSummary calculated=ProposalPricing.calculate(items,freight,ops,tax);
        List<DocumentAlert> docs=db.sql("SELECT d.id,d.title,d.category,d.expires_on,d.archived_at,v.scan_status FROM commercial_proposal_documents pd JOIN workspace_documents d ON d.id=pd.document_id LEFT JOIN LATERAL(SELECT scan_status FROM workspace_document_versions WHERE document_id=d.id ORDER BY version_number DESC LIMIT 1) v ON true WHERE pd.proposal_id=? ORDER BY d.title").param(id).query((r,n)->{LocalDate expiry=r.getObject(4,LocalDate.class);String scan=r.getString(6);return new DocumentAlert(r.getObject(1,UUID.class),r.getString(2),r.getString(3),expiry,scan,r.getObject(5,OffsetDateTime.class)!=null,expiry!=null&&expiry.isBefore(LocalDate.now()),scan==null||"NOT_SCANNED".equals(scan));}).list();
        Summary summary=summary(rs);return new View(summary,s.id(),rs.getString("proponent_name"),rs.getString("proponent_tax_id"),rs.getString("responsible_name"),rs.getString("contracting_authority"),rs.getString("procurement_reference"),rs.getString("object_description"),rs.getObject("responsible_user_id",UUID.class),rs.getObject("issued_on",LocalDate.class),rs.getObject("valid_until",LocalDate.class),rs.getString("delivery_terms"),rs.getString("payment_terms"),rs.getString("guarantees"),rs.getString("notes"),rs.getString("internal_notes"),freight,ops,tax,target,items,calculated,docs);
    }
    private Summary summary(ResultSet rs)throws SQLException{return new Summary(rs.getObject("id",UUID.class),rs.getLong("proposal_number"),rs.getString("title"),Source.valueOf(rs.getString("source")),Status.valueOf(rs.getString("status")),rs.getBoolean("simulated"),rs.getObject("archived_at",OffsetDateTime.class)!=null,rs.getObject("valid_until",LocalDate.class),rs.getLong("version"),ProposalPricing.money(Optional.ofNullable(rs.getBigDecimal("revenue_total")).orElse(BigDecimal.ZERO)),rs.getObject("created_at",OffsetDateTime.class),rs.getObject("updated_at",OffsetDateTime.class));}
    private String summarySql(){return "SELECT p.*,u.email AS responsible_name,coalesce((SELECT sum(round(i.quantity*i.unit_price*(1-i.discount_percent/100),2)) FROM commercial_proposal_items i WHERE i.proposal_id=p.id),0) AS revenue_total FROM commercial_proposals p JOIN users u ON u.id=p.responsible_user_id";}
    private void replaceItems(UUID id,List<ItemInput> items){db.sql("DELETE FROM commercial_proposal_items WHERE proposal_id=?").param(id).update();int order=0;for(ItemInput i:items)db.sql("INSERT INTO commercial_proposal_items(id,proposal_id,sort_order,description,unit,quantity,unit_cost,unit_price,discount_percent) VALUES (?,?,?,?,?,?,?,?,?)").params(UUID.randomUUID(),id,order++,i.description().strip(),i.unit().strip(),i.quantity(),i.unitCost(),i.unitPrice(),i.discountPercent()).update();}
    private void replaceDocuments(Scope s,UUID id,UUID user,List<UUID> ids){db.sql("DELETE FROM commercial_proposal_documents WHERE proposal_id=?").param(id).update();if(ids==null)return;String c=column(s);for(UUID doc:ids.stream().distinct().toList()){String category=db.sql("SELECT category FROM workspace_documents WHERE "+c+"=? AND id=? AND archived_at IS NULL").params(s.id(),doc).query(String.class).optional().orElseThrow(ProposalService::notFound);if("ECONOMIC".equals(category)&&!access.canReadFinancialData(user,s.id()))throw new ResponseStatusException(HttpStatus.FORBIDDEN);db.sql("INSERT INTO commercial_proposal_documents(proposal_id,document_id,linked_by) VALUES (?,?,?)").params(id,doc,user).update();}}
    private long nextNumber(Scope s){if(s.personal())return db.sql("INSERT INTO proposal_workspace_counters(personal_workspace_id,last_number) VALUES (?,1) ON CONFLICT(personal_workspace_id) DO UPDATE SET last_number=proposal_workspace_counters.last_number+1 RETURNING last_number").param(s.id()).query(Long.class).single();return db.sql("INSERT INTO proposal_business_counters(business_id,last_number) VALUES (?,1) ON CONFLICT(business_id) DO UPDATE SET last_number=proposal_business_counters.last_number+1 RETURNING last_number").param(s.id()).query(Long.class).single();}
    private void event(UUID id,UUID actor,String type,Map<String,?> detail){db.sql("INSERT INTO commercial_proposal_events(id,proposal_id,actor_user_id,event_type,details) VALUES (?,?,?, ?,CAST(? AS jsonb))").params(UUID.randomUUID(),id,actor,type,json.writeValueAsString(detail)).update();}
    private void validateSource(Scope s,CreateInput i){int refs=(i.opportunityId()==null?0:1)+(i.procurementId()==null?0:1)+(i.simulationId()==null?0:1);boolean valid=switch(i.source()){case MANUAL->refs==0;case OPPORTUNITY->refs==1&&i.opportunityId()!=null;case PROCUREMENT->refs==1&&i.procurementId()!=null;case SIMULATION->refs==1&&i.simulationId()!=null;};if(!valid)throw badRequest();if(i.opportunityId()!=null&&!exists("commercial_opportunities",column(s),s.id(),i.opportunityId()))throw notFound();if(i.simulationId()!=null&&!exists("bid_simulations",column(s),s.id(),i.simulationId()))throw notFound();if(i.procurementId()!=null&&!db.sql("SELECT EXISTS(SELECT 1 FROM pncp_public_procurements WHERE id=?)").param(i.procurementId()).query(Boolean.class).single())throw notFound();}
    private Input canonicalProponent(Scope s,Input i){if(!s.realCompany())return i;return db.sql("SELECT legal_name,cnpj FROM businesses WHERE id=? AND workspace_kind='BUSINESS' AND internal_status='ACTIVE'").param(s.id()).query((rs,n)->new String[]{rs.getString(1),rs.getString(2)}).optional().map(company->new Input(i.title(),company[0],company[1],i.contractingAuthority(),i.procurementReference(),i.objectDescription(),i.issuedOn(),i.validUntil(),i.deliveryTerms(),i.paymentTerms(),i.guarantees(),i.notes(),i.internalNotes(),i.freight(),i.operationalExpenses(),i.estimatedTaxPercent(),i.targetMarginPercent(),i.items(),i.documentIds(),i.version())).orElseThrow(ProposalService::notFound);}
    private boolean exists(String table,String column,UUID workspace,UUID id){return db.sql("SELECT EXISTS(SELECT 1 FROM "+table+" WHERE "+column+"=? AND id=?)").params(workspace,id).query(Boolean.class).single();}
    private Input toInput(View v,long version){String title=v.summary().title();if(title.length()>172)title=title.substring(0,172);return new Input(title+" — cópia",v.proponentName(),v.proponentTaxId(),v.contractingAuthority(),v.procurementReference(),v.objectDescription(),v.issuedOn(),v.validUntil(),v.deliveryTerms(),v.paymentTerms(),v.guarantees(),v.notes(),v.internalNotes(),v.freight(),v.operationalExpenses(),v.estimatedTaxPercent(),v.targetMarginPercent(),v.items().stream().map(i->new ItemInput(i.description(),i.unit(),i.quantity(),i.unitCost(),i.unitPrice(),i.discountPercent())).toList(),v.documents().stream().map(DocumentAlert::id).toList(),version);}
    private boolean allowed(Status from,Status to){return switch(from){case DRAFT->Set.of(Status.IN_PREPARATION,Status.IN_REVIEW,Status.CANCELLED).contains(to);case IN_PREPARATION->Set.of(Status.IN_REVIEW,Status.DRAFT,Status.CANCELLED).contains(to);case IN_REVIEW->Set.of(Status.IN_PREPARATION,Status.APPROVED,Status.CANCELLED).contains(to);case APPROVED->Set.of(Status.IN_PREPARATION,Status.SENT,Status.CANCELLED).contains(to);case SENT->Set.of(Status.ACCEPTED,Status.REJECTED,Status.CANCELLED).contains(to);case ACCEPTED,REJECTED,CANCELLED->false;};}
    private void validateDates(Input i){if(i.validUntil()!=null&&i.validUntil().isBefore(i.issuedOn()))throw badRequest();}
    private BigDecimal decimal(Map<String,Object> map,String key){Object value=map.get(key);return value instanceof BigDecimal b?b:new BigDecimal(value.toString());}
    private void paging(String search,int page,int size){if(search!=null&&search.length()>120||page<0||size<1||size>100)throw badRequest();}
    private String safe(String s){return s==null?"":s.strip();}private String clean(String s){return s==null?"":s.strip();}private String blank(String s){return s==null||s.isBlank()?null:s.strip();}
    private static ResponseStatusException notFound(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}private static ResponseStatusException badRequest(){return new ResponseStatusException(HttpStatus.BAD_REQUEST);}private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT);}
}
