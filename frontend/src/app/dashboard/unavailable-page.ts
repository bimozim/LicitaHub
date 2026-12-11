import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';

const FEATURES: Record<string, string> = {
  licitacoes: 'Licitações', oportunidades: 'Oportunidades', documentos: 'Documentos',
  propostas: 'Propostas', contratos: 'Contratos', relatorios: 'Relatórios',
};

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-unavailable-page',
  imports: [MatButtonModule, RouterLink],
  template: `
    <section class="unavailable" aria-labelledby="feature-title">
      <p class="eyebrow">MÓDULO EM PREPARAÇÃO</p>
      <h1 id="feature-title">{{ title }}</h1>
      <p>Este módulo ainda não está disponível. Nenhum dado ou operação foi simulado.</p>
      <a mat-flat-button routerLink="/dashboard">Voltar ao dashboard</a>
    </section>
  `,
  styles: `
    .unavailable { max-width: 700px; margin: clamp(25px, 8vh, 90px) auto; padding: clamp(24px, 5vw, 48px); border: 1px solid var(--lh-b); border-radius: 14px; background: var(--lh-s); }
    .eyebrow { color: var(--lh-a); font-size: 10px; font-weight: 750; letter-spacing: .13em; }
    h1 { margin: 8px 0; color: var(--lh-t); }
    p:not(.eyebrow) { color: var(--lh-m); line-height: 1.65; }
    a { margin-top: 12px; }
  `,
})
export class UnavailablePage {
  private readonly route = inject(ActivatedRoute);
  protected readonly title = FEATURES[this.route.snapshot.paramMap.get('feature') ?? ''] ?? 'Módulo';
}
