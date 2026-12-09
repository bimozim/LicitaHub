import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { BusinessWorkspace } from '../business/business-workspace';
import { OpportunitiesPage } from './opportunities-page';

describe('OpportunitiesPage', () => {
  const workspaceId='personal-workspace-fixture';
  const crmMetrics={workspaceName:'Espaço pessoal',simulatedWorkspace:false,from:'2026-12-01',to:'2026-12-08',includesInternalEstimates:true,
    active:0,proposal:0,activeEstimatedValue:0,won:0,lost:0,simulated:0,winsInPeriod:0,lossesInPeriod:0,successRate:0,funnel:[],evolution:[],authorities:[]};
  const flushMetrics=(http:HttpTestingController)=>http.expectOne(request=>request.url===`/api/v1/workspaces/${workspaceId}/analytics/opportunities`).flush(crmMetrics);

  it('loads the active workspace, offers honest empty state and does not query PNCP directly', async () => {
    TestBed.configureTestingModule({imports:[OpportunitiesPage],providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:BusinessWorkspace,useValue:{load:async()=>undefined,activeWorkspace:()=>({id:workspaceId,type:'PERSONAL'})}}]});
    const fixture=TestBed.createComponent(OpportunitiesPage);const http=TestBed.inject(HttpTestingController);
    fixture.detectChanges();await fixture.whenStable();
    http.expectOne(request=>request.url===`/api/v1/workspaces/${workspaceId}/opportunities/kanban`).flush({columns:[
      {stage:'IDENTIFIED',items:[],total:0},{stage:'ANALYSIS',items:[],total:0},{stage:'PREPARATION',items:[],total:0},
      {stage:'PROPOSAL_SENT',items:[],total:0},{stage:'IN_DISPUTE',items:[],total:0},{stage:'WAITING_RESULT',items:[],total:0},
      {stage:'WON',items:[],total:0},{stage:'LOST',items:[],total:0},{stage:'DISCARDED',items:[],total:0}],total:0,truncated:false});
    http.expectOne(`/api/v1/workspaces/${workspaceId}/opportunities/assignees`).flush([]);flushMetrics(http);
    await fixture.whenStable();fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Nenhuma oportunidade encontrada');
    expect(fixture.nativeElement.textContent).toContain('Identificada');
    http.expectNone(request=>request.url.includes('pncp.gov.br'));
    http.verify();
  });

  it('keeps the opportunities route lazy loaded', async () => {
    const {workspaceRoutes}=await import('../workspace-routes');
    const child=workspaceRoutes[0]?.children?.find(route=>route.path==='oportunidades');
    expect(child?.loadComponent).toBeDefined();
    expect(child?.component).toBeUndefined();
  });

  it('shows CRM indicators separately from simulations and exposes the metrics tab', async () => {
    TestBed.configureTestingModule({imports:[OpportunitiesPage],providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:BusinessWorkspace,useValue:{load:async()=>undefined,activeWorkspace:()=>({id:workspaceId,type:'PERSONAL'})}}]});
    const fixture=TestBed.createComponent(OpportunitiesPage);const http=TestBed.inject(HttpTestingController);
    fixture.detectChanges();await fixture.whenStable();
    http.expectOne(request=>request.url.endsWith('/opportunities/kanban')).flush({columns:[],total:0,truncated:false});
    http.expectOne(request=>request.url.endsWith('/opportunities/assignees')).flush([]);
    flushMetrics(http);await fixture.whenStable();fixture.detectChanges();
    const buttons=fixture.nativeElement.querySelectorAll('.crm-tabs button') as NodeListOf<HTMLButtonElement>;
    expect([...buttons].map(button=>button.textContent?.trim())).toEqual(['Funil','Lista','Análise de métricas']);
    expect(fixture.nativeElement.textContent).toContain('Oportunidades ativas');
    expect(fixture.nativeElement.textContent).toContain('Taxa de sucesso');
    buttons[2].click();fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Desempenho das oportunidades');
    expect(fixture.nativeElement.textContent).toContain('Gerar relatório');
    http.verify();
  });

  it('persists CDK drop changes and reloads the server position when a move fails', async () => {
    TestBed.configureTestingModule({imports:[OpportunitiesPage],providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:BusinessWorkspace,useValue:{load:async()=>undefined,activeWorkspace:()=>({id:workspaceId,type:'PERSONAL'})}}]});
    const fixture=TestBed.createComponent(OpportunitiesPage);const http=TestBed.inject(HttpTestingController);
    fixture.detectChanges();await fixture.whenStable();
    const item={id:'opportunity-drag-fixture',source:'MANUAL',title:'Drag handler fixture',contractingAuthority:'',estimatedValue:null,
      estimatedValueSource:'INTERNAL',proposedValue:null,proposalDeadline:null,responsibleUserId:null,responsibleName:null,priority:'MEDIUM',labels:[],
      stage:'IDENTIFIED',position:0,simulated:false,archived:false,version:0,createdAt:'2026-01-01T00:00:00Z',updatedAt:'2026-01-01T00:00:00Z'};
    const stages=['IDENTIFIED','ANALYSIS','PREPARATION','PROPOSAL_SENT','IN_DISPUTE','WAITING_RESULT','WON','LOST','DISCARDED'];
    const board=(stage:string,version:number)=>({columns:stages.map(value=>({stage:value,items:value===stage?[{...item,stage,version}]:[],total:value===stage?1:0})),total:1,truncated:false});
    http.expectOne(request=>request.url.startsWith(`/api/v1/workspaces/${workspaceId}/opportunities/kanban`)).flush(board('IDENTIFIED',0));
    http.expectOne(`/api/v1/workspaces/${workspaceId}/opportunities/assignees`).flush([]);flushMetrics(http);await fixture.whenStable();
    const page=fixture.componentInstance as unknown as {board:()=>ReturnType<typeof board>;drop:(event:unknown,target:string)=>Promise<void>;error:()=>string};
    const first=page.board()!.columns.find(column=>column.stage==='IDENTIFIED')!.items;
    const analysis=page.board()!.columns.find(column=>column.stage==='ANALYSIS')!.items;
    const moved=page.drop({previousContainer:{data:first},container:{data:analysis},previousIndex:0,currentIndex:0},'ANALYSIS');
    const moveRequest=http.expectOne(request=>request.method==='PATCH'&&request.url.endsWith(`/${item.id}/stage`));
    expect(moveRequest.request.body).toMatchObject({stage:'ANALYSIS',position:0,version:0});
    moveRequest.flush({summary:{...item,stage:'ANALYSIS',version:1}});
    await fixture.whenStable();
    http.expectOne(request=>request.url.startsWith(`/api/v1/workspaces/${workspaceId}/opportunities/kanban`)).flush(board('ANALYSIS',1));
    await moved;
    expect(page.board()!.columns.find(column=>column.stage==='ANALYSIS')!.items[0].id).toBe(item.id);

    const analysisItems=page.board()!.columns.find(column=>column.stage==='ANALYSIS')!.items;
    const preparation=page.board()!.columns.find(column=>column.stage==='PREPARATION')!.items;
    const rejected=page.drop({previousContainer:{data:analysisItems},container:{data:preparation},previousIndex:0,currentIndex:0},'PREPARATION');
    http.expectOne(request=>request.method==='PATCH'&&request.url.endsWith(`/${item.id}/stage`)).flush({title:'Transition is invalid.'},{status:400,statusText:'Bad Request'});
    await fixture.whenStable();
    http.expectOne(request=>request.url.startsWith(`/api/v1/workspaces/${workspaceId}/opportunities/kanban`)).flush(board('ANALYSIS',1));
    await rejected;
    expect(page.board()!.columns.find(column=>column.stage==='ANALYSIS')!.items[0].id).toBe(item.id);
    expect(page.board()!.columns.find(column=>column.stage==='PREPARATION')!.items).toHaveLength(0);
    expect(page.error()).toContain('posição anterior foi restaurada');
    http.verify();
  });

  it('saves number-valued monetary drafts without leaving the form busy', async () => {
    TestBed.configureTestingModule({imports:[OpportunitiesPage],providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:BusinessWorkspace,useValue:{load:async()=>undefined,activeWorkspace:()=>({id:workspaceId,type:'PERSONAL'})}}]});
    const fixture=TestBed.createComponent(OpportunitiesPage);const http=TestBed.inject(HttpTestingController);
    vi.spyOn(TestBed.inject(Router),'navigateByUrl').mockResolvedValue(true);
    fixture.detectChanges();await fixture.whenStable();
    http.expectOne(request=>request.url.startsWith(`/api/v1/workspaces/${workspaceId}/opportunities/kanban`)).flush({columns:[],total:0,truncated:false});
    http.expectOne(`/api/v1/workspaces/${workspaceId}/opportunities/assignees`).flush([]);flushMetrics(http);
    await fixture.whenStable();fixture.detectChanges();
    fixture.nativeElement.querySelector('.page-heading button').click();
    fixture.detectChanges();
    const set=(name:string,value:string)=>{const input=fixture.nativeElement.querySelector(`[name="${name}"]`) as HTMLInputElement;input.value=value;input.dispatchEvent(new Event('input',{bubbles:true}));};
    set('title','Opportunity with decimal inputs');set('estimatedValue','12500.50');set('proposedValue','11999.90');
    const component=fixture.componentInstance as unknown as {draft:{estimatedValue:string|number;proposedValue:string|number}};
    component.draft.estimatedValue=12500.5;component.draft.proposedValue=11999.9;
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('.opportunity-form') as HTMLFormElement).dispatchEvent(new Event('submit',{bubbles:true,cancelable:true}));
    fixture.detectChanges();
    const request=http.expectOne(request=>request.method==='POST'&&request.url===`/api/v1/workspaces/${workspaceId}/opportunities`);
    expect(request.request.body.fields.estimatedValue).toBe(12500.5);
    expect(request.request.body.fields.proposedValue).toBe(11999.9);
    const id='opportunity-created-fixture';const view={summary:{id,title:'Opportunity with decimal inputs'},workspaceId,description:'',notes:'',sourceProcurementId:null,sourceMonitoringMatchId:null,sourceSimulationId:null,sourceItemKey:null,sourceControlNumber:null,sourceUrl:null};
    request.flush(view);
    await fixture.whenStable();
    http.expectOne(request=>request.url.startsWith(`/api/v1/workspaces/${workspaceId}/opportunities/kanban`)).flush({columns:[],total:1,truncated:false});
    await fixture.whenStable();fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Oportunidade criada.');
    expect(fixture.nativeElement.querySelector('.opportunity-form')).toBeNull();
    http.verify();
  });
});
