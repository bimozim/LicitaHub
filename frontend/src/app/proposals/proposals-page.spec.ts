import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { BusinessWorkspace } from '../business/business-workspace';
import { ProposalsPage } from './proposals-page';

describe('ProposalsPage', () => {
  const workspaceId='proposal-workspace-fixture';
  async function setup(){
    TestBed.configureTestingModule({imports:[ProposalsPage],providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:BusinessWorkspace,useValue:{load:async()=>undefined,activeWorkspace:()=>({id:workspaceId,type:'PERSONAL',name:'Espaço pessoal',cnpj:null})}}]});
    const fixture=TestBed.createComponent(ProposalsPage);const http=TestBed.inject(HttpTestingController);fixture.detectChanges();await fixture.whenStable();
    const base=`/api/v1/workspaces/${workspaceId}`;
    http.expectOne(request=>request.url===`${base}/proposals`&&request.params.get('page')==='0').flush({items:[],total:0,page:0,size:20,drafts:0,inReview:0,approved:0,archived:0});
    http.expectOne(request=>request.url===`${base}/documents`&&request.params.get('size')==='100').flush({items:[],total:0});
    await fixture.whenStable();fixture.detectChanges();return{fixture,http};
  }
  it('shows an honest empty state and keeps the proposal route lazy',async()=>{
    const{fixture,http}=await setup();expect(fixture.nativeElement.textContent).toContain('Nenhuma proposta encontrada');
    const {workspaceRoutes}=await import('../workspace-routes');
    expect(workspaceRoutes[0]?.children?.find(route=>route.path==='propostas')?.loadComponent).toBeDefined();http.verify();
  });
  it('shows preliminary values while clearly leaving authoritative calculations to the server',async()=>{
    const{fixture,http}=await setup();const page=fixture.componentInstance as unknown as {beginCreate():void;draft:{items:Array<Record<string,unknown>>;freight:number;operationalExpenses:number;estimatedTaxPercent:number};estimateRevenue():number;estimateProfit():number};
    page.beginCreate();page.draft.items=[{description:'Item',unit:'un',quantity:2,unitCost:4,unitPrice:10,discountPercent:10}];page.draft.freight=1;page.draft.operationalExpenses=1;page.draft.estimatedTaxPercent=10;
    expect(page.estimateRevenue()).toBe(18);expect(page.estimateProfit()).toBe(6.2);fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Estimativa preliminar');http.verify();
  });
});
