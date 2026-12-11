import { CurrencyPipe, DatePipe, DecimalPipe, JsonPipe, registerLocaleData } from '@angular/common';
import localePtBr from '@angular/common/locales/pt';
import { CdkDrag, CdkDragDrop, CdkDropList, CdkDropListGroup, moveItemInArray, transferArrayItem } from '@angular/cdk/drag-drop';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { DomSanitizer, SafeResourceUrl } from '@angular/platform-browser';
import { BusinessWorkspace } from '../business/business-workspace';

registerLocaleData(localePtBr);

type Stage='IDENTIFIED'|'ANALYSIS'|'PREPARATION'|'PROPOSAL_SENT'|'IN_DISPUTE'|'WAITING_RESULT'|'WON'|'LOST'|'DISCARDED';
type Priority='LOW'|'MEDIUM'|'HIGH'|'URGENT';
type Source='PNCP'|'MONITORING'|'MANUAL'|'SIMULATION';
interface Opportunity { id:string;source:Source;title:string;contractingAuthority:string;estimatedValue:number|null;estimatedValueSource:'OFFICIAL'|'INTERNAL';proposedValue:number|null;proposalDeadline:string|null;responsibleUserId:string|null;responsibleName:string|null;priority:Priority;labels:string[];stage:Stage;position:number;simulated:boolean;archived:boolean;version:number;createdAt:string;updatedAt:string; }
interface OpportunityView { summary:Opportunity;workspaceId:string;description:string;notes:string;sourceProcurementId:string|null;sourceMonitoringMatchId:string|null;sourceSimulationId:string|null;sourceItemKey:string|null;sourceControlNumber:string|null;sourceUrl:string|null; }
interface Column { stage:Stage;items:Opportunity[];total:number; }
interface Board { columns:Column[];total:number;truncated:boolean; }
interface Assignee { id:string;email:string; }
interface HistoryEvent { id:string;eventType:string;actorUserId:string;actorName:string;details:Record<string,unknown>;createdAt:string; }
interface OpportunityDraft { title:string;description:string;contractingAuthority:string;estimatedValue:string|number;estimatedValueSource:'INTERNAL'|'OFFICIAL';proposedValue:string|number;proposalDeadline:string;responsibleUserId:string;priority:Priority;labels:string;notes:string; }
interface CrmStageMetric {stage:string;count:number;estimatedValue:number;}
interface CrmTrendPoint {bucket:string;created:number;won:number;lost:number;}
interface CrmAuthority {authority:string;count:number;estimatedValue:number;}
interface CrmMetrics {workspaceName:string;simulatedWorkspace:boolean;from:string;to:string;includesInternalEstimates:boolean;active:number;proposal:number;activeEstimatedValue:number;won:number;lost:number;simulated:number;winsInPeriod:number;lossesInPeriod:number;successRate:number;funnel:CrmStageMetric[];evolution:CrmTrendPoint[];authorities:CrmAuthority[];}
type CrmTab='FUNNEL'|'LIST'|'METRICS';
type ReportSection='SUMMARY'|'PERFORMANCE'|'ACTIVE'|'CLOSED'|'SUCCESS'|'VALUES'|'FUNNEL'|'EVOLUTION'|'AUTHORITIES'|'DEADLINES';
const REPORT_SECTIONS:Array<{key:ReportSection;label:string}>=[{key:'SUMMARY',label:'Resumo executivo'},{key:'PERFORMANCE',label:'Indicadores de desempenho'},
  {key:'ACTIVE',label:'Oportunidades ativas'},{key:'CLOSED',label:'Oportunidades vencidas e perdidas'},{key:'SUCCESS',label:'Taxa de sucesso'},
  {key:'VALUES',label:'Valores estimados'},{key:'FUNNEL',label:'Distribuição por etapa do funil'},{key:'EVOLUTION',label:'Gráfico de evolução'},
  {key:'AUTHORITIES',label:'Principais órgãos contratantes'},{key:'DEADLINES',label:'Prazos relevantes'}];

const STAGES:Stage[]=['IDENTIFIED','ANALYSIS','PREPARATION','PROPOSAL_SENT','IN_DISPUTE','WAITING_RESULT','WON','LOST','DISCARDED'];
const STAGE_LABEL:Record<Stage,string>={IDENTIFIED:'Identificada',ANALYSIS:'Em análise',PREPARATION:'Em preparação',PROPOSAL_SENT:'Proposta enviada',IN_DISPUTE:'Em disputa',WAITING_RESULT:'Aguardando resultado',WON:'Vencida',LOST:'Perdida',DISCARDED:'Descartada'};

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector:'app-opportunities-page',
  imports:[FormsModule,DatePipe,CurrencyPipe,DecimalPipe,JsonPipe,CdkDrag,CdkDropList,CdkDropListGroup,MatButtonModule,MatFormFieldModule,MatInputModule,MatSelectModule,MatProgressSpinnerModule],
  templateUrl:'./opportunities-page.html',styleUrl:'./opportunities-page.scss',
})
export class OpportunitiesPage {
  private readonly http=inject(HttpClient); protected readonly router=inject(Router); private readonly route=inject(ActivatedRoute);
  private readonly sanitizer=inject(DomSanitizer);
  protected readonly workspace=inject(BusinessWorkspace);
  protected readonly stages=STAGES; protected readonly stageLabel=STAGE_LABEL;
  protected readonly board=signal<Board|null>(null); protected readonly assignees=signal<Assignee[]>([]);
  protected readonly selected=signal<OpportunityView|null>(null); protected readonly history=signal<HistoryEvent[]>([]);
  protected readonly loading=signal(false); protected readonly saving=signal(false); protected readonly error=signal('');
  protected readonly notice=signal(''); protected readonly showForm=signal(false); protected readonly tableView=signal(false);
  protected readonly tab=signal<CrmTab>('FUNNEL');protected readonly crm=signal<CrmMetrics|null>(null);protected readonly metricsLoading=signal(false);
  protected readonly reportSections=signal<ReportSection[]>(['SUMMARY','PERFORMANCE','SUCCESS','FUNNEL','EVOLUTION','AUTHORITIES']);
  protected readonly metricsPeriod=signal('THIS_MONTH');
  protected readonly reportSectionOptions=REPORT_SECTIONS;protected readonly reportPeriod=signal('MONTHLY');protected readonly reportChart=signal<'LINE'|'BAR'>('LINE');
  protected readonly reportFrom=signal(this.dateStartOfMonth());protected readonly reportTo=signal(this.localDate(new Date()));protected readonly reportBusy=signal('');
  protected readonly pdfPreview=signal<SafeResourceUrl|null>(null);private previewObjectUrl='';
  protected readonly metricsFrom=signal(this.dateStartOfMonth());protected readonly metricsTo=signal(this.localDate(new Date()));
  protected readonly periodOptions=[{value:'THIS_MONTH',label:'Este mês'},...Array.from({length:5},(_,i)=>({value:`LAST_${i+2}`,label:`Últimos ${i+2} meses`})),{value:'LAST_12',label:'Últimos 12 meses'},{value:'CUSTOM',label:'Período personalizado'}];
  protected readonly includeArchived=signal(false); protected readonly page=signal(0); protected readonly total=signal(0);
  protected searchText=''; protected filterStage=''; protected filterResponsible=''; protected filterPriority=''; protected filterSource=''; protected deadlineFilter=''; protected sort='UPDATED_DESC';
  protected draft:OpportunityDraft=this.emptyDraft(); protected editVersion:number|null=null;
  protected comment=''; protected moveStage:Stage='ANALYSIS'; protected moveReason='';
  private workspaceId='';private metricsRequestId=0;

  constructor(){
    const navigationNotice=this.router.getCurrentNavigation()?.extras.state?.['opportunityNotice'];
    if(typeof navigationNotice==='string')this.notice.set(navigationNotice);
    void this.initialize();
    this.route.paramMap.pipe(takeUntilDestroyed(inject(DestroyRef))).subscribe(params=>{
      const id=params.get('id'); if(id&&this.workspaceId) void this.loadDetails(id); else if(!id)this.selected.set(null);
    });
  }
  private async initialize():Promise<void>{
    try { await this.workspace.load(); const active=this.workspace.activeWorkspace(); if(!active){this.error.set('Selecione um espaço de trabalho para continuar.');return;}
      this.workspaceId=active.id; await Promise.all([this.loadBoard(),this.loadAssignees(),this.loadMetrics()]);
      const id=this.route.snapshot.paramMap.get('id');if(id)await this.loadDetails(id);
    } catch {this.error.set('Não foi possível carregar as oportunidades deste espaço.');}
  }
  protected async loadBoard():Promise<void>{
    if(!this.workspaceId)return;this.loading.set(true);this.error.set('');
    try {
      const params:Record<string,string|number|boolean>={search:this.searchText.trim(),archived:this.includeArchived(),sort:this.sort};
      if(this.filterResponsible)params['responsible']=this.filterResponsible;if(this.filterPriority)params['priority']=this.filterPriority;
      if(this.filterSource)params['source']=this.filterSource;if(this.deadlineFilter)params['deadline']=this.deadlineFilter;
      if(this.tableView()){if(this.filterStage)params['stage']=this.filterStage;params['page']=this.page();params['size']=20;
        const result=await firstValueFrom(this.http.get<{items:Opportunity[];total:number}>(`/api/v1/workspaces/${this.workspaceId}/opportunities`,{params}));
        this.total.set(result.total);this.board.set(this.asBoard(result.items));
      } else this.board.set(await firstValueFrom(this.http.get<Board>(`/api/v1/workspaces/${this.workspaceId}/opportunities/kanban`,{params})));
    } catch(e){this.error.set(e instanceof HttpErrorResponse&&e.status===403?'Seu papel não permite consultar este espaço.':'Não foi possível carregar o quadro. Tente novamente.');}
    finally{this.loading.set(false);}
  }
  protected async loadMetrics():Promise<void>{if(!this.workspaceId)return;const requestId=++this.metricsRequestId,from=this.metricsFrom(),to=this.metricsTo();
    if(!from||!to||to<from){this.crm.set(null);this.error.set('Informe um intervalo de datas válido para analisar as oportunidades.');this.metricsLoading.set(false);return;}
    this.metricsLoading.set(true);
    try{const params=new HttpParams().set('from',from).set('to',to);
      const result=await firstValueFrom(this.http.get<CrmMetrics>(`/api/v1/workspaces/${this.workspaceId}/analytics/opportunities`,{params}));
      if(requestId===this.metricsRequestId){this.crm.set(result);this.error.set('');}}
    catch{if(requestId===this.metricsRequestId){this.crm.set(null);this.error.set('Não foi possível calcular as métricas deste workspace. Verifique o período e suas permissões.');}}
    finally{if(requestId===this.metricsRequestId)this.metricsLoading.set(false);}}
  private asBoard(items:Opportunity[]):Board{return {columns:STAGES.map(stage=>{const rows=items.filter(item=>item.stage===stage);return{stage,items:rows,total:rows.length};}),total:this.total(),truncated:false};}
  private async loadAssignees():Promise<void>{try{this.assignees.set(await firstValueFrom(this.http.get<Assignee[]>(`/api/v1/workspaces/${this.workspaceId}/opportunities/assignees`)));}catch{this.assignees.set([]);}}
  protected beginCreate():void{this.draft=this.emptyDraft();this.editVersion=null;this.showForm.set(true);this.selected.set(null);this.error.set('');void this.router.navigateByUrl('/oportunidades');}
  protected async open(id:string):Promise<void>{
    if(this.route.snapshot.paramMap.get('id')!==id){await this.router.navigate(['/oportunidades',id]);return;}
    await this.loadDetails(id);
  }
  private async loadDetails(id:string):Promise<void>{
    try{const view=await firstValueFrom(this.http.get<OpportunityView>(`/api/v1/workspaces/${this.workspaceId}/opportunities/${id}`));
      this.selected.set(view);this.moveStage=view.summary.stage;this.moveReason='';this.history.set(await firstValueFrom(this.http.get<HistoryEvent[]>(`/api/v1/workspaces/${this.workspaceId}/opportunities/${id}/history`)));
    }catch{this.error.set('Esta oportunidade não está disponível neste espaço.');}
  }
  protected edit(view:OpportunityView):void{const s=view.summary;this.draft={title:s.title,description:view.description,contractingAuthority:s.contractingAuthority,
    estimatedValue:s.estimatedValue?.toString()??'',estimatedValueSource:s.estimatedValueSource,proposedValue:s.proposedValue?.toString()??'',proposalDeadline:s.proposalDeadline?.slice(0,16)??'',
    responsibleUserId:s.responsibleUserId??'',priority:s.priority,labels:s.labels.join(', '),notes:view.notes};this.editVersion=s.version;this.showForm.set(true);}
  protected async save():Promise<void>{if(this.saving()||!this.workspaceId)return;this.saving.set(true);this.error.set('');
    if(this.editVersion!==null&&this.draft.estimatedValueSource==='OFFICIAL'&&this.selected()?.summary.estimatedValue!==this.numeric(this.draft.estimatedValue)){
      this.error.set('Valor oficial não pode ser editado como dado do PNCP. Se alterar esse valor, marque-o como estimativa interna.');this.saving.set(false);return;
    }
    try{
      const fields={title:this.draft.title.trim(),description:this.draft.description,contractingAuthority:this.draft.contractingAuthority,
        estimatedValue:this.numeric(this.draft.estimatedValue),estimatedValueSource:this.draft.estimatedValueSource,proposedValue:this.numeric(this.draft.proposedValue),
        proposalDeadline:this.draft.proposalDeadline?new Date(this.draft.proposalDeadline).toISOString():null,responsibleUserId:this.draft.responsibleUserId||null,
        priority:this.draft.priority,labels:this.draft.labels.split(',').map(v=>v.trim()).filter(Boolean),notes:this.draft.notes};
      let view:OpportunityView;
      if(this.editVersion!==null&&this.selected()) view=await firstValueFrom(this.http.put<OpportunityView>(`/api/v1/workspaces/${this.workspaceId}/opportunities/${this.selected()!.summary.id}`,{fields,version:this.editVersion}));
      else view=await firstValueFrom(this.http.post<OpportunityView>(`/api/v1/workspaces/${this.workspaceId}/opportunities`,{source:'MANUAL',fields:{...fields,estimatedValueSource:'INTERNAL'}}));
      this.showForm.set(false);this.notice.set(this.editVersion===null?'Oportunidade criada.':'Oportunidade atualizada.');await this.loadBoard();await this.open(view.summary.id);
    }catch(e){const message=e instanceof HttpErrorResponse&&e.status===409?'Outra pessoa alterou esta oportunidade. Atualize os dados e tente novamente.':'Não foi possível salvar a oportunidade. Confira os campos.';await this.loadBoard();this.error.set(message);}
    finally{this.saving.set(false);}
  }
  protected async drop(event:CdkDragDrop<Opportunity[]>,target:Stage):Promise<void>{
    if(event.previousContainer===event.container){moveItemInArray(event.container.data,event.previousIndex,event.currentIndex);}
    else transferArrayItem(event.previousContainer.data,event.container.data,event.previousIndex,event.currentIndex);
    const item=event.container.data[event.currentIndex];await this.move(item,target,event.currentIndex,'');
  }
  protected async move(item:Opportunity,target:Stage,position:number,reason:string):Promise<void>{
    this.error.set('');try{
      const moved=await firstValueFrom(this.http.patch<OpportunityView>(`/api/v1/workspaces/${this.workspaceId}/opportunities/${item.id}/stage`,{stage:target,position,version:item.version,reason}));
      this.notice.set(`Oportunidade movida para ${STAGE_LABEL[target]}.`);await this.loadBoard();if(this.selected()?.summary.id===item.id)await this.loadDetails(moved.summary.id);
    }catch(e){const message=e instanceof HttpErrorResponse&&e.status===409?'Movimentação concorrente detectada. O quadro foi atualizado; revise e tente novamente.':target==='LOST'||target==='DISCARDED'?'Informe uma justificativa válida para mover a oportunidade.':'Transição não permitida. A posição anterior foi restaurada.';await this.loadBoard();this.error.set(message);}
  }
  protected async moveSelected():Promise<void>{const item=this.selected()?.summary;if(!item)return;await this.move(item,this.moveStage,0,this.moveReason);}
  protected async reopenSelected():Promise<void>{const item=this.selected()?.summary;if(!item||!this.moveReason.trim())return;
    try{await firstValueFrom(this.http.post(`/api/v1/workspaces/${this.workspaceId}/opportunities/${item.id}/reopen`,{stage:this.moveStage,reason:this.moveReason,version:item.version}));
      this.notice.set('Oportunidade reaberta.');await this.loadBoard();await this.open(item.id);
    }catch{this.error.set('Não foi possível reabrir. Verifique sua permissão, o motivo e a versão atual.');await this.loadBoard();}}
  protected async archive(view:OpportunityView):Promise<void>{if(!confirm('Arquivar esta oportunidade?'))return;try{await firstValueFrom(this.http.post(`/api/v1/workspaces/${this.workspaceId}/opportunities/${view.summary.id}/archive?version=${view.summary.version}`,{}));this.selected.set(null);await this.router.navigateByUrl('/oportunidades',{state:{opportunityNotice:'Oportunidade arquivada.'}});await this.loadBoard();}catch{this.error.set('A oportunidade mudou. Atualize o quadro antes de arquivar.');}}
  protected async restore(item:Opportunity):Promise<void>{try{await firstValueFrom(this.http.post(`/api/v1/workspaces/${this.workspaceId}/opportunities/${item.id}/restore?version=${item.version}`,{}));this.notice.set('Oportunidade restaurada.');await this.loadBoard();}catch{this.error.set('Não foi possível restaurar a oportunidade. Atualize a lista.');}}
  protected async addComment():Promise<void>{const item=this.selected()?.summary;if(!item||!this.comment.trim())return;try{await firstValueFrom(this.http.post(`/api/v1/workspaces/${this.workspaceId}/opportunities/${item.id}/comments`,{comment:this.comment.trim()}));this.comment='';await this.open(item.id);}catch{this.error.set('Não foi possível registrar o comentário.');}}
  protected async selectTab(value:CrmTab):Promise<void>{this.tab.set(value);this.tableView.set(value==='LIST');if(value!=='METRICS')await this.loadBoard();}
  protected async periodChanged(value:string):Promise<void>{
    this.metricsPeriod.set(value);
    if(value==='CUSTOM')return;const now=new Date();let from=new Date(now.getFullYear(),now.getMonth(),1);
    if(value.startsWith('LAST_')){const months=Number(value.slice(5));from=new Date(now.getFullYear(),now.getMonth()-(months-1),1);}
    this.metricsFrom.set(this.localDate(from));this.metricsTo.set(this.localDate(now));await this.loadMetrics();
  }
  protected async applyCustomPeriod():Promise<void>{if(!this.metricsFrom()||!this.metricsTo())return;await this.loadMetrics();}
  protected toggleReportSection(section:ReportSection,checked:boolean):void{this.reportSections.update(items=>checked?[...new Set([...items,section])]:items.filter(item=>item!==section));}
  protected async setReportPeriod(value:string):Promise<void>{this.reportPeriod.set(value);if(value==='CUSTOM'){this.reportFrom.set(this.metricsFrom());this.reportTo.set(this.metricsTo());return;}
    const today=new Date();const from=new Date(today);switch(value){case 'WEEKLY':from.setDate(today.getDate()-((today.getDay()+6)%7));break;
      case 'MONTHLY':from.setDate(1);break;case 'QUARTERLY':from.setMonth(Math.floor(today.getMonth()/3)*3,1);break;
      case 'HALF_YEARLY':from.setMonth(today.getMonth()<6?0:6,1);break;case 'YEARLY':from.setMonth(0,1);break;}
    this.reportFrom.set(this.localDate(from));this.reportTo.set(this.localDate(today));}
  protected async exportCrm(format:'pdf'|'csv',preview=false):Promise<void>{if(!this.workspaceId||!this.reportSections().length)return;this.reportBusy.set(preview?'preview':format);this.error.set('');
    const from=this.reportFrom(),to=this.reportTo();if(!from||!to||to<from){this.error.set('Informe um período válido para o relatório.');this.reportBusy.set('');return;}
    const params=new HttpParams().set('format',format).set('from',from).set('to',to)
      .set('chartType',this.reportChart()).set('sections',this.reportSections().join(','));
    try{const blob=await firstValueFrom(this.http.get(`/api/v1/workspaces/${this.workspaceId}/analytics/reports/opportunities/crm/export`,{params,responseType:'blob'}));
      const url=URL.createObjectURL(blob);if(preview){this.releasePreview();this.previewObjectUrl=url;this.pdfPreview.set(this.sanitizer.bypassSecurityTrustResourceUrl(url));}
      else{const a=document.createElement('a');a.href=url;a.download=`licitahub-oportunidades-${from}-${to}.${format}`;a.hidden=true;document.body.appendChild(a);a.click();a.remove();window.setTimeout(()=>URL.revokeObjectURL(url),1000);}}
    catch{this.error.set('Não foi possível preparar o relatório. Confira o período, as seções e suas permissões.');}
    finally{this.reportBusy.set('');}}
  protected closePreview():void{this.pdfPreview.set(null);this.releasePreview();}
  private releasePreview():void{if(this.previewObjectUrl){URL.revokeObjectURL(this.previewObjectUrl);this.previewObjectUrl='';}}
  protected funnelWidth(count:number):number{const max=Math.max(1,...(this.crm()?.funnel.map(row=>row.count)||[]));return Math.max(count?3:0,count/max*100);}
  protected barHeight(value:number,data:CrmTrendPoint[]):number{const max=Math.max(1,...data.map(row=>Math.max(row.created,row.won,row.lost)));return value===0?0:Math.max(3,value/max*92);}
  protected columnValue(stage:Stage):number|null{return this.crm()?.funnel.find(row=>row.stage===stage)?.estimatedValue??null;}
  protected chartLine(key:'created'|'won'|'lost'):string{const data=this.crm()?.evolution||[];if(!data.length)return '';
    const max=Math.max(1,...data.map(row=>Math.max(row.created,row.won,row.lost)));return data.map((row,index)=>`${data.length===1?50:index*100/(data.length-1)},${88-row[key]/max*76}`).join(' ');}
  protected monthLabel(value:string):string{return value.length===7?value:value.slice(5);}
  protected trendLabel(row:CrmTrendPoint):string{return `${this.monthLabel(row.bucket)}: ${row.created} criadas, ${row.won} vencidas, ${row.lost} perdidas`;}
  protected stageName(stage:string):string{return STAGE_LABEL[stage as Stage]||stage;}
  protected reportPeriodOptions=[{value:'WEEKLY',label:'Semanal'},{value:'MONTHLY',label:'Mensal'},{value:'QUARTERLY',label:'Trimestral'},
    {value:'HALF_YEARLY',label:'Semestral'},{value:'YEARLY',label:'Anual'},{value:'CUSTOM',label:'Personalizado'}];
  protected async changeFilter():Promise<void>{this.page.set(0);await this.loadBoard();}
  protected async pageBy(delta:number):Promise<void>{this.page.update(p=>Math.max(0,p+delta));await this.loadBoard();}
  protected labelSource(source:Source):string{return({PNCP:'PNCP · dado oficial',MONITORING:'Monitoramento PNCP',MANUAL:'Cadastro manual',SIMULATION:'Simulada'})[source];}
  protected labelPriority(priority:Priority):string{return({LOW:'Baixa',MEDIUM:'Média',HIGH:'Alta',URGENT:'Urgente'})[priority];}
  protected canMarkOfficial():boolean{const source=this.selected()?.summary.source;return source==='PNCP'||source==='MONITORING';}
  private numeric(value:string|number):number|null{if(typeof value==='number')return Number.isFinite(value)?value:null;if(!value.trim())return null;const parsed=Number(value);return Number.isFinite(parsed)?parsed:null;}
  private emptyDraft():OpportunityDraft{return{title:'',description:'',contractingAuthority:'',estimatedValue:'',estimatedValueSource:'INTERNAL',proposedValue:'',proposalDeadline:'',responsibleUserId:'',priority:'MEDIUM',labels:'',notes:''};}
  private dateStartOfMonth():string{const date=new Date();return this.localDate(new Date(date.getFullYear(),date.getMonth(),1));}
  private localDate(date:Date):string{return `${date.getFullYear()}-${String(date.getMonth()+1).padStart(2,'0')}-${String(date.getDate()).padStart(2,'0')}`;}
}
