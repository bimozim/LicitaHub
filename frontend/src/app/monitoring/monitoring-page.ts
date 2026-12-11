import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { CurrencyPipe, DatePipe } from '@angular/common';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { Router } from '@angular/router';
import { BusinessWorkspace } from '../business/business-workspace';

interface Criteria {
  requiredKeywords: string[]; desiredKeywords: string[]; excludedKeywords: string[]; segments: string[]; cnaes: string[];
  states: string[]; municipalities: string[]; modalities: number[]; agencies: string[];
  minimumValue: number | null; maximumValue: number | null; deadlineWithinDays: number | null;
}
interface Weights { keywords: number; location: number; modality: number; agency: number; value: number; deadline: number; }
interface Profile {
  id: string; workspaceId: string; name: string; enabled: boolean; criteria: Criteria; weights: Weights;
  minimumScore: number; notifyInApp: boolean; notifyEmail: boolean; notificationFrequency: 'IMMEDIATE'|'DAILY'|'WEEKLY'; version: number; createdAt:string;
}
interface Reason { criterion: string; outcome: string; explanation: string; points: number; }
interface Procurement {
  id: string; controlNumber: string; purchaseNumber: string | null; modalityId: number; modality: string; object: string;
  organization: string | null; municipality: string | null; uf: string | null; estimatedTotal: number | null;
  proposalCloseAt: string | null; sourceUrl: string | null;
}
interface Match { id: string; profileId: string; profileName: string; procurementId: string; score: number; reasons: Reason[]; state: string; procurement: Procurement; }
interface ProcurementDetail { procurement:Procurement; supplementaryInfo:string|null; legalBasis:string|null;
  items:Array<{number:number|null;description:string;quantity:number|null;unit:string|null;estimatedUnitValue:number|null;budgetConfidential:boolean}>;
  documents:Array<{sequence:number|null;title:string|null;publishedOn:string|null;url:string|null}>; officialPortalUrl:string; stale:boolean; }
interface MatchPage { items: Match[]; total: number; page: number; size: number; }
type Draft = {
  name: string; required: string; desired: string; excluded: string; segments: string; cnaes: string;
  states: string; municipalities: string; modalities: string; agencies: string;
  minimumValue: number | null; maximumValue: number | null; deadlineWithinDays: number | null;
  minimumScore: number; weights:Weights; notifyInApp: boolean; notifyEmail: boolean; notificationFrequency:'IMMEDIATE'|'DAILY'|'WEEKLY';
};

const blankDraft = (): Draft => ({ name:'',required:'',desired:'',excluded:'',segments:'',cnaes:'',states:'',municipalities:'',modalities:'',agencies:'',
  minimumValue:null,maximumValue:null,deadlineWithinDays:null,minimumScore:50,weights:{keywords:50,location:15,modality:10,agency:10,value:10,deadline:5},
  notifyInApp:true,notifyEmail:false,notificationFrequency:'IMMEDIATE' });

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-monitoring-page',
  imports: [FormsModule, CurrencyPipe, DatePipe, MatButtonModule, MatCheckboxModule, MatFormFieldModule,
    MatInputModule, MatProgressSpinnerModule, MatSelectModule],
  templateUrl: './monitoring-page.html',
  styleUrl: './monitoring-page.scss',
})
export class MonitoringPage {
  private readonly http=inject(HttpClient);
  private readonly router=inject(Router);
  protected readonly workspace=inject(BusinessWorkspace);
  protected readonly profiles=signal<Profile[]>([]);
  protected readonly matches=signal<MatchPage|null>(null);
  protected readonly matchesLoading=signal(false);
  protected readonly matchesError=signal('');
  protected readonly selectedProfile=signal('');
  protected readonly selectedState=signal('');
  protected readonly loading=signal(false);
  protected readonly saving=signal(false);
  protected readonly error=signal('');
  protected readonly notice=signal('');
  protected readonly showForm=signal(false);
  protected readonly editing=signal<Profile|null>(null);
  protected readonly expanded=signal<string|null>(null);
  protected readonly detailCache=signal<Record<string,ProcurementDetail>>({});
  protected readonly detailLoading=signal<string|null>(null);
  protected readonly detailError=signal('');
  protected draft=blankDraft();
  protected page=0;

  constructor(){ void this.initialize(); }

  private async initialize():Promise<void>{
    this.loading.set(true); this.error.set('');
    try { await this.workspace.load(); await this.loadProfiles(); await this.loadMatches(); }
    catch(failure){ this.showError(failure); }
    finally { this.loading.set(false); }
  }

  protected startCreate():void{ this.editing.set(null); this.draft=blankDraft(); this.showForm.set(true); this.error.set(''); }
  protected startEdit(profile:Profile):void{
    this.editing.set(profile); const c=profile.criteria;
    this.draft={name:profile.name,required:(c.requiredKeywords??[]).join(', '),desired:(c.desiredKeywords??[]).join(', '),excluded:(c.excludedKeywords??[]).join(', '),
      segments:(c.segments??[]).join(', '),cnaes:(c.cnaes??[]).join(', '),states:(c.states??[]).join(', '),municipalities:(c.municipalities??[]).join(', '),
      modalities:(c.modalities??[]).join(', '),agencies:(c.agencies??[]).join(', '),minimumValue:c.minimumValue,maximumValue:c.maximumValue,
      deadlineWithinDays:c.deadlineWithinDays,minimumScore:profile.minimumScore,weights:{...profile.weights},notifyInApp:profile.notifyInApp,notifyEmail:profile.notifyEmail,notificationFrequency:profile.notificationFrequency};
    this.showForm.set(true); this.error.set('');
  }
  protected cancelForm():void{this.showForm.set(false);this.editing.set(null);this.error.set('');}

  protected async saveProfile():Promise<void>{
    const workspace=this.workspace.activeWorkspace(); if(!workspace||this.saving())return;
    if(this.draft.minimumValue!==null&&this.draft.maximumValue!==null&&this.draft.minimumValue>this.draft.maximumValue){this.error.set('O valor mínimo não pode superar o máximo.');return;}
    this.saving.set(true);this.error.set('');
    const criteria:Criteria={requiredKeywords:this.tokens(this.draft.required),desiredKeywords:this.tokens(this.draft.desired),excludedKeywords:this.tokens(this.draft.excluded),
      segments:this.tokens(this.draft.segments),cnaes:this.tokens(this.draft.cnaes),states:this.tokens(this.draft.states).map(s=>s.toUpperCase()),
      municipalities:this.tokens(this.draft.municipalities),modalities:this.tokens(this.draft.modalities).map(Number).filter(n=>Number.isInteger(n)&&n>=1&&n<=13),
      agencies:this.tokens(this.draft.agencies),minimumValue:this.draft.minimumValue,maximumValue:this.draft.maximumValue,deadlineWithinDays:this.draft.deadlineWithinDays};
    const body={name:this.draft.name.trim(),enabled:this.editing()?.enabled??true,criteria,weights:this.draft.weights,minimumScore:this.draft.minimumScore,
      notifyInApp:this.draft.notifyInApp,notifyEmail:this.draft.notifyEmail,notificationFrequency:this.draft.notificationFrequency};
    try{
      const editing=this.editing();
      if(editing) await firstValueFrom(this.http.put(`/api/v1/workspaces/${workspace.id}/monitoring/profiles/${editing.id}?version=${editing.version}`,body));
      else await firstValueFrom(this.http.post(`/api/v1/workspaces/${workspace.id}/monitoring/profiles`,body));
      this.notice.set(editing?'Perfil atualizado. O catálogo recente será reavaliado em segundo plano.':'Perfil criado. O catálogo recente será avaliado em segundo plano.');
      this.showForm.set(false);this.editing.set(null);await this.loadProfiles();await this.loadMatches();
    }catch(failure){this.showError(failure);}finally{this.saving.set(false);}
  }

  protected async toggle(profile:Profile):Promise<void>{const ws=this.workspace.activeWorkspace();if(!ws)return;try{
    await firstValueFrom(this.http.patch(`/api/v1/workspaces/${ws.id}/monitoring/profiles/${profile.id}/enabled?value=${!profile.enabled}`,{}));
    await this.loadProfiles();this.notice.set(!profile.enabled?'Perfil ativado.':'Perfil pausado.');
  }catch(failure){this.showError(failure);}}
  protected async duplicate(profile:Profile):Promise<void>{const ws=this.workspace.activeWorkspace();if(!ws)return;try{
    await firstValueFrom(this.http.post(`/api/v1/workspaces/${ws.id}/monitoring/profiles/${profile.id}/duplicate`,{}));await this.loadProfiles();this.notice.set('Perfil duplicado como rascunho.');
  }catch(failure){this.showError(failure);}}
  protected async remove(profile:Profile):Promise<void>{const ws=this.workspace.activeWorkspace();if(!ws||!confirm(`Excluir o perfil “${profile.name}” e seus resultados?`))return;try{
    await firstValueFrom(this.http.delete(`/api/v1/workspaces/${ws.id}/monitoring/profiles/${profile.id}`));await this.loadProfiles();await this.loadMatches();this.notice.set('Perfil excluído.');
  }catch(failure){this.showError(failure);}}
  protected async filterProfile(value:string):Promise<void>{this.selectedProfile.set(value);this.page=0;await this.loadMatches();}
  protected async filterState(value:string):Promise<void>{this.selectedState.set(value);this.page=0;await this.loadMatches();}
  protected async pageBy(offset:number):Promise<void>{this.page=Math.max(0,this.page+offset);await this.loadMatches();}
  protected async setState(match:Match,state:'NEW'|'FAVORITE'|'DISMISSED'|'VIEWED'):Promise<void>{const ws=this.workspace.activeWorkspace();if(!ws)return;try{
    await firstValueFrom(this.http.patch(`/api/v1/workspaces/${ws.id}/monitoring/matches/${match.id}`,{state}));await this.loadMatches();
  }catch(failure){this.showError(failure);}}
  protected async createOpportunity(match:Match):Promise<void>{const ws=this.workspace.activeWorkspace();if(!ws)return;
    try{const result=await firstValueFrom(this.http.post<{summary:{id:string}}>(`/api/v1/workspaces/${ws.id}/opportunities/from-monitoring/${match.id}`,{}));
      await this.router.navigate(['/oportunidades',result.summary.id]);
    }catch(failure){this.showError(failure);}}
  protected async toggleDetails(id:string):Promise<void>{
    if(this.expanded()===id){this.expanded.set(null);return;}
    this.expanded.set(id);this.detailError.set('');
  }
  protected async loadDetails(id:string):Promise<void>{
    if(this.detailCache()[id]||this.detailLoading()===id)return;
    this.detailError.set('');
    this.detailLoading.set(id);
    try{const detail=await firstValueFrom(this.http.get<ProcurementDetail>(`/api/v1/procurements/${id}`));this.detailCache.update(cache=>({...cache,[id]:detail}));}
    catch{this.detailError.set('Os detalhes complementares estão indisponíveis. A correspondência e os dados do catálogo permanecem visíveis.');}
    finally{this.detailLoading.set(null);}
  }
  protected labelOutcome(value:string):string{return ({MATCH:'Atendido',NO_MATCH:'Não atendido',ELIMINATED:'Eliminatório',DATA_UNAVAILABLE:'Dado indisponível'} as Record<string,string>)[value]??value;}
  protected pageCount():number{return Math.max(1,Math.ceil((this.matches()?.total??0)/12));}

  private async loadProfiles():Promise<void>{const ws=this.workspace.activeWorkspace();if(!ws)return;this.profiles.set(await firstValueFrom(this.http.get<Profile[]>(`/api/v1/workspaces/${ws.id}/monitoring/profiles`)));}
  private async loadMatches():Promise<void>{const ws=this.workspace.activeWorkspace();if(!ws)return;const profile=this.selectedProfile(),state=this.selectedState();
    this.matchesLoading.set(true);this.matchesError.set('');
    try { this.matches.set(await firstValueFrom(this.http.get<MatchPage>(`/api/v1/workspaces/${ws.id}/monitoring/matches`,{params:{page:this.page,size:12,...(profile?{profileId:profile}:{}),...(state?{state}:{})}}))); }
    catch { this.matchesError.set('Não foi possível carregar as correspondências. Tente novamente; seus perfis permanecem salvos.'); }
    finally { this.matchesLoading.set(false); }
  }
  private tokens(value:string):string[]{return [...new Set(value.split(/[\n,;]/).map(token=>token.trim()).filter(Boolean))];}
  private showError(failure:unknown):void{const status=failure instanceof HttpErrorResponse?failure.status:0;
    this.error.set(status===403?'Seu papel não permite esta alteração.':status===404?'Este espaço ou recurso não está disponível.':status===409?'O perfil foi alterado em outra sessão; atualize a tela.':'Não foi possível concluir a operação. Tente novamente.');}
}
