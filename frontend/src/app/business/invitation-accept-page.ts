import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { AuthSession } from '../auth/auth-session';
import { BusinessWorkspace } from './business-workspace';

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-invitation-accept-page', imports: [MatButtonModule, MatFormFieldModule, MatInputModule, ReactiveFormsModule, RouterLink],
  template: `<main class="invite"><a routerLink="/entrar" class="brand">LicitaHub</a><section><p class="eyebrow">CONVITE EMPRESARIAL</p><h1>{{title()}}</h1><p>{{message()}}</p>@if(error()){<p role="alert" class="error">{{error()}}</p>}
    @if(!signedIn()){<a mat-flat-button routerLink="/entrar">Entrar para continuar</a>}@else if(!token() && !done()){<mat-form-field appearance="outline"><mat-label>Link ou código do convite</mat-label><input matInput [formControl]="manualToken" autocomplete="off" aria-describedby="invite-hint"></mat-form-field><p id="invite-hint" class="hint">Cole o link recebido por e-mail ou o código após o caractere #.</p><button mat-flat-button type="button" [disabled]="busy()" (click)="loadManualToken()">Revisar convite</button>}@else if(token() && !done()){<button mat-flat-button type="button" [disabled]="busy()" (click)="accept()">{{busy()?'Verificando…':'Aceitar convite'}}</button>}@else if(done()){<a mat-flat-button routerLink="/dashboard">Acessar empresa</a>}</section></main>`,
  styles: `:host{display:block}.invite{max-width:600px;margin:8vh auto;padding:24px}.brand{font-size:20px;font-weight:750;color:var(--lh-a);text-decoration:none}section{margin-top:70px;padding:clamp(24px,6vw,48px);border:1px solid var(--lh-b);border-radius:16px;background:var(--lh-s)}.eyebrow{color:var(--lh-a);font-size:11px;font-weight:750;letter-spacing:.12em}h1{color:var(--lh-t);font-size:clamp(27px,5vw,36px)}p{color:var(--lh-m);line-height:1.6}.error{color:var(--lh-err)}`,
})
export class InvitationAcceptPage {
  private readonly workspace = inject(BusinessWorkspace);
  private readonly session = inject(AuthSession);
  private readonly router = inject(Router);
  protected readonly token = signal('');
  protected readonly busy = signal(false);
  protected readonly done = signal(false);
  protected readonly error = signal('');
  protected readonly signedIn = signal(!!this.session.accessToken());
  protected readonly manualToken = new FormControl('', { nonNullable: true });
  protected readonly title = signal('Revise o convite recebido');
  protected readonly message = signal('A aceitação só ocorre após entrar na conta cujo e-mail recebeu o convite.');
  constructor() {
    const token = this.router.parseUrl(this.router.url).fragment || '';
    if (/^[A-Za-z0-9_-]{43}$/.test(token)) { this.token.set(token); this.workspace.setPendingInvitationToken(token); }
    if (location.hash) history.replaceState(history.state, '', location.pathname + location.search);
    void this.session.restore().then((ok) => this.signedIn.set(ok));
  }
  protected async accept(): Promise<void> {
    if (this.busy() || !this.token()) return;
    this.busy.set(true); this.error.set('');
    try {
      const result = await this.workspace.acceptInvitation(this.token());
      this.done.set(true); this.title.set('Convite aceito'); this.message.set(`Você agora faz parte de ${result.legalName}.`);
      await this.router.navigateByUrl('/dashboard');
    } catch { this.error.set('O convite pode ter expirado, sido cancelado ou pertencer a outro endereço de e-mail.'); }
    finally { this.busy.set(false); }
  }

  protected loadManualToken(): void {
    const value = this.manualToken.value.trim();
    let candidate = value;
    try { if (value.includes('#')) candidate = new URL(value, location.origin).hash.slice(1); } catch { /* Validate below. */ }
    if (!/^[A-Za-z0-9_-]{43}$/.test(candidate)) { this.error.set('Informe um link ou código de convite válido.'); return; }
    this.error.set(''); this.token.set(candidate); this.workspace.setPendingInvitationToken(candidate);
  }
}
