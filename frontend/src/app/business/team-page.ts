import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { BusinessMember, BusinessWorkspace } from './business-workspace';

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-team-page', imports: [ReactiveFormsModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule],
  template: `<section class="page"><p class="eyebrow">ADMINISTRAÇÃO</p><h1>Equipe</h1><p class="intro">Membros vinculados à empresa ativa.</p>
    <form class="filters" [formGroup]="filters" (ngSubmit)="search()">
      <mat-form-field appearance="outline"><mat-label>Pesquisar por e-mail</mat-label><input matInput formControlName="search"></mat-form-field>
      <mat-form-field appearance="outline"><mat-label>Papel</mat-label><mat-select formControlName="role"><mat-option value="">Todos</mat-option>@for(role of roles;track role){<mat-option [value]="role">{{roleName(role)}}</mat-option>}</mat-select></mat-form-field>
      <mat-form-field appearance="outline"><mat-label>Situação</mat-label><mat-select formControlName="state"><mat-option value="">Todas</mat-option><mat-option value="ACTIVE">Ativo</mat-option><mat-option value="INACTIVE">Inativo</mat-option></mat-select></mat-form-field>
      <button mat-stroked-button type="submit">Filtrar</button>
    </form>
    @if(error()){<p class="error" role="alert">{{error()}}</p>}@if(success()){<p class="success" role="status">{{success()}}</p>}
    @if(loading()){<p role="status">Carregando equipe…</p>}@else if(!members().length){<div class="empty">Nenhum membro corresponde aos filtros.</div>}@else{
      <div class="table-wrap"><table><thead><tr><th>E-mail</th><th>Papel</th><th>Situação</th>@if(canManage){<th>Ações</th>}</tr></thead><tbody>@for(member of members();track member.userId){<tr><td>{{member.email}}</td><td>{{roleName(member.role)}}</td><td>{{member.state==='ACTIVE'?'Ativo':'Inativo'}}</td>@if(canManage){<td class="actions">@if(member.role!=='OWNER'&&(isOwner||member.role!=='ADMIN')){<mat-form-field appearance="outline" class="role-select"><mat-label>Alterar papel</mat-label><mat-select [value]="member.role" (selectionChange)="changeRole(member,$event.value)"><mat-option value="MANAGER">Gestor</mat-option><mat-option value="ANALYST">Analista</mat-option><mat-option value="VIEWER">Consulta</mat-option>@if(isOwner){<mat-option value="ADMIN">Administrador</mat-option>}</mat-select></mat-form-field><button mat-button type="button" (click)="toggleState(member)">{{member.state==='ACTIVE'?'Desativar':'Reativar'}}</button><button mat-button type="button" (click)="remove(member)">Remover</button>}@if(isOwner&&member.state==='ACTIVE'&&member.role!=='OWNER'){<button mat-button type="button" (click)="transfer(member)">Transferir propriedade</button>}</td>}</tr>}</tbody></table></div><div class="pagination"><span class="count">{{total()}} membro(s)</span><span class="spacer"></span><button mat-button type="button" [disabled]="page()===0||loading()" (click)="previous()">Anterior</button><span>Página {{page()+1}} de {{pageCount()}}</span><button mat-button type="button" [disabled]="(page()+1)*pageSize>=total()||loading()" (click)="next()">Próxima</button></div>
    }</section>`,
  styles: `.page{max-width:1100px;margin:auto}.eyebrow{color:var(--lh-a);font-size:11px;font-weight:750;letter-spacing:.13em}h1{margin:0;color:var(--lh-t);font-size:32px}.intro{color:var(--lh-m)}.filters{display:flex;flex-wrap:wrap;align-items:center;gap:10px;margin:22px 0}.filters mat-form-field{min-width:170px;flex:1}.table-wrap{overflow:auto;background:var(--lh-s);border:1px solid var(--lh-b);border-radius:12px}table{width:100%;border-collapse:collapse}th,td{text-align:left;padding:13px;border-bottom:1px solid var(--lh-b);font-size:13px}th{color:var(--lh-m);font-weight:650}.role-select{width:145px;margin:8px 0}.actions{min-width:220px}.count{color:var(--lh-m)}.pagination{display:flex;align-items:center;gap:10px;margin-top:14px;color:var(--lh-m);font-size:13px}.spacer{flex:1}.empty{background:var(--lh-s);border:1px dashed var(--lh-b);border-radius:12px;padding:28px;color:var(--lh-m)}.error{color:var(--lh-err)}.success{color:var(--lh-ok)}`,
})
export class TeamPage {
  private readonly workspace=inject(BusinessWorkspace); private readonly fb=inject(FormBuilder).nonNullable;
  protected readonly members=signal<BusinessMember[]>([]); protected readonly total=signal(0); protected readonly loading=signal(true); protected readonly error=signal(''); protected readonly success=signal('');
  protected readonly page=signal(0); protected readonly pageSize=20; protected readonly pageCount=()=>Math.max(1,Math.ceil(this.total()/this.pageSize));
  protected readonly roles=['OWNER','ADMIN','MANAGER','ANALYST','VIEWER'];
  protected readonly canManage=['OWNER','ADMIN'].includes(this.workspace.activeMembership()?.role??'');
  protected readonly isOwner=this.workspace.activeMembership()?.role==='OWNER';
  protected readonly filters=this.fb.group({search:[''],role:[''],state:['ACTIVE']});
  constructor(){void this.load();}
  protected async search(){this.page.set(0);this.loading.set(true);await this.load();}
  protected async previous(){if(this.page()>0){this.page.update(value=>value-1);this.loading.set(true);await this.load();}}
  protected async next(){if((this.page()+1)*this.pageSize<this.total()){this.page.update(value=>value+1);this.loading.set(true);await this.load();}}
  private async load(){try{const f=this.filters.getRawValue();const result=await this.workspace.members({search:f.search,role:f.role,state:f.state,page:this.page(),pageSize:this.pageSize});this.members.set(result.items);this.total.set(result.total);}catch{this.error.set('Não foi possível consultar a equipe.');}finally{this.loading.set(false);}}
  protected roleName(role:string){return ({OWNER:'Proprietário',ADMIN:'Administrador',MANAGER:'Gestor',ANALYST:'Analista',VIEWER:'Consulta'} as Record<string,string>)[role]??role;}
  protected async changeRole(member:BusinessMember,role:string){if(role===member.role)return;try{await this.workspace.setRole(member.userId,role);this.success.set('Papel atualizado.');await this.load();}catch{this.error.set('Não foi possível alterar o papel.');}}
  protected async toggleState(member:BusinessMember){const active=member.state!=='ACTIVE';if(!window.confirm(`${active?'Reativar':'Desativar'} o vínculo de ${member.email}?`))return;try{await this.workspace.setMemberActive(member.userId,active);this.success.set('Situação atualizada.');await this.load();}catch{this.error.set('Não foi possível alterar a situação do vínculo.');}}
  protected async remove(member:BusinessMember){if(!window.confirm(`Remover ${member.email} desta empresa? A conta global e outros vínculos serão preservados.`))return;try{await this.workspace.removeMember(member.userId);this.success.set('Membro removido desta empresa.');await this.load();}catch{this.error.set('Não foi possível remover o membro.');}}
  protected async transfer(member:BusinessMember){if(!window.confirm(`Transferir a propriedade da empresa para ${member.email}?`))return;try{await this.workspace.transferOwnership(member.userId);this.success.set('Propriedade transferida.');await this.load();}catch{this.error.set('Não foi possível transferir a propriedade.');}}
}
