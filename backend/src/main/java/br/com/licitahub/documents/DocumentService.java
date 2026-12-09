package br.com.licitahub.documents;

import br.com.licitahub.business.SimulationWorkspaceAccess;
import br.com.licitahub.business.SimulationWorkspaceAccess.Scope;
import static br.com.licitahub.documents.DocumentModels.*;
import java.io.IOException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Service
@Transactional
class DocumentService {
    private static final String DISCLAIMER="Referência inicial por categoria. Os requisitos devem ser definidos conforme o edital e a legislação aplicável; este checklist não é universal nem garante habilitação.";
    private final JdbcClient db;
    private final SimulationWorkspaceAccess access;
    private final DocumentFileStorage storage;
    private final DocumentMalwareScanner malwareScanner;
    private final DocumentInspectionPolicy inspectionPolicy;
    private final JsonMapper json;
    private final int maxBytes;
    private final ZoneId calendarZone;

    DocumentService(JdbcClient db,SimulationWorkspaceAccess access,DocumentFileStorage storage,DocumentMalwareScanner malwareScanner,
            DocumentInspectionPolicy inspectionPolicy,JsonMapper json,
            @org.springframework.beans.factory.annotation.Value("${licitahub.documents.max-bytes:10485760}") int maxBytes,
            @org.springframework.beans.factory.annotation.Value("${licitahub.documents.calendar-zone:America/Campo_Grande}") String calendarZone){
        this.db=db;this.access=access;this.storage=storage;this.malwareScanner=malwareScanner;this.inspectionPolicy=inspectionPolicy;this.json=json;this.maxBytes=Math.min(maxBytes,10_485_760);this.calendarZone=ZoneId.of(calendarZone);
    }
    private static String column(Scope s){return s.personal()?"personal_workspace_id":"business_id";}
    private static String where(Scope s){return "d."+column(s)+"=:workspace";}

    @Transactional(readOnly=true)
    Page list(UUID user,UUID workspace,String search,Category category,String validity,boolean archived,int page,int size){
        Scope scope=access.resolve(user,workspace,false);paging(page,size);boolean financial=access.canReadFinancialData(user,workspace);
        if(category==Category.ECONOMIC&&!financial)throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String base=where(scope)+" AND d.archived_at IS "+(archived?"NOT ":"")+"NULL"+(financial?"":" AND d.category<>'ECONOMIC'");
        Map<String,Object> p=new HashMap<>();p.put("workspace",workspace);p.put("search","%"+safeSearch(search)+"%");if(category!=null)p.put("category",category.name());
        String filter=" AND (lower(d.title) LIKE lower(:search) OR lower(d.description) LIKE lower(:search) OR lower(coalesce(d.issuer,'')) LIKE lower(:search))"+(category==null?"":" AND d.category=:category");
        LocalDate today=LocalDate.now(calendarZone);
        String valid= switch(validity==null?"":validity){case "CURRENT"->" AND d.expires_on>=:current";case "EXPIRING_SOON"->" AND d.expires_on BETWEEN :current AND :soon";case "EXPIRED"->" AND d.expires_on<:current";case "NO_EXPIRY"->" AND d.expires_on IS NULL";default->"";};
        p.put("current",today);p.put("soon",today.plusDays(30));
        long total=db.sql("SELECT count(*) FROM workspace_documents d WHERE "+base+filter+valid).params(p).query(Long.class).single();
        String order="EXPIRY_ASC".equals(validity)?"d.expires_on NULLS LAST,d.title":"TITLE_ASC".equals(validity)?"d.title":"d.updated_at DESC,d.id";
        List<Summary> items=db.sql(summarySql()+" WHERE "+base+filter+valid+" ORDER BY "+order+" LIMIT :limit OFFSET :offset")
                .params(p).param("limit",size).param("offset",(long)page*size).query(this::summary).list();
        long expiring=db.sql("SELECT count(*) FROM workspace_documents d WHERE "+base+" AND d.expires_on BETWEEN :current AND :soon")
                .params(Map.of("workspace",workspace,"current",today,"soon",today.plusDays(30))).query(Long.class).single();
        long expired=db.sql("SELECT count(*) FROM workspace_documents d WHERE "+base+" AND d.expires_on<:current")
                .params(Map.of("workspace",workspace,"current",today)).query(Long.class).single();
        return new Page(items,total,page,size,expiring,expired);
    }

    Summary create(UUID user,UUID workspace,MetadataInput input,MultipartFile file){
        requireFinancialCategory(user,workspace,input.category());
        Scope s=access.resolve(user,workspace,true);validateMetadata(input);validateResponsible(s,input.responsibleUserId());
        InspectedFile inspected=storeAndInspect(file);DocumentFileStorage.Stored stored=inspected.file();UUID id=UUID.randomUUID();
        try{
            insertDocument(id,s,user,input);insertVersion(id,user,stored,1,inspected.status());history(id,user,"CREATED",Map.of("version",1,"scanStatus",inspected.status().name()));
            return getSummary(s,id);
        }catch(RuntimeException failure){deleteQuietly(stored.key());throw failure;}
    }

    Summary metadata(UUID user,UUID workspace,UUID id,MetadataInput input){
        requireFinancialCategory(user,workspace,input.category());
        Scope s=access.resolve(user,workspace,true);validateMetadata(input);validateResponsible(s,input.responsibleUserId());
        visibleSummary(user,workspace,s,id);
        int updated=db.sql("UPDATE workspace_documents SET title=?,category=?,description=?,issuer=?,reference_number=?,issued_on=?,expires_on=?,responsible_user_id=?,labels=CAST(? AS jsonb),notes=?,version=version+1,updated_at=now() WHERE "+column(s)+"=? AND id=? AND archived_at IS NULL AND version=?")
                .params(input.title().strip(),input.category().name(),clean(input.description()),clean(input.issuer()),blankToNull(input.referenceNumber()),input.issuedOn(),input.expiresOn(),input.responsibleUserId(),writeLabels(input.labels()),clean(input.notes()),workspace,id,input.version()).update();
        if(updated==0)throw conflict();history(id,user,"METADATA_UPDATED",Map.of("version",input.version()+1));return getSummary(s,id);
    }

    Version addVersion(UUID user,UUID workspace,UUID id,long expectedVersion,MultipartFile file){
        Scope s=access.resolve(user,workspace,true);Summary current=visibleSummary(user,workspace,s,id);if(current.archived()||current.version()!=expectedVersion)throw conflict();
        InspectedFile inspected=storeAndInspect(file);DocumentFileStorage.Stored stored=inspected.file();
        try{
            int version=db.sql("SELECT coalesce(max(version_number),0)+1 FROM workspace_document_versions WHERE document_id=?").param(id).query(Integer.class).single();
            insertVersion(id,user,stored,version,inspected.status());int changed=db.sql("UPDATE workspace_documents SET version=version+1,updated_at=now() WHERE "+column(s)+"=? AND id=? AND version=? AND archived_at IS NULL")
                    .params(workspace,id,expectedVersion).update();if(changed==0)throw conflict();history(id,user,"VERSION_UPLOADED",Map.of("version",version));return readVersion(id,version);
        }catch(RuntimeException failure){deleteQuietly(stored.key());throw failure;}
    }

    @Transactional(readOnly=true)
    Summary get(UUID user,UUID workspace,UUID id){Scope s=access.resolve(user,workspace,false);return visibleSummary(user,workspace,s,id);}
    @Transactional(readOnly=true)
    List<Version> versions(UUID user,UUID workspace,UUID id){Scope s=access.resolve(user,workspace,false);visibleSummary(user,workspace,s,id);return db.sql("SELECT id,version_number,original_name,media_type,byte_size,sha256,scan_status,uploaded_by,created_at FROM workspace_document_versions WHERE document_id=? ORDER BY version_number DESC").param(id).query(this::version).list();}
    @Transactional(readOnly=true)
    Download download(UUID user,UUID workspace,UUID id,Integer versionNumber){
        visibleSummary(user,workspace,access.resolve(user,workspace,false),id);
        VersionRow row=db.sql("SELECT storage_key,original_name,media_type,byte_size,scan_status,sha256 FROM workspace_document_versions WHERE document_id=? AND version_number=coalesce(?,(SELECT max(version_number) FROM workspace_document_versions WHERE document_id=?))")
                .params(id,versionNumber,id).query((rs,n)->new VersionRow(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getLong(4),rs.getString(5),rs.getString(6))).optional().orElseThrow(DocumentService::notFound);
        inspectionPolicy.assertDownloadable(row.scanStatus());
        try{
            byte[] content=storage.read(row.key());
            if(content.length!=row.size()||!checksumMatches(row.sha256(),content))throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR);
            return new Download(content,row.fileName(),row.mediaType(),row.size(),row.scanStatus());
        }catch(IOException ex){throw new ResponseStatusException(HttpStatus.NOT_FOUND);}
    }
    record Download(byte[] bytes,String fileName,String mediaType,long size,String scanStatus){}
    private record VersionRow(UUID key,String fileName,String mediaType,long size,String scanStatus,String sha256){}
    private static boolean checksumMatches(String expected,byte[] content){
        try{return java.security.MessageDigest.isEqual(java.util.HexFormat.of().parseHex(expected),java.security.MessageDigest.getInstance("SHA-256").digest(content));}
        catch(java.security.GeneralSecurityException|IllegalArgumentException invalid){return false;}
    }

    Summary archive(UUID user,UUID workspace,UUID id,long version,boolean restore){Scope s=access.resolve(user,workspace,true);visibleSummary(user,workspace,s,id);int changed=db.sql("UPDATE workspace_documents SET archived_at="+(restore?"NULL":"now()")+",archived_by="+(restore?"NULL":"?")+",version=version+1,updated_at=now() WHERE "+column(s)+"=? AND id=? AND version=? AND archived_at IS "+(restore?"NOT ":"")+"NULL")
            .params(restore?new Object[]{workspace,id,version}:new Object[]{user,workspace,id,version}).update();if(changed==0)throw conflict();history(id,user,restore?"RESTORED":"ARCHIVED",Map.of());return getSummary(s,id);}
    @Transactional(readOnly=true)
    List<History> history(UUID user,UUID workspace,UUID id){Scope s=access.resolve(user,workspace,false);visibleSummary(user,workspace,s,id);return db.sql("SELECT id,event_type,actor_user_id,details::text,created_at FROM workspace_document_history WHERE document_id=? ORDER BY created_at DESC,id DESC LIMIT 200").param(id).query((rs,n)->new History(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,UUID.class),rs.getString(4),rs.getObject(5,OffsetDateTime.class))).list();}

    @Transactional(readOnly=true)
    AlertSettings settings(UUID user,UUID workspace){Scope s=access.resolve(user,workspace,false);return db.sql("SELECT alert_days,notify_email FROM workspace_document_alert_settings WHERE "+column(s)+"=?").param(workspace)
            .query((rs,n)->{Object[] values=(Object[])rs.getArray(1).getArray();return new AlertSettings(Arrays.stream(values).map(v->((Number)v).intValue()).toList(),rs.getBoolean(2));}).optional().orElse(new AlertSettings(List.of(30,15,7,1),false));}
    AlertSettings updateSettings(UUID user,UUID workspace,AlertSettings input){Scope s=access.resolve(user,workspace,true);if(input.days()==null||input.days().stream().anyMatch(v->!Set.of(30,15,7,1).contains(v))||input.days().stream().distinct().count()!=input.days().size())throw badRequest();
        String days="{"+input.days().stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","))+"}";String c=column(s);
        db.sql("INSERT INTO workspace_document_alert_settings(id,"+c+",alert_days,notify_email) VALUES (?,?,?::smallint[],?) ON CONFLICT ("+c+") WHERE "+c+" IS NOT NULL DO UPDATE SET alert_days=excluded.alert_days,notify_email=excluded.notify_email")
                .params(UUID.randomUUID(),workspace,days,input.emailEnabled()).update();return new AlertSettings(input.days(),input.emailEnabled());}

    @Transactional(readOnly=true)
    Inbox notifications(UUID user,UUID workspace,int page,int size){Scope s=access.resolve(user,workspace,false);paging(page,size);String c=column(s);
        String filter="n."+c+"=? AND n.recipient_user_id=?"+(access.canReadFinancialData(user,workspace)?"":" AND d.category<>'ECONOMIC'");
        String join=" FROM document_expiry_notifications n JOIN workspace_documents d ON d.id=n.document_id WHERE ";
        long total=db.sql("SELECT count(*)"+join+filter).params(workspace,user).query(Long.class).single();
        long unread=db.sql("SELECT count(*)"+join+filter+" AND n.read_at IS NULL").params(workspace,user).query(Long.class).single();
        List<Notification> items=db.sql("SELECT n.id,n.document_id,n.title,n.body,n.created_at,n.read_at"+join+filter+" ORDER BY n.created_at DESC,n.id LIMIT ? OFFSET ?")
                .params(workspace,user,size,(long)page*size).query((rs,n)->new Notification(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4),rs.getObject(5,OffsetDateTime.class),rs.getObject(6,OffsetDateTime.class))).list();
        return new Inbox(items,unread,total,page,size);}
    void markNotification(UUID user,UUID workspace,UUID id,boolean all){Scope s=access.resolve(user,workspace,false);String c=column(s);String sensitive=access.canReadFinancialData(user,workspace)?"":" AND EXISTS(SELECT 1 FROM workspace_documents d WHERE d.id=document_id AND d.category<>'ECONOMIC')";
        db.sql("UPDATE document_expiry_notifications SET read_at=coalesce(read_at,now()) WHERE "+c+"=? AND recipient_user_id=? AND (? OR id=?)"+sensitive).params(workspace,user,all,id).update();}

    @Transactional(readOnly=true)
    List<Template> templates(UUID user,UUID workspace){access.resolve(user,workspace,false);return List.of(new Template("INITIAL_CATEGORIES","Categorias de habilitação — referência inicial",DISCLAIMER,List.of(
            new TemplateRequirement("Requisitos definidos no edital · habilitação jurídica",Category.LEGAL),new TemplateRequirement("Requisitos definidos no edital · regularidade fiscal, social e trabalhista",Category.FISCAL),new TemplateRequirement("Requisitos definidos no edital · qualificação técnica",Category.TECHNICAL),new TemplateRequirement("Requisitos definidos no edital · qualificação econômico-financeira",Category.ECONOMIC),new TemplateRequirement("Declarações exigidas no edital",Category.DECLARATIONS),new TemplateRequirement("Documentos complementares definidos no edital",Category.COMPLEMENTARY))));}

    Checklist createChecklist(UUID user,UUID workspace,UUID opportunity,ChecklistCreate input){Scope s=access.resolve(user,workspace,true);verifyOpportunity(s,opportunity);String key=input.templateKey();if(!Set.of("INITIAL_CATEGORIES","CUSTOM").contains(key))throw badRequest();UUID id=UUID.randomUUID();
        db.sql("INSERT INTO opportunity_document_checklists(id,"+column(s)+",opportunity_id,title,template_key,created_by) VALUES (?,?,?,?,?,?)").params(id,workspace,opportunity,input.title().strip(),key,user).update();
        if("INITIAL_CATEGORIES".equals(key)){for(var r:templates(user,workspace).getFirst().requirements())db.sql("INSERT INTO opportunity_document_requirements(id,checklist_id,title,category) VALUES (?,?,?,?)").params(UUID.randomUUID(),id,r.title(),r.category().name()).update();}
        return checklist(s,id);}
    @Transactional(readOnly=true)
    List<Checklist> checklists(UUID user,UUID workspace,UUID opportunity){Scope s=access.resolve(user,workspace,false);verifyOpportunity(s,opportunity);return db.sql("SELECT id FROM opportunity_document_checklists WHERE "+column(s)+"=? AND opportunity_id=? ORDER BY created_at DESC").params(workspace,opportunity).query(UUID.class).list().stream().map(id->checklist(s,id)).toList();}
    Requirement updateRequirement(UUID user,UUID workspace,UUID checklistId,UUID requirementId,RequirementInput input){Scope s=access.resolve(user,workspace,true);verifyChecklist(s,checklistId);if(input.documentId()!=null)verifyDocument(s,user,workspace,input.documentId());validateResponsible(s,input.responsibleUserId());
        if(input.status()!=RequirementStatus.PENDING&&input.documentId()==null)throw badRequest();
        int changed=db.sql("UPDATE opportunity_document_requirements SET title=?,category=?,status=?,document_id=?,responsible_user_id=?,due_at=?,notes=?,version=version+1,updated_at=now() WHERE checklist_id=? AND id=? AND version=?")
                .params(input.title().strip(),input.category().name(),input.status().name(),input.documentId(),input.responsibleUserId(),input.dueAt(),clean(input.notes()),checklistId,requirementId,input.version()).update();if(changed==0)throw conflict();
        if(input.documentId()!=null)history(input.documentId(),user,"CHECKLIST_UPDATED",Map.of("requirementId",requirementId.toString(),"status",input.status().name()));return requirement(requirementId);}
    private Checklist checklist(Scope s,UUID id){var base=db.sql("SELECT id,opportunity_id,title,template_key,version,created_at FROM opportunity_document_checklists WHERE "+column(s)+"=? AND id=?").params(s.id(),id)
            .query((rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4),rs.getLong(5),rs.getObject(6,OffsetDateTime.class)}).optional().orElseThrow(DocumentService::notFound);
        return new Checklist((UUID)base[0],(UUID)base[1],(String)base[2],(String)base[3],DISCLAIMER,db.sql("SELECT id FROM opportunity_document_requirements WHERE checklist_id=? ORDER BY sort_order,id").param(id).query(UUID.class).list().stream().map(this::requirement).toList(),(long)base[4],(OffsetDateTime)base[5]);}
    private Requirement requirement(UUID id){return db.sql("SELECT r.id,r.title,r.category,r.status,r.document_id,d.title,d.expires_on,r.responsible_user_id,r.due_at,r.notes,r.sort_order,r.version FROM opportunity_document_requirements r LEFT JOIN workspace_documents d ON d.id=r.document_id WHERE r.id=?").param(id).query((rs,n)->{
        RequirementStatus status=RequirementStatus.valueOf(rs.getString(4));LocalDate expiry=rs.getObject(7,LocalDate.class);if(rs.getObject(5)!=null&&expiry!=null&&expiry.isBefore(LocalDate.now(calendarZone)))status=RequirementStatus.EXPIRED;
        return new Requirement(rs.getObject(1,UUID.class),rs.getString(2),Category.valueOf(rs.getString(3)),status,rs.getObject(5,UUID.class),rs.getString(6),expiry,rs.getObject(8,UUID.class),rs.getObject(9,OffsetDateTime.class),rs.getString(10),rs.getInt(11),rs.getLong(12));}).single();}
    private void verifyOpportunity(Scope s,UUID id){String c=column(s);if(!db.sql("SELECT EXISTS(SELECT 1 FROM commercial_opportunities WHERE "+c+"=? AND id=? AND archived_at IS NULL)").params(s.id(),id).query(Boolean.class).single())throw notFound();}
    private void verifyChecklist(Scope s,UUID id){if(!db.sql("SELECT EXISTS(SELECT 1 FROM opportunity_document_checklists WHERE "+column(s)+"=? AND id=?)").params(s.id(),id).query(Boolean.class).single())throw notFound();}
    private void verifyDocument(Scope s,UUID user,UUID workspace,UUID id){visibleSummary(user,workspace,s,id);}

    private record InspectedFile(DocumentFileStorage.Stored file,ScanStatus status){}
    private InspectedFile storeAndInspect(MultipartFile file){if(file==null||file.isEmpty()||file.getSize()>maxBytes)throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);try{DocumentFileStorage.Stored stored=storage.store(file.getInputStream(),file.getOriginalFilename(),file.getContentType());return new InspectedFile(stored,malwareScanner.inspect(stored.key()));}catch(IOException ex){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Não foi possível armazenar o arquivo.");}}
    private void insertDocument(UUID id,Scope s,UUID user,MetadataInput i){String c=column(s);db.sql("INSERT INTO workspace_documents(id,"+c+",created_by,responsible_user_id,title,category,description,issuer,reference_number,issued_on,expires_on,labels,notes) VALUES (?,?,?,?,?,?,?,?,?,?,?,CAST(? AS jsonb),?)")
            .params(id,s.id(),user,i.responsibleUserId(),i.title().strip(),i.category().name(),clean(i.description()),clean(i.issuer()),blankToNull(i.referenceNumber()),i.issuedOn(),i.expiresOn(),writeLabels(i.labels()),clean(i.notes())).update();}
    private void insertVersion(UUID doc,UUID user,DocumentFileStorage.Stored f,int n,ScanStatus status){db.sql("INSERT INTO workspace_document_versions(id,document_id,version_number,storage_key,original_name,media_type,byte_size,sha256,scan_status,uploaded_by) VALUES (?,?,?,?,?,?,?,?,?,?)")
            .params(UUID.randomUUID(),doc,n,f.key(),f.fileName(),f.mediaType(),f.size(),f.sha256(),status.name(),user).update();}
    private void deleteQuietly(UUID key){try{storage.delete(key);}catch(IOException ignored){/* An orphan collector removes unreferenced local files. */}}
    private void history(UUID id,UUID user,String type,Map<String,?> details){db.sql("INSERT INTO workspace_document_history(id,document_id,actor_user_id,event_type,details) VALUES (?,?,?,?,CAST(? AS jsonb))").params(UUID.randomUUID(),id,user,type,json.writeValueAsString(details)).update();}
    private Summary visibleSummary(UUID user,UUID workspace,Scope scope,UUID id){Summary summary=getSummary(scope,id);requireFinancialCategory(user,workspace,summary.category());return summary;}
    private void requireFinancialCategory(UUID user,UUID workspace,Category category){if(category==Category.ECONOMIC&&!access.canReadFinancialData(user,workspace))throw new ResponseStatusException(HttpStatus.FORBIDDEN);}
    private Summary getSummary(Scope s,UUID id){return db.sql(summarySql()+" WHERE d."+column(s)+"=? AND d.id=?").params(s.id(),id).query(this::summary).optional().orElseThrow(DocumentService::notFound);}
    private Version readVersion(UUID doc,int n){return db.sql("SELECT id,version_number,original_name,media_type,byte_size,sha256,scan_status,uploaded_by,created_at FROM workspace_document_versions WHERE document_id=? AND version_number=?").params(doc,n).query(this::version).single();}
    private Version version(java.sql.ResultSet rs,int n)throws java.sql.SQLException{return new Version(rs.getObject(1,UUID.class),rs.getInt(2),rs.getString(3),rs.getString(4),rs.getLong(5),rs.getString(6),ScanStatus.valueOf(rs.getString(7)),rs.getObject(8,UUID.class),rs.getObject(9,OffsetDateTime.class));}
    private Summary summary(java.sql.ResultSet rs,int n)throws java.sql.SQLException{
        LocalDate expiry=rs.getObject("expires_on",LocalDate.class);LocalDate today=LocalDate.now(calendarZone);Validity v=expiry==null?Validity.NO_EXPIRY:expiry.isBefore(today)?Validity.EXPIRED:!expiry.isAfter(today.plusDays(30))?Validity.EXPIRING_SOON:Validity.CURRENT;
        Version latest=rs.getObject("version_id")==null?null:new Version(rs.getObject("version_id",UUID.class),rs.getInt("version_number"),rs.getString("original_name"),rs.getString("media_type"),rs.getLong("byte_size"),rs.getString("sha256"),ScanStatus.valueOf(rs.getString("scan_status")),rs.getObject("uploaded_by",UUID.class),rs.getObject("version_created_at",OffsetDateTime.class));
        return new Summary(rs.getObject("id",UUID.class),rs.getString("title"),Category.valueOf(rs.getString("category")),rs.getString("description"),rs.getString("issuer"),rs.getString("reference_number"),rs.getObject("issued_on",LocalDate.class),expiry,v,rs.getObject("responsible_user_id",UUID.class),rs.getString("responsible_email"),readLabels(rs.getString("labels")),rs.getString("notes"),rs.getObject("archived_at",OffsetDateTime.class)!=null,rs.getLong("version"),latest,rs.getObject("created_at",OffsetDateTime.class),rs.getObject("updated_at",OffsetDateTime.class));}
    private String summarySql(){return "SELECT d.*,u.email AS responsible_email,v.id AS version_id,v.version_number,v.original_name,v.media_type,v.byte_size,v.sha256,v.scan_status,v.uploaded_by,v.created_at AS version_created_at FROM workspace_documents d LEFT JOIN users u ON u.id=d.responsible_user_id LEFT JOIN LATERAL (SELECT * FROM workspace_document_versions WHERE document_id=d.id ORDER BY version_number DESC LIMIT 1) v ON true";}
    private String writeLabels(List<String> labels){return json.writeValueAsString(labels==null?List.of():labels.stream().map(String::strip).filter(x->!x.isEmpty()).distinct().limit(20).toList());}
    private List<String> readLabels(String text){try{return List.of(json.readValue(text,String[].class));}catch(Exception e){return List.of();}}
    private void validateMetadata(MetadataInput i){if(i.expiresOn()!=null&&i.issuedOn()!=null&&i.expiresOn().isBefore(i.issuedOn()))throw badRequest();}
    private void validateResponsible(Scope s,UUID user){if(user==null)return;String sql=s.personal()?"SELECT EXISTS(SELECT 1 FROM personal_workspaces WHERE id=? AND user_id=?)":"SELECT EXISTS(SELECT 1 FROM business_memberships WHERE business_id=? AND user_id=? AND state='ACTIVE')";if(!db.sql(sql).params(s.id(),user).query(Boolean.class).single())throw notFound();}
    private void paging(int page,int size){if(page<0||size<1||size>100)throw badRequest();}
    private String safeSearch(String q){String s=q==null?"":q.strip();if(s.length()>100)throw badRequest();return s;}
    private static String clean(String s){return s==null?"":s.strip();}
    private static String blankToNull(String s){return s==null||s.isBlank()?null:s.strip();}
    private static ResponseStatusException badRequest(){return new ResponseStatusException(HttpStatus.BAD_REQUEST);}
    private static ResponseStatusException notFound(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT);}
}
