import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { BusinessWorkspace } from '../business/business-workspace';
import { ThemeMode, ThemePreference } from '../theme-preference';

const MODES: Array<{ id: ThemeMode; title: string; description: string }> = [
  { id: 'light', title: 'Claro', description: 'Mantém a interface clara.' },
  { id: 'dark', title: 'Escuro', description: 'Usa superfícies escuras e mantém o azul LicitaHub.' },
  { id: 'system', title: 'Automático', description: 'Acompanha o tema definido no dispositivo.' },
];

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-settings-page',
  imports: [MatButtonModule, RouterLink],
  template: `<section class="settings-page" aria-labelledby="settings-title">
    <header class="page-heading"><div><p class="eyebrow">CONTA E ESPAÇO</p><h1 id="settings-title">Configurações</h1>
      <p>Preferências da sua conta e atalhos para os controles disponíveis no LicitaHub.</p></div></header>

    <section class="settings-section" aria-labelledby="account-title"><div class="section-title"><span class="section-icon" aria-hidden="true">01</span><div><h2 id="account-title">Minha conta</h2><p>Identificação atualmente registrada.</p></div></div>
      @if(theme.profile();as profile){<dl class="profile-details"><div><dt>E-mail</dt><dd>{{profile.email}}</dd></div><div><dt>Situação</dt><dd>{{profile.state==='ACTIVE'?'Ativa':'Pendente'}}</dd></div></dl>}
      <p class="hint">Alteração de nome e e-mail ainda não está disponível na conta.</p>
    </section>

    <section class="settings-section" aria-labelledby="appearance-title"><div class="section-title"><span class="section-icon" aria-hidden="true">02</span><div><h2 id="appearance-title">Aparência</h2><p>A preferência fica salva neste navegador, separada por conta.</p></div></div>
      <fieldset class="theme-options"><legend class="visually-hidden">Tema da interface</legend>
        @for(mode of modes;track mode.id){<label class="theme-option" [class.selected]="theme.mode()===mode.id"><input type="radio" name="theme" [value]="mode.id" [checked]="theme.mode()===mode.id" (change)="chooseTheme(mode.id)"><span class="theme-preview" [class.dark-preview]="mode.id==='dark'" [class.system-preview]="mode.id==='system'" aria-hidden="true"><i></i><i></i><i></i></span><span><strong>{{mode.title}}</strong><small>{{mode.description}}</small></span></label>}
      </fieldset>
    </section>

    <section class="settings-section" aria-labelledby="notifications-title"><div class="section-title"><span class="section-icon" aria-hidden="true">03</span><div><h2 id="notifications-title">Notificações</h2><p>Preferências mantidas pelos próprios módulos.</p></div></div>
      <div class="link-list"><a mat-button routerLink="/monitoramento">Alertas de monitoramento</a><a mat-button routerLink="/documentos">Alertas de documentos</a><a mat-button routerLink="/contratos">Alertas de contratos</a><a mat-button routerLink="/agenda">Lembretes da agenda</a></div>
      <p class="hint">Notificações internas e e-mail seguem as opções já salvas em cada módulo.</p>
    </section>

    <section class="settings-section" aria-labelledby="security-title"><div class="section-title"><span class="section-icon" aria-hidden="true">04</span><div><h2 id="security-title">Segurança</h2><p>Controles disponíveis para a sessão e credenciais.</p></div></div>
      <div class="link-list"><a mat-stroked-button routerLink="/alterar-senha">Alterar senha</a><a mat-stroked-button routerLink="/sessoes">Consultar e encerrar sessões</a></div>
    </section>

    <section class="settings-section" aria-labelledby="preferences-title"><div class="section-title"><span class="section-icon" aria-hidden="true">05</span><div><h2 id="preferences-title">Preferências</h2><p>Idioma e calendário.</p></div></div>
      <dl class="profile-details"><div><dt>Idioma</dt><dd>Português (Brasil)</dd></div><div><dt>Fuso do calendário</dt><dd>{{calendarZone}}</dd></div></dl>
      <p class="hint">O idioma e o fuso são definidos pela aplicação. Preferências individuais desses itens ainda não estão disponíveis.</p>
    </section>

    <section class="settings-section" aria-labelledby="workspace-title"><div class="section-title"><span class="section-icon" aria-hidden="true">06</span><div><h2 id="workspace-title">Empresa e workspace</h2><p>O espaço atual: <strong>{{workspace.activeWorkspace()?.name||'Carregando…'}}</strong>.</p></div></div>
      @if(workspace.activeWorkspace()?.type==='BUSINESS'||workspace.activeWorkspace()?.type==='DEMO'){<div class="link-list"><a mat-button routerLink="/empresa">Dados da empresa</a><a mat-button routerLink="/equipe">Equipe</a><a mat-button routerLink="/papeis">Papéis e permissões</a></div>}
      @else{<a mat-stroked-button routerLink="/onboarding">Cadastrar ou acessar uma empresa</a>}
    </section>

    <section class="settings-section" aria-labelledby="privacy-title"><div class="section-title"><span class="section-icon" aria-hidden="true">07</span><div><h2 id="privacy-title">Privacidade</h2><p>As funções de privacidade disponíveis são apresentadas somente quando implementadas.</p></div></div>
      <p class="hint">Solicitações de exportação ou exclusão de dados pessoais ainda não podem ser iniciadas por esta tela.</p>
    </section>

    <section class="settings-section about" aria-labelledby="about-title"><div class="section-title"><span class="section-icon" aria-hidden="true">08</span><div><h2 id="about-title">Sobre o LicitaHub</h2><p>Plataforma de gestão e monitoramento de contratações públicas.</p></div></div>
      <dl class="profile-details"><div><dt>Versão</dt><dd>0.1.0</dd></div><div><dt>Suporte</dt><dd>Canal de suporte não configurado.</dd></div></dl>
    </section>
  </section>`,
  styles: `
    :host{display:block;color:var(--lh-t)}.settings-page{max-width:1040px;margin:0 auto}.page-heading{margin:0 0 24px}.eyebrow{margin:0 0 7px;color:var(--lh-a);font-size:11px;font-weight:750;letter-spacing:.14em}h1{margin:0;font-size:clamp(27px,3vw,36px);letter-spacing:-.025em}.page-heading p:not(.eyebrow),.section-title p{margin:7px 0 0;color:var(--lh-m);font-size:13px;line-height:1.5}.settings-section{margin:14px 0;padding:20px 22px;border:1px solid var(--lh-b);border-radius:var(--lh-radius-md);background:var(--lh-s)}.section-title{display:flex;align-items:center;gap:13px;margin-bottom:14px}.section-title h2{margin:0;font-size:17px}.section-icon{display:grid;place-items:center;width:34px;height:34px;border-radius:10px;background:color-mix(in srgb,var(--lh-p) 12%,var(--lh-s));color:var(--lh-p);font-size:11px;font-weight:800}.profile-details{display:flex;flex-wrap:wrap;gap:10px 36px;margin:10px 0}.profile-details div{min-width:180px}.profile-details dt{color:var(--lh-m);font-size:11px}.profile-details dd{margin:4px 0 0;overflow-wrap:anywhere;font-weight:650}.hint{margin:12px 0 0;color:var(--lh-m);font-size:12px;line-height:1.5}.theme-options{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px;margin:0;padding:0;border:0}.theme-option{display:flex;align-items:center;gap:12px;min-height:88px;padding:12px;border:1px solid var(--lh-b);border-radius:var(--lh-radius-sm);background:var(--lh-s);cursor:pointer}.theme-option.selected{border-color:var(--lh-p);box-shadow:0 0 0 1px var(--lh-p)}.theme-option input{width:18px;height:18px;accent-color:var(--lh-p);flex:0 0 auto}.theme-option strong,.theme-option small{display:block}.theme-option small{margin-top:4px;color:var(--lh-m);font-size:11px;line-height:1.4}.theme-preview{display:grid;gap:3px;width:34px;height:40px;padding:5px;border:1px solid #d5e0e7;border-radius:6px;background:#f8fafb;flex:0 0 auto}.theme-preview i{display:block;height:5px;border-radius:2px;background:#fff;border:1px solid #dfe7eb}.theme-preview i:first-child{background:#005cbb}.dark-preview{background:#0f172a;border-color:#334155}.dark-preview i{background:#1e293b;border-color:#334155}.dark-preview i:first-child{background:#60a5fa}.system-preview{background:linear-gradient(90deg,#f8fafb 50%,#0f172a 50%);border-color:#a8b5be}.system-preview i{background:linear-gradient(90deg,#fff 50%,#1e293b 50%);border-color:#70808c}.link-list{display:flex;flex-wrap:wrap;gap:8px}.visually-hidden{position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap;border:0}@media(max-width:720px){.settings-section{padding:17px 15px}.theme-options{grid-template-columns:1fr}.theme-option{min-height:72px}.profile-details{display:grid;grid-template-columns:1fr 1fr;gap:14px}.profile-details div{min-width:0}.link-list{display:grid;grid-template-columns:1fr}.link-list a{justify-content:flex-start}}
  `,
})
export class SettingsPage {
  protected readonly theme = inject(ThemePreference);
  protected readonly workspace = inject(BusinessWorkspace);
  protected readonly modes = MODES;
  protected readonly calendarZone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'Fuso do dispositivo';
  protected chooseTheme(mode: ThemeMode): void { this.theme.setMode(mode); }
}
