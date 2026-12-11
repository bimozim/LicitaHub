import { DatePipe } from '@angular/common';
import { HttpClient, HttpEventType } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { filter, firstValueFrom, tap } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { BusinessWorkspace } from '../business/business-workspace';

type Category='LEGAL'|'FISCAL'|'TECHNICAL'|'ECONOMIC'|'DECLARATIONS'|'COMPLEMENTARY';
type Validity='CURRENT'|'EXPIRING_SOON'|'EXPIRED'|'NO_EXPIRY';
type RequirementStatus='PENDING'|'ATTACHED'|'EXPIRED'|'IN_REVIEW'|'REVIEWED';
interface Version {id:string;versionNumber:number;fileName:string;mediaType:string;byteSize:number;sha256:string;scanStatus:'NOT_SCANNED'|'CLEAN'|'REJECTED';createdAt:string;}
interface DocumentRow {id:string;title:string;category:Category;description:string;issuer:string;referenceNumber:string|null;issuedOn:string|null;expiresOn:string|null;validity:Validity;responsibleUserId:string|null;responsibleEmail:string|null;labels:string[];notes:string;archived:boolean;version:number;latestVersion:Version|null;createdAt:string;updatedAt:string;}
interface Page {items:DocumentRow[];total:number;page:number;size:number;expiringCount:number;expiredCount:number;}
interface Requirement {id:string;title:string;category:Category;status:RequirementStatus;documentId:string|null;documentTitle:string|null;documentExpiresOn:string|null;responsibleUserId:string|null;dueAt:string|null;notes:string;sortOrder:number;version:number;}
interface Checklist {id:string;opportunityId:string;title:string;templateKey:string;disclaimer:string;requirements:Requirement[];version:number;createdAt:string;}
interface DocForm {title:string;category:Category;description:string;issuer:string;referenceNumber:string;issuedOn:string;expiresOn:string;responsibleUserId:string;labels:string;notes:string;}

const CATEGORIES:Category[]=['LEGAL','FISCAL','TECHNICAL','ECONOMIC','DECLARATIONS','COMPLEMENTARY'];
const CATEGORY_LABEL:Record<Category,string>={LEGAL:'Habilitação jurídica',FISCAL:'Regularidade fiscal, social e trabalhista',TECHNICAL:'Qualificação técnica',ECONOMIC:'Qualificação econômico-financeira',DECLARATIONS:'Declarações',COMPLEMENTARY:'Documentos complementares'};
const STATUS_LABEL:Record<Validity,string>={CURRENT:'Vigente',EXPIRING_SOON:'Próximo do vencimento',EXPIRED:'Vencido',NO_EXPIRY:'Sem vencimento informado'};
const REQUIREMENT_LABEL:Record<RequirementStatus,string>={PENDING:'Pendente',ATTACHED:'Anexado',EXPIRED:'Vencido',IN_REVIEW:'Em revisão',REVIEWED:'Revisado internamente'};

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,selector:'app-documents-page',imports:[FormsModule,DatePipe,MatButtonModule,MatCheckboxModule,MatFormFieldModule,MatInputModule,MatProgressBarModule,MatSelectModule,MatProgressSpinnerModule],templateUrl:'./documents-page.html',styleUrl:'./documents-page.scss'})
export class DocumentsPage {
  private readonly http=inject(HttpClient);private readonly route=inject(ActivatedRoute);protected readonly router=inject(Router);protected readonly workspace=inject(BusinessWorkspace);
  protected readonly categories=CATEGORIES;protected readonly categoryLabel=CATEGORY_LABEL;protected readonly validityLabel=STATUS_LABEL;protected readonly requirementLabel=REQUIREMENT_LABEL;
  protected readonly validities:Validity[]=['CURRENT','EXPIRING_SOON','EXPIRED','NO_EXPIRY'];protected readonly requirementStatuses:RequirementStatus[]=['PENDING','ATTACHED','EXPIRED','IN_REVIEW','REVIEWED'];
  protected readonly result=signal<Page|null>(null);protected readonly selected=signal<DocumentRow|null>(null);protected readonly versions=signal<Version[]>([]);protected readonly history=signal<Array<{eventType:string;details:string;createdAt:string}>>([]);
  protected readonly checklists=signal<Checklist[]>([]);protected readonly documents=signal<DocumentRow[]>([]);protected readonly alertDays=signal<number[]>([30,15,7,1]);protected readonly emailEnabled=signal(false);
  protected readonly loading=signal(false);protected readonly uploading=signal(false);protected readonly uploadProgress=signal(0);protected readonly error=signal('');protected readonly notice=signal('');protected readonly showForm=signal(false);
  protected search='';protected category='';protected validity='';protected archived=false;protected page=0;protected file:File|null=null;protected newVersionFile:File|null=null;protected opportunityId='';
  protected form:DocForm=this.emptyForm();protected editVersion:number|null=null;protected requirementStatus:Record<string,RequirementStatus>={};protected requirementDocument:Record<string,string>={};
  private base='';
  constructor(){void this.initialize();this.route.queryParamMap.pipe(takeUntilDestroyed(inject(DestroyRef))).subscribe(params=>{this.opportunityId=params.get('opportunityId')??'';if(this.opportunityId&&this.base)void this.loadChecklists();});}
  private async initialize():Promise<void>{try{await this.workspace.load();const active=this.workspace.activeWorkspace();if(!active){this.error.set('Selecione um espaço de trabalho para consultar documentos.');return;}this.base=`/api/v1/workspaces/${active.id}/documents`;await Promise.all([this.load(),this.loadSettings()]);if(this.opportunityId)await this.loadChecklists();}catch{this.error.set('Não foi possível carregar a central de documentos.');}}
  protected async load():Promise<void>{if(!this.base)return;this.loading.set(true);this.error.set('');try{const params:Record<string,string|number|boolean>={search:this.search.trim(),page:this.page,size:20,archived:this.archived};if(this.category)params['category']=this.category;if(this.validity)params['validity']=this.validity;this.result.set(await firstValueFrom(this.http.get<Page>(this.base,{params})));}catch{this.error.set('Não foi possível consultar documentos. Tente novamente.');}finally{this.loading.set(false);}}
  protected async loadSettings():Promise<void>{try{const s=await firstValueFrom(this.http.get<{days:number[];emailEnabled:boolean}>(this.base+'/alert-settings'));this.alertDays.set(s.days);this.emailEnabled.set(s.emailEnabled);}catch{/* Preferences remain usable with safe defaults. */}}
  protected async saveSettings():Promise<void>{try{await firstValueFrom(this.http.put(this.base+'/alert-settings',{days:this.alertDays(),emailEnabled:this.emailEnabled()}));this.notice.set('Alertas de vencimento atualizados.');}catch{this.error.set('Não foi possível salvar as preferências de alerta.');}}
  protected async loadDetails(row:DocumentRow):Promise<void>{try{const [detail,versions,history]=await Promise.all([firstValueFrom(this.http.get<DocumentRow>(this.base+'/'+row.id)),firstValueFrom(this.http.get<Version[]>(this.base+'/'+row.id+'/versions')),firstValueFrom(this.http.get<Array<{eventType:string;details:string;createdAt:string}>>(this.base+'/'+row.id+'/history'))]);this.selected.set(detail);this.versions.set(versions);this.history.set(history);}catch{this.error.set('Os detalhes deste documento não estão disponíveis neste espaço.');}}
  protected beginCreate():void{this.form=this.emptyForm();this.editVersion=null;this.file=null;this.showForm.set(true);this.selected.set(null);this.error.set('');}
  protected edit():void{const d=this.selected();if(!d)return;this.form={title:d.title,category:d.category,description:d.description,issuer:d.issuer,referenceNumber:d.referenceNumber??'',issuedOn:d.issuedOn??'',expiresOn:d.expiresOn??'',responsibleUserId:d.responsibleUserId??'',labels:d.labels.join(', '),notes:d.notes};this.editVersion=d.version;this.showForm.set(true);}
  protected selectFile(event:Event):void{const input=event.target as HTMLInputElement;this.file=input.files?.[0]??null;}
  protected async save():Promise<void>{if(this.uploading())return;this.error.set('');if(this.editVersion===null&&!this.file){this.error.set('Selecione um arquivo PDF, PNG ou JPEG.');return;}this.uploading.set(true);this.uploadProgress.set(0);
    const metadata={...this.form,title:this.form.title.trim(),referenceNumber:this.form.referenceNumber.trim()||null,issuedOn:this.form.issuedOn||null,expiresOn:this.form.expiresOn||null,responsibleUserId:this.form.responsibleUserId||null,labels:this.form.labels.split(',').map(v=>v.trim()).filter(Boolean),version:this.editVersion??0};
    try{if(this.editVersion!==null&&this.selected()){await firstValueFrom(this.http.put(this.base+'/'+this.selected()!.id,metadata));this.notice.set('Metadados atualizados.');}
      else{const data=new FormData();data.append('metadata',new Blob([JSON.stringify(metadata)],{type:'application/json'}));data.append('file',this.file!);await firstValueFrom(this.http.post(this.base,data,{observe:'events',reportProgress:true}).pipe(tap(event=>{if(event.type===HttpEventType.UploadProgress&&event.total)this.uploadProgress.set(Math.round(event.loaded/event.total*100));}),filter(event=>event.type===HttpEventType.Response)));this.notice.set('Documento enviado. O arquivo está armazenado em área privada e ainda não foi verificado contra malware.');}
      this.showForm.set(false);await this.load();if(this.opportunityId)await this.loadDocumentOptions();
    }catch{this.error.set('Não foi possível salvar. Verifique os campos e o formato/tamanho do arquivo.');}finally{this.uploading.set(false);}}
  protected async uploadVersion():Promise<void>{const doc=this.selected();if(!doc||!this.newVersionFile)return;this.uploading.set(true);const data=new FormData();data.append('file',this.newVersionFile);try{await firstValueFrom(this.http.post<Version>(this.base+'/'+doc.id+'/versions?version='+doc.version,data));this.newVersionFile=null;this.notice.set('Nova versão enviada. O arquivo ainda não foi verificado contra malware.');await this.loadDetails(doc);await this.load();}catch{this.error.set('Não foi possível adicionar a versão. O documento pode ter sido atualizado por outra pessoa.');}finally{this.uploading.set(false);}}
  protected async download(version?:Version):Promise<void>{const doc=this.selected();if(!doc)return;try{const url=version?`${this.base}/${doc.id}/versions/${version.versionNumber}/download`:`${this.base}/${doc.id}/download`;const blob=await firstValueFrom(this.http.get(url,{responseType:'blob'}));const objectUrl=URL.createObjectURL(blob);const a=document.createElement('a');a.href=objectUrl;a.download=version?.fileName??doc.latestVersion?.fileName??doc.title;a.click();URL.revokeObjectURL(objectUrl);}catch{this.error.set('O download não está disponível ou este arquivo foi rejeitado.');}}
  protected async setArchived(restore:boolean):Promise<void>{const d=this.selected();if(!d||!confirm(restore?'Restaurar este documento?':'Arquivar este documento?'))return;try{await firstValueFrom(this.http.post(`${this.base}/${d.id}/${restore?'restore':'archive'}?version=${d.version}`,{}));this.selected.set(null);this.notice.set(restore?'Documento restaurado.':'Documento arquivado.');await this.load();}catch{this.error.set('Não foi possível concluir. Atualize o documento e tente novamente.');}}
  protected onFileChange(event:Event,version=false):void{const file=(event.target as HTMLInputElement).files?.[0]??null;if(version)this.newVersionFile=file;else this.file=file;}
  protected toggleDay(day:number):void{this.alertDays.update(days=>days.includes(day)?days.filter(value=>value!==day):[...days,day].sort((a,b)=>b-a));}
  protected async createChecklist():Promise<void>{if(!this.opportunityId)return;try{const checklist=await firstValueFrom(this.http.post<Checklist>(`${this.base}/opportunities/${this.opportunityId}/checklists`,{title:'Checklist de habilitação',templateKey:'INITIAL_CATEGORIES'}));this.checklists.update(items=>[checklist,...items]);this.notice.set('Checklist de referência criado. Confira os requisitos do edital.');}catch{this.error.set('Não foi possível criar o checklist para esta oportunidade.');}}
  protected async loadChecklists():Promise<void>{try{this.checklists.set(await firstValueFrom(this.http.get<Checklist[]>(`${this.base}/opportunities/${this.opportunityId}/checklists`)));await this.loadDocumentOptions();}catch{this.error.set('Não foi possível carregar o checklist desta oportunidade.');}}
  protected async updateRequirement(checklist:Checklist,item:Requirement):Promise<void>{const status=this.requirementStatus[item.id]??item.status;const documentId=this.requirementDocument[item.id]||item.documentId||null;try{await firstValueFrom(this.http.put(`${this.base}/checklists/${checklist.id}/requirements/${item.id}`,{title:item.title,category:item.category,status,documentId,responsibleUserId:item.responsibleUserId,dueAt:item.dueAt,notes:item.notes,version:item.version}));this.notice.set('Acompanhamento atualizado.');await this.loadChecklists();}catch{this.error.set('Não foi possível atualizar o requisito. Verifique documento, permissão e versão.');}}
  protected async loadDocumentOptions():Promise<void>{try{const p=await firstValueFrom(this.http.get<Page>(this.base,{params:{page:0,size:100,archived:false}}));this.documents.set(p.items);}catch{this.documents.set([]);}}
  protected labelValidity(value:Validity):string{return STATUS_LABEL[value];}protected labelCategory(value:Category):string{return CATEGORY_LABEL[value];}
  protected formattedSize(size:number):string{return size<1_000_000?`${Math.ceil(size/1024)} KB`:`${(size/1_000_000).toFixed(1)} MB`;}
  private emptyForm():DocForm{return{title:'',category:'COMPLEMENTARY',description:'',issuer:'',referenceNumber:'',issuedOn:'',expiresOn:'',responsibleUserId:'',labels:'',notes:''};}
}
