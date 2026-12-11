import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { BusinessWorkspace } from '../business/business-workspace';

type Status='PENDING'|'IN_PROGRESS'|'COMPLETED'|'CANCELLED';
type Recurrence='NONE'|'DAILY'|'WEEKLY'|'MONTHLY';
interface Subtask {id?:string;title:string;completed:boolean;sortOrder?:number}
interface Task {id:string;title:string;description:string;category:string;responsibleUserId:string|null;priority:string;startsOn:string|null;dueOn:string|null;dueTime:string|null;status:Status;labels:string[];notes:string;sourceModule:string|null;sourceRecordId:string|null;recurrence:Recurrence;recurrenceUntil:string|null;reminderMinutes:number|null;notifyEmail:boolean;simulated:boolean;archived:boolean;version:number;createdAt:string;updatedAt:string;subtasks:Subtask[]}
interface Event {id:string;source:string;title:string;description:string;dueOn:string;dueTime:string|null;status:Status;overdue:boolean;simulated:boolean;personal:boolean;sourcePath:string|null;taskId:string|null;occurrenceOn:string|null}
interface Assignee {id:string;email:string}
const PAGE_SIZE=20;

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,selector:'app-agenda-page',imports:[FormsModule,MatButtonModule,MatCheckboxModule,MatFormFieldModule,MatInputModule,MatSelectModule,MatProgressSpinnerModule],templateUrl:'./agenda-page.html',styleUrl:'./agenda-page.scss'})
export class AgendaPage {
  private readonly http=inject(HttpClient);private readonly router=inject(Router);protected readonly workspace=inject(BusinessWorkspace);
  protected readonly pageSize=PAGE_SIZE;
  protected readonly mode=signal<'MONTH'|'WEEK'|'LIST'>('MONTH');protected readonly view=signal<'MINE'|'TEAM'|'ALL'>('MINE');
  protected readonly timeZone=signal('America/Campo_Grande');protected readonly period=signal(this.today());protected readonly tasks=signal<Task[]>([]);protected readonly events=signal<Event[]>([]);protected readonly assignees=signal<Assignee[]>([]);
  protected readonly loading=signal(false);protected readonly saving=signal(false);protected readonly error=signal('');protected readonly notice=signal('');
  protected readonly taskPage=signal(0);protected readonly taskTotal=signal(0);protected readonly taskPageCount=computed(()=>Math.max(1,Math.ceil(this.taskTotal()/PAGE_SIZE)));
  protected readonly showForm=signal(false);protected readonly editing=signal<Task|null>(null);protected readonly selected=signal<Event|null>(null);protected readonly selectedTask=signal<Task|null>(null);
  protected readonly search=signal('');protected readonly statusFilter=signal('');protected readonly categoryFilter=signal('');protected readonly priorityFilter=signal('');protected readonly responsibleFilter=signal('');protected readonly moduleFilter=signal('');protected readonly overdueOnly=signal(false);protected readonly archived=signal(false);
  protected form:TaskForm=this.emptyForm();protected readonly filteredTasks=computed(()=>this.tasks().filter(t=>(!this.statusFilter()||t.status===this.statusFilter())&&(!this.categoryFilter()||t.category===this.categoryFilter())&&(!this.priorityFilter()||t.priority===this.priorityFilter())&&(!this.responsibleFilter()||t.responsibleUserId===this.responsibleFilter())&&(!this.overdueOnly()||this.isOverdue(t))));
  protected readonly filteredEvents=computed(()=>this.events().filter(e=>!this.moduleFilter()||e.source===this.moduleFilter()));
  protected readonly periodLabel=computed(()=>{if(this.mode()!=='LIST')return this.period().slice(0,7);const [from,to]=this.range();return `${this.dateLabel(from)} – ${this.dateLabel(to)}`;});protected readonly calendarDays=computed(()=>this.daysForMode());protected readonly overdueCount=computed(()=>this.tasks().filter(t=>this.isOverdue(t)).length);
  private readonly api=()=>`/api/v1/workspaces/${this.workspace.activeWorkspace()?.id}/agenda`;
  constructor(){void this.initialize();}
  protected async initialize(){await this.workspace.load();await this.reload();}
  protected async reload(){const active=this.workspace.activeWorkspace();if(!active)return;this.loading.set(true);this.error.set('');
    const [from,to]=this.range();try{let params=new HttpParams().set('view',this.view()).set('search',this.search()).set('page',String(this.taskPage())).set('size',String(PAGE_SIZE)).set('archived',String(this.archived())).set('overdue',String(this.overdueOnly()));if(this.statusFilter())params=params.set('status',this.statusFilter());if(this.categoryFilter())params=params.set('category',this.categoryFilter());if(this.priorityFilter())params=params.set('priority',this.priorityFilter());if(this.responsibleFilter())params=params.set('responsible',this.responsibleFilter());
      const [tasks,events,members]=await Promise.all([firstValueFrom(this.http.get<{items:Task[];total:number}>(`${this.api()}/tasks`,{params})),firstValueFrom(this.http.get<{items:Event[];timeZone:string}>(`${this.api()}/events`,{params:{from,to,view:this.view()}})),firstValueFrom(this.http.get<Assignee[]>(`${this.api()}/assignees`))]);this.tasks.set(tasks.items);this.taskTotal.set(tasks.total);this.events.set(events.items);this.assignees.set(members);this.timeZone.set(events.timeZone);
    }catch{this.error.set('Não foi possível carregar a agenda deste espaço. Confira sua conexão e tente novamente.');}finally{this.loading.set(false);}}
  protected shift(delta:number){this.period.set(this.addPeriod(this.period(),delta));void this.reload();}
  protected async pageTasks(delta:number){const next=this.taskPage()+delta;if(next<0||next>=this.taskPageCount())return;this.taskPage.set(next);await this.reload();}
  protected todayPeriod(){this.period.set(this.today());void this.reload();}
  protected setMode(mode:'MONTH'|'WEEK'|'LIST'){this.mode.set(mode);void this.reload();}
  protected async submit(){if(this.saving()||!this.form.title.trim())return;const active=this.workspace.activeWorkspace();if(!active)return;this.saving.set(true);this.error.set('');
    const existing=this.editing();const body={...this.form,title:this.form.title.trim(),startsOn:this.form.startsOn||null,dueOn:this.form.dueOn||null,dueTime:this.form.dueTime||null,recurrenceUntil:this.form.recurrenceUntil||null,responsibleUserId:this.form.responsibleUserId||null,sourceModule:this.form.sourceModule||null,sourceRecordId:this.form.sourceRecordId||null,labels:this.form.labelsText.split(',').map(v=>v.trim()).filter(Boolean),subtasks:this.form.subtasks.filter(s=>s.title.trim()),version:existing?.version??0};delete (body as Partial<TaskForm>).labelsText;
    try{if(existing)await firstValueFrom(this.http.put(`${this.api()}/tasks/${existing.id}`,body));else await firstValueFrom(this.http.post(`${this.api()}/tasks`,body));if(!existing)this.taskPage.set(0);this.notice.set(existing?'Tarefa atualizada.':'Tarefa criada.');this.cancelForm();await this.reload();}catch{this.error.set('Não foi possível salvar. Verifique os campos, permissões e se a tarefa foi alterada em outra sessão.');}finally{this.saving.set(false);}}
  protected create(){this.editing.set(null);this.form=this.emptyForm();this.showForm.set(true);}
  protected edit(task:Task){this.editing.set(task);this.form={title:task.title,description:task.description,category:task.category,responsibleUserId:task.responsibleUserId||'',priority:task.priority,startsOn:task.startsOn||'',dueOn:task.dueOn||'',dueTime:task.dueTime||'',status:task.status,labelsText:task.labels.join(', '),notes:task.notes,sourceModule:task.sourceModule||'',sourceRecordId:task.sourceRecordId||'',recurrence:task.recurrence,recurrenceUntil:task.recurrenceUntil||'',reminderMinutes:task.reminderMinutes,notifyEmail:task.notifyEmail,subtasks:task.subtasks.map(s=>({title:s.title,completed:s.completed}))};this.showForm.set(true);}
  protected cancelForm(){this.showForm.set(false);this.editing.set(null);}
  protected addSubtask(){this.form.subtasks.push({title:'',completed:false});}
  protected async duplicate(task:Task){try{await firstValueFrom(this.http.post(`${this.api()}/tasks/${task.id}/duplicate`,{}));this.notice.set('Tarefa duplicada como pendente.');await this.reload();}catch{this.error.set('Não foi possível duplicar a tarefa.');}}
  protected async changeStatus(task:Task,status:Status){try{await firstValueFrom(this.http.put(`${this.api()}/tasks/${task.id}/status`,{}, {params:{version:String(task.version),value:status}}));this.notice.set(status==='COMPLETED'?'Tarefa concluída.':'Tarefa reaberta.');await this.reload();}catch{this.error.set('A tarefa foi alterada em outra sessão. Atualize e tente novamente.');}}
  protected async completeOccurrence(event:Event,completed:boolean){if(!event.taskId||!event.occurrenceOn)return;try{await firstValueFrom(this.http.put(`${this.api()}/tasks/${event.taskId}/occurrences/${event.occurrenceOn}`,{}, {params:{completed:String(completed)}}));this.notice.set(completed?'Ocorrência concluída.':'Ocorrência reaberta.');await this.reload();}catch{this.error.set('Não foi possível atualizar esta ocorrência.');}}
  protected async archive(task:Task,restore=false){try{await firstValueFrom(this.http.post(`${this.api()}/tasks/${task.id}/${restore?'restore':'archive'}`,{}, {params:{version:String(task.version)}}));this.notice.set(restore?'Tarefa restaurada.':'Tarefa arquivada.');await this.reload();}catch{this.error.set('A tarefa foi alterada em outra sessão. Atualize e tente novamente.');}}
  protected async openEvent(event:Event){this.selected.set(event);this.selectedTask.set(null);if(event.source!=='TASK'){if(event.sourcePath)await this.router.navigateByUrl(event.sourcePath);return;}if(event.taskId){try{this.selectedTask.set(await firstValueFrom(this.http.get<Task>(`${this.api()}/tasks/${event.taskId}`)));}catch{this.error.set('A tarefa não está disponível neste espaço.');}}}
  protected async completeSelectedOccurrence(completed:boolean){const event=this.selected(),task=this.selectedTask();if(!event||!task)return;if(task.recurrence==='NONE')await this.changeStatus(task,completed?'COMPLETED':'PENDING');else await this.completeOccurrence(event,completed);this.selected.set(null);this.selectedTask.set(null);}
  protected openTaskEditor(){const task=this.selectedTask();if(task)this.edit(task);}
  protected openSource(){const path=this.selected()?.sourcePath;if(path)void this.router.navigateByUrl(path);}
  protected statusLabel(s:string){return ({PENDING:'Pendente',IN_PROGRESS:'Em andamento',COMPLETED:'Concluída',CANCELLED:'Cancelada',ACTIVE:'Ativa',NEW:'Nova',IN_REVIEW:'Em revisão'} as Record<string,string>)[s]||s;}
  protected sourceLabel(s:string){return ({TASK:'Tarefa',PROCUREMENT:'Licitação monitorada',OPPORTUNITY:'Oportunidade',PROPOSAL:'Proposta',DOCUMENT:'Documento',CHECKLIST:'Checklist',CONTRACT:'Vigência contratual',CONTRACT_DELIVERY:'Entrega/medição',CONTRACT_PAYMENT:'Pagamento',CONTRACT_OBLIGATION:'Obrigação'} as Record<string,string>)[s]||s;}
  protected isOverdue(task:Task){return !!task.dueOn&&task.dueOn<this.today()&&task.status!=='COMPLETED'&&task.status!=='CANCELLED'&&!task.archived;}
  protected eventsFor(date:string){return this.filteredEvents().filter(e=>e.dueOn===date);}
  protected dateLabel(date:string){return date?date.split('-').reverse().join('/'):'Sem prazo';}
  protected trackDate(_i:number,date:string){return date;}
  private emptyForm():TaskForm{return{title:'',description:'',category:'GENERAL',responsibleUserId:'',priority:'MEDIUM',startsOn:'',dueOn:'',dueTime:'',status:'PENDING',labelsText:'',notes:'',sourceModule:'',sourceRecordId:'',recurrence:'NONE',recurrenceUntil:'',reminderMinutes:null,notifyEmail:false,subtasks:[]};}
  private today(){const p=new Intl.DateTimeFormat('en-CA',{timeZone:this.timeZone(),year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(new Date());return `${p.find(x=>x.type==='year')!.value}-${p.find(x=>x.type==='month')!.value}-${p.find(x=>x.type==='day')!.value}`;}
  private range():[string,string]{const [y,m,d]=this.period().split('-').map(Number);if(this.mode()==='MONTH'){const first=Date.UTC(y,m-1,1);const weekday=(new Date(first).getUTCDay()+6)%7;const start=new Date(first-weekday*86400000);const end=new Date(start.getTime()+41*86400000);return [this.utcDate(start),this.utcDate(end)];}if(this.mode()==='WEEK'){const base=Date.UTC(y,m-1,d);const weekday=(new Date(base).getUTCDay()+6)%7;const start=new Date(base-weekday*86400000);return [this.utcDate(start),this.utcDate(new Date(start.getTime()+6*86400000))];}const start=Date.UTC(y,m-1,d);return [this.period(),this.utcDate(new Date(start+30*86400000))];}
  private daysForMode():string[]{const [from,to]=this.range();const start=Date.parse(`${from}T00:00:00Z`),end=Date.parse(`${to}T00:00:00Z`),days:string[]=[];for(let n=start;n<=end;n+=86400000)days.push(this.utcDate(new Date(n)));return days;}
  private addPeriod(date:string,delta:number){const [y,m,d]=date.split('-').map(Number);if(this.mode()==='MONTH'){const target=new Date(Date.UTC(y,m-1+delta,1));const maxDay=new Date(Date.UTC(target.getUTCFullYear(),target.getUTCMonth()+1,0)).getUTCDate();target.setUTCDate(Math.min(d,maxDay));return this.utcDate(target);}const base=Date.UTC(y,m-1,d);return this.utcDate(new Date(base+(this.mode()==='WEEK'?delta*7:delta*30)*86400000));}
  private utcDate(d:Date){return `${d.getUTCFullYear()}-${String(d.getUTCMonth()+1).padStart(2,'0')}-${String(d.getUTCDate()).padStart(2,'0')}`;}
}
interface TaskForm {title:string;description:string;category:string;responsibleUserId:string;priority:string;startsOn:string;dueOn:string;dueTime:string;status:Status;labelsText:string;notes:string;sourceModule:string;sourceRecordId:string;recurrence:Recurrence;recurrenceUntil:string;reminderMinutes:number|null;notifyEmail:boolean;subtasks:{title:string;completed:boolean}[]}
