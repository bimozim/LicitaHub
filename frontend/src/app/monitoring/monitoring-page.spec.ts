import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { BusinessWorkspace } from '../business/business-workspace';
import { MonitoringPage } from './monitoring-page';

describe('MonitoringPage', () => {
  const workspaceId='personal-workspace-fixture';

  it('loads profiles and compatible matches inside the active workspace and has an honest empty state', async () => {
    TestBed.configureTestingModule({imports:[MonitoringPage],providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:BusinessWorkspace,useValue:{load:async()=>undefined,activeWorkspace:()=>({id:workspaceId})}}]});
    const fixture=TestBed.createComponent(MonitoringPage); const http=TestBed.inject(HttpTestingController);
    fixture.detectChanges(); await fixture.whenStable();
    http.expectOne(`/api/v1/workspaces/${workspaceId}/monitoring/profiles`).flush([]);
    await fixture.whenStable();
    http.expectOne(request=>request.url===`/api/v1/workspaces/${workspaceId}/monitoring/matches`&&request.params.get('page')==='0').flush({items:[],total:0,page:0,size:12});
    await new Promise(resolve=>setTimeout(resolve,0)); fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Comece criando um perfil');
    expect(fixture.nativeElement.textContent).toContain('Nenhuma correspondência nesta página');
    expect(fixture.nativeElement.textContent).not.toContain('Edital fictício');
    http.verify();
  });

  it('does not call the PNCP directly from profile/result navigation', async () => {
    TestBed.configureTestingModule({imports:[MonitoringPage],providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:BusinessWorkspace,useValue:{load:async()=>undefined,activeWorkspace:()=>({id:workspaceId})}}]});
    const fixture=TestBed.createComponent(MonitoringPage);const http=TestBed.inject(HttpTestingController);fixture.detectChanges();
    await fixture.whenStable();
    http.expectOne(`/api/v1/workspaces/${workspaceId}/monitoring/profiles`).flush([]);
    await fixture.whenStable();
    http.expectOne(request=>request.url===`/api/v1/workspaces/${workspaceId}/monitoring/matches`&&request.params.get('size')==='12').flush({items:[],total:0,page:0,size:12});
    await fixture.whenStable();http.expectNone(request=>request.url.includes('pncp.gov.br'));http.verify();
  });

  it('distinguishes a failed results request from an empty catalog result', async () => {
    TestBed.configureTestingModule({imports:[MonitoringPage],providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:BusinessWorkspace,useValue:{load:async()=>undefined,activeWorkspace:()=>({id:workspaceId})}}]});
    const fixture=TestBed.createComponent(MonitoringPage);const http=TestBed.inject(HttpTestingController);fixture.detectChanges();
    await fixture.whenStable();http.expectOne(`/api/v1/workspaces/${workspaceId}/monitoring/profiles`).flush([]);
    await fixture.whenStable();http.expectOne(request=>request.url.endsWith('/monitoring/matches')).flush({}, {status:503,statusText:'Unavailable'});
    await fixture.whenStable();fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Não foi possível carregar as correspondências');
    expect(fixture.nativeElement.textContent).not.toContain('Nenhuma correspondência nesta página');
    http.verify();
  });

  it('shows compatibility reasons without requesting PNCP details until explicitly requested', async () => {
    TestBed.configureTestingModule({imports:[MonitoringPage],providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:BusinessWorkspace,useValue:{load:async()=>undefined,activeWorkspace:()=>({id:workspaceId})}}]});
    const fixture=TestBed.createComponent(MonitoringPage);const http=TestBed.inject(HttpTestingController);fixture.detectChanges();
    await fixture.whenStable();http.expectOne(`/api/v1/workspaces/${workspaceId}/monitoring/profiles`).flush([]);
    await fixture.whenStable();
    http.expectOne(request=>request.url.endsWith('/monitoring/matches')).flush({items:[{
      id:'match-fixture',profileId:'profile-fixture',profileName:'Software',procurementId:'procurement-fixture',score:100,
      reasons:[{criterion:'Palavras-chave',outcome:'MATCH',explanation:'Todos os termos obrigatórios foram encontrados.',points:100}],
      state:'NEW',evaluatedAt:new Date().toISOString(),procurement:{id:'procurement-fixture',controlNumber:'fixture',purchaseNumber:null,
        modalityId:6,modality:'Modalidade de teste',object:'Fixture de software',organization:null,municipality:null,uf:null,
        estimatedTotal:null,proposalCloseAt:null,sourceUrl:null}},],total:1,page:0,size:12});
    await fixture.whenStable();fixture.detectChanges();
    const explain=[...fixture.nativeElement.querySelectorAll('button')].find((button:HTMLButtonElement)=>button.textContent.includes('Ver detalhes e pontuação')) as HTMLButtonElement;
    explain.click();fixture.detectChanges();await fixture.whenStable();
    expect(fixture.nativeElement.textContent).toContain('Todos os termos obrigatórios foram encontrados');
    http.expectNone('/api/v1/procurements/procurement-fixture');
    const load=[...fixture.nativeElement.querySelectorAll('button')].find((button:HTMLButtonElement)=>button.textContent.includes('Consultar itens e documentos públicos')) as HTMLButtonElement;
    load.click();
    http.expectOne('/api/v1/procurements/procurement-fixture').flush({items:[],documents:[],stale:true});
    await fixture.whenStable();http.verify();
  });
});
