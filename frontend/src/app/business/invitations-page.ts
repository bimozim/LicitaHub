import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { BusinessInvitation, BusinessWorkspace } from './business-workspace';

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-invitations-page',
  imports: [ReactiveFormsModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule, DatePipe],
  template: `<section class="page"><p class="eyebrow">ADMINISTRAÇÃO</p><h1>Convites</h1><p class="intro">Convide colaboradores para a empresa ativa. O convite expira em sete dias.</p>
    @if(canManage()){<form class="invite-form" [formGroup]="form" (ngSubmit)="invite()"><mat-form-field appearance="outline"><mat-label>E-mail do colaborador</mat-label><input matInput type="email" formControlName="email"></mat-form-field><mat-form-field appearance="outline"><mat-label>Papel</mat-label><mat-select formControlName="role"><mat-option value="MANAGER">Gestor</mat-option><mat-option value="ANALYST">Analista</mat-option><mat-option value="VIEWER">Consulta</mat-option>@if(isOwner()){<mat-option value="ADMIN">Administrador</mat-option>}</mat-select></mat-form-field><button mat-flat-button type="submit" [disabled]="busy()">{{busy()?'Enviando…':'Enviar convite'}}</button></form>}
    @if(error()){<p class="error" role="alert">{{error()}}</p>}@if(success()){<p class="success" role="status">{{success()}}</p>}
    @if(loading()){<p role="status">Carregando convites…</p>}@else if(!items().length){<div class="empty">Ainda não há convites registrados.</div>}@else{<div class="table-wrap"><table><thead><tr><th>Destinatário</th><th>Papel</th><th>Situação</th><th>Validade</th><th>Ações</th></tr></thead><tbody>@for(item of items();track item.id){<tr><td>{{item.email}}</td><td>{{roleName(item.role)}}</td><td>{{item.status}}</td><td>{{item.expiresAt|date:'short'}}</td><td>@if(item.status==='PENDING'&&canManage()){<button mat-button type="button" [disabled]="busyInvitationId()===item.id||resendSeconds(item)>0" (click)="resend(item)">{{busyInvitationId()===item.id?'Enviando…':resendSeconds(item)>0?'Reenviar ('+resendSeconds(item)+'s)':'Reenviar'}}</button><button mat-button type="button" [disabled]="busyInvitationId()===item.id" (click)="cancel(item)">Cancelar</button>}</td></tr>}</tbody></table></div>}</section>`,
  styles: `.page{max-width:1100px;margin:auto}.eyebrow{color:var(--lh-a);font-size:11px;font-weight:750;letter-spacing:.13em}h1{margin:0;color:var(--lh-t);font-size:32px}.intro{color:var(--lh-m)}.invite-form{display:flex;flex-wrap:wrap;align-items:center;gap:12px;padding:20px;background:var(--lh-s);border:1px solid var(--lh-b);border-radius:12px;margin:22px 0}.invite-form mat-form-field{flex:1;min-width:220px}.table-wrap{overflow:auto;background:var(--lh-s);border:1px solid var(--lh-b);border-radius:12px}table{width:100%;border-collapse:collapse}th,td{text-align:left;padding:13px;border-bottom:1px solid var(--lh-b);font-size:13px}th{color:var(--lh-m)}.empty{padding:28px;border:1px dashed var(--lh-b);border-radius:12px;color:var(--lh-m)}.error{color:var(--lh-err)}.success{color:var(--lh-ok)}`,
})
export class InvitationsPage {
  private readonly workspace = inject(BusinessWorkspace);
  private readonly fb = inject(FormBuilder).nonNullable;
  protected readonly items = signal<BusinessInvitation[]>([]);
  protected readonly loading = signal(true);
  protected readonly busy = signal(false);
  protected readonly busyInvitationId = signal('');
  protected readonly now = signal(Date.now());
  protected readonly error = signal('');
  protected readonly success = signal('');
  protected readonly canManage = signal(['OWNER', 'ADMIN'].includes(this.workspace.activeMembership()?.role ?? ''));
  protected readonly isOwner = signal(this.workspace.activeMembership()?.role === 'OWNER');
  protected readonly form = this.fb.group({ email: ['', [Validators.required, Validators.email]], role: ['VIEWER', Validators.required] });

  constructor() {
    const timer = window.setInterval(() => this.now.set(Date.now()), 500);
    inject(DestroyRef).onDestroy(() => window.clearInterval(timer));
    void this.load();
  }

  private async load() {
    try { this.items.set(await this.workspace.invitations()); }
    catch { this.error.set('Não foi possível consultar convites.'); }
    finally { this.loading.set(false); }
  }

  protected async invite() {
    if (this.busy() || this.form.invalid) return;
    this.busy.set(true); this.error.set('');
    try {
      await this.workspace.invite(this.form.controls.email.value, this.form.controls.role.value);
      this.success.set('Convite registrado para processamento. O envio ocorre em segundo plano.');
      this.form.controls.email.reset(''); await this.load();
    } catch { this.error.set('Não foi possível criar o convite. Verifique o endereço, o papel e tente novamente.'); }
    finally { this.busy.set(false); }
  }

  protected resendSeconds(item: BusinessInvitation) {
    return Math.max(0, 60 - Math.floor((this.now() - new Date(item.lastSentAt).getTime()) / 1000));
  }

  protected async resend(item: BusinessInvitation) {
    if (this.busyInvitationId() || this.resendSeconds(item) > 0) return;
    this.busyInvitationId.set(item.id); this.error.set('');
    try { await this.workspace.resendInvitation(item.id); this.success.set('Reenvio registrado para processamento.'); await this.load(); }
    catch { this.error.set('O reenvio não está disponível agora. O servidor limita os reenvios a um por minuto.'); }
    finally { this.busyInvitationId.set(''); }
  }

  protected async cancel(item: BusinessInvitation) {
    if (this.busyInvitationId() || !window.confirm(`Cancelar o convite enviado para ${item.email}?`)) return;
    this.busyInvitationId.set(item.id); this.error.set('');
    try { await this.workspace.cancelInvitation(item.id); this.success.set('Convite cancelado.'); await this.load(); }
    catch { this.error.set('Não foi possível cancelar o convite.'); }
    finally { this.busyInvitationId.set(''); }
  }

  protected roleName(role: string) {
    return ({ ADMIN: 'Administrador', MANAGER: 'Gestor', ANALYST: 'Analista', VIEWER: 'Consulta' } as Record<string, string>)[role] ?? role;
  }
}
