import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { Router, RouterLink } from '@angular/router';

import { AuthSession, SessionView } from './auth-session';

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [DatePipe, MatButtonModule, RouterLink],
  template: `
    <section class="sessions" aria-labelledby="sessions-title">
      <h2 id="sessions-title">Sessões da conta</h2>
      <p>Revogue acessos que você não reconhece.</p>
      <nav aria-label="Segurança da conta">
        <a mat-stroked-button routerLink="/alterar-senha">Alterar senha</a>
        <button mat-flat-button [disabled]="busy()" (click)="logout()">Sair</button>
      </nav>
      @if (busy()) { <p role="status">Aguarde…</p> }
      @if (error()) {
        <p role="alert">{{ error() }}</p>
        <button mat-button [disabled]="busy()" (click)="load()">Tentar novamente</button>
        <a mat-button routerLink="/entrar">Entrar</a>
      }
      @if (!busy() && !error() && !items().length) { <p>Nenhuma sessão ativa.</p> }
      <ul>
        @for (item of items(); track item.id) {
          <li>
            <div>
              <strong>{{ item.current ? 'Sessão atual' : 'Outra sessão' }}</strong>
              <div>Iniciada em {{ item.createdAt | date:'dd/MM/yyyy HH:mm' }}</div>
              <div>Último uso {{ item.lastUsedAt | date:'dd/MM/yyyy HH:mm' }}</div>
            </div>
            <button mat-stroked-button [disabled]="busy()" (click)="revoke(item)">Revogar</button>
          </li>
        }
      </ul>
    </section>
  `,
  styles: `
    .sessions { background: var(--lh-s); border: 1px solid var(--lh-b); border-radius: 1rem; max-width: 52rem; margin: 2rem auto; padding: clamp(1rem, 4vw, 3rem); }
    nav, li { display: flex; flex-wrap: wrap; gap: 1rem; }
    ul { padding: 0; }
    li { align-items: center; justify-content: space-between; list-style: none; padding: 1rem 0; border-bottom: 1px solid var(--lh-b); }
  `,
})
export class SessionsPage {
  private readonly session = inject(AuthSession);
  private readonly router = inject(Router);
  protected readonly items = signal<SessionView[]>([]);
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    await this.run(async () => this.items.set(await this.session.list()));
  }

  protected async logout(): Promise<void> {
    await this.run(async () => {
      await this.session.logout();
      await this.router.navigateByUrl('/entrar');
    });
  }

  protected async revoke(item: SessionView): Promise<void> {
    await this.run(async () => {
      await this.session.revoke(item.id, item.current);
      if (item.current) {
        await this.router.navigateByUrl('/entrar');
      } else {
        this.items.update((items) => items.filter((entry) => entry.id !== item.id));
      }
    });
  }

  private async run(operation: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      await operation();
    } catch {
      this.error.set('Não foi possível concluir a ação. Verifique sua conexão ou entre novamente.');
    } finally {
      this.busy.set(false);
    }
  }
}
