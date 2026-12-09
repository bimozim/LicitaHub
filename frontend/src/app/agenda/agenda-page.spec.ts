import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { BusinessWorkspace } from '../business/business-workspace';
import { AgendaPage } from './agenda-page';

describe('AgendaPage',()=>{
  const workspaceId='agenda-personal-fixture';
  function setup(){
    TestBed.configureTestingModule({imports:[AgendaPage],providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:BusinessWorkspace,useValue:{load:async()=>undefined,activeWorkspace:()=>({id:workspaceId,type:'PERSONAL',name:'Espaço pessoal',cnpj:null})}}]});
    const fixture=TestBed.createComponent(AgendaPage);const http=TestBed.inject(HttpTestingController);fixture.detectChanges();return{fixture,http};
  }
  function flushInitial(http:HttpTestingController){
    http.expectOne(request=>request.url===`/api/v1/workspaces/${workspaceId}/agenda/tasks`).flush({items:[],total:0,page:0,size:100});
    http.expectOne(request=>request.url===`/api/v1/workspaces/${workspaceId}/agenda/events`).flush({items:[],from:'2026-12-01',to:'2027-01-11',timeZone:'America/Campo_Grande',truncated:false});
    http.expectOne(`/api/v1/workspaces/${workspaceId}/agenda/assignees`).flush([{id:'user-fixture',email:'owner@example.test'}]);
  }
  it('loads an isolated personal workspace and keeps the route lazy loaded',async()=>{
    const {fixture,http}=setup();await fixture.whenStable();flushInitial(http);await fixture.whenStable();fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Agenda e tarefas');
    expect(fixture.nativeElement.textContent).toContain('Nenhuma tarefa cadastrada');
    const {workspaceRoutes}=await import('../workspace-routes');
    expect(workspaceRoutes[0]?.children?.find(route=>route.path==='agenda')?.loadComponent).toBeDefined();http.verify();
  });
  it('normalizes empty civil date and source fields before sending a new task',async()=>{
    const {fixture,http}=setup();await fixture.whenStable();flushInitial(http);await fixture.whenStable();
    const page=fixture.componentInstance as unknown as {form:Record<string,unknown>;submit():Promise<void>;showForm:()=>boolean;error:()=>string};
    page.form={title:'Tarefa de teste',description:'',category:'GENERAL',responsibleUserId:'',priority:'MEDIUM',startsOn:'',dueOn:'',dueTime:'',status:'PENDING',labelsText:'',notes:'',sourceModule:'',sourceRecordId:'',recurrence:'NONE',recurrenceUntil:'',reminderMinutes:null,notifyEmail:false,subtasks:[]};
    const saving=page.submit();const request=http.expectOne(`/api/v1/workspaces/${workspaceId}/agenda/tasks`);
    expect(request.request.body).toMatchObject({title:'Tarefa de teste',startsOn:null,dueOn:null,dueTime:null,sourceModule:null,sourceRecordId:null,labels:[],recurrence:'NONE'});
    request.flush({id:'task-fixture',title:'Tarefa de teste'});await Promise.resolve();
    http.expectOne(request=>request.url===`/api/v1/workspaces/${workspaceId}/agenda/tasks`).flush({items:[],total:1,page:0,size:100});
    http.expectOne(request=>request.url===`/api/v1/workspaces/${workspaceId}/agenda/events`).flush({items:[],from:'2026-12-01',to:'2027-01-11',timeZone:'America/Campo_Grande',truncated:false});
    http.expectOne(`/api/v1/workspaces/${workspaceId}/agenda/assignees`).flush([]);
    await saving;expect(page.error()).toBe('');http.verify();
  });
  it('renders accessible checklist inputs after adding a subtask',async()=>{
    const {fixture,http}=setup();await fixture.whenStable();flushInitial(http);await fixture.whenStable();
    const page=fixture.componentInstance as unknown as {create():void;addSubtask():void};page.create();page.addSubtask();fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('input[aria-label="Título da subtarefa"]')?.getAttribute('name')).toBe('subTitle0');
    http.verify();
  });
});
