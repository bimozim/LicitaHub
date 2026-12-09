import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { BusinessWorkspace } from '../business/business-workspace';
import { ContractsPage } from './contracts-page';

describe('ContractsPage', () => {
  const workspaceId='contracts-workspace-fixture';

  it('loads a personal workspace, shows an honest empty state and keeps the route lazy', async () => {
    TestBed.configureTestingModule({imports:[ContractsPage],providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:BusinessWorkspace,useValue:{load:async()=>undefined,activeWorkspace:()=>({id:workspaceId,type:'PERSONAL',name:'Espaço pessoal',cnpj:null})}}]});
    const fixture=TestBed.createComponent(ContractsPage);const http=TestBed.inject(HttpTestingController);
    fixture.detectChanges();await fixture.whenStable();
    const base=`/api/v1/workspaces/${workspaceId}/contracts`;
    http.expectOne(request=>request.url===base&&request.params.get('page')==='0').flush({items:[],total:0,page:0,size:20,active:0,overdue:0,archived:0});
    http.expectOne(request=>request.url===`/api/v1/workspaces/${workspaceId}/documents`&&request.params.get('size')==='100').flush({items:[],total:0});
    http.expectOne(`${base}/alert-settings`).flush({days:[30,15,7,1],notifyEmail:false});
    await fixture.whenStable();fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Nenhum contrato encontrado');
    expect(fixture.nativeElement.textContent).toContain('não envia operações a plataformas governamentais');
    const {workspaceRoutes}=await import('../workspace-routes');
    expect(workspaceRoutes[0]?.children?.find(route=>route.path==='contratos')?.loadComponent).toBeDefined();
    http.verify();
  });

  it('sends delivery quantities from the selected contract and refreshes its details', async () => {
    TestBed.configureTestingModule({imports:[ContractsPage],providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:BusinessWorkspace,useValue:{load:async()=>undefined,activeWorkspace:()=>({id:workspaceId,type:'PERSONAL',name:'Espaço pessoal',cnpj:null})}}]});
    const fixture=TestBed.createComponent(ContractsPage);const http=TestBed.inject(HttpTestingController);
    fixture.detectChanges();await fixture.whenStable();
    const base=`/api/v1/workspaces/${workspaceId}/contracts`;
    http.expectOne(request=>request.url===base).flush({items:[],total:0,page:0,size:20,active:0,overdue:0,archived:0});
    http.expectOne(request=>request.url===`/api/v1/workspaces/${workspaceId}/documents`).flush({items:[],total:0});
    http.expectOne(`${base}/alert-settings`).flush({days:[30,15,7,1],notifyEmail:false});
    await fixture.whenStable();
    const contractId='contract-fixture';
    const detail={summary:{id:contractId,number:'QA-1',source:'MANUAL',status:'FORMALIZING',simulated:true,archived:false,
      contractorName:'Contratada fixture',contractingAuthority:'',objectDescription:'Contrato fixture',startsOn:null,endsOn:null,
      originalAmount:100,currentAmount:100,executedAmount:0,invoiced:0,received:0,version:1},workspaceId,items:[],deliveries:[],
      financialEntries:[],amendments:[],obligations:[],documents:[]};
    const page=fixture.componentInstance as unknown as {selected:{set(value:unknown):void};delivery:Record<string,unknown>;saveDelivery():Promise<void>;error:()=>string};
    page.selected.set(detail);page.delivery={itemId:'',description:'Entrega parcial',unit:'caixa',plannedQuantity:10,executedQuantity:3,
      dueOn:'',completedOn:'',responsibleUserId:'',observations:'fixture',version:0};
    const saving=page.saveDelivery();
    const request=http.expectOne(`${base}/${contractId}/deliveries`);
    expect(request.request.body).toMatchObject({itemId:null,description:'Entrega parcial',unit:'caixa',plannedQuantity:10,executedQuantity:3,version:0});
    request.flush({id:'delivery-fixture',itemId:null,description:'Entrega parcial',unit:'caixa',plannedQuantity:10,executedQuantity:3,
      executionPercent:30,status:'PARTIAL',version:0});
    await Promise.resolve();
    http.expectOne(`${base}/${contractId}`).flush(detail);
    http.expectOne(`${base}/${contractId}/history`).flush([]);
    await saving;
    expect(page.error()).toBe('');
    http.verify();
  });
});
