import { ChangeDetectionStrategy, Component, DestroyRef, effect, HostListener, inject, signal, ViewChild } from '@angular/core';
import { DatePipe } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { BreakpointObserver } from '@angular/cdk/layout';
import { MatButtonModule } from '@angular/material/button';
import { MatBadgeModule } from '@angular/material/badge';
import { MatMenuModule } from '@angular/material/menu';
import { MatSidenavContent, MatSidenavModule } from '@angular/material/sidenav';
import { MatToolbarModule } from '@angular/material/toolbar';
import { MatTooltipModule } from '@angular/material/tooltip';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { filter, firstValueFrom } from 'rxjs';
import { HttpClient } from '@angular/common/http';

import { AuthSession } from './auth/auth-session';
import { BusinessWorkspace } from './business/business-workspace';
import { ThemePreference } from './theme-preference';

const NAVIGATION = [
  { group: 'VISÃO GERAL', label: 'Dashboard', path: '/dashboard', icon: 'dashboard', enabled: true },
  { group: 'VISÃO GERAL', label: 'Relatórios', path: '/relatorios', icon: 'reports', enabled: true },
  { group: 'INTELIGÊNCIA COMERCIAL', label: 'Simular licitação', path: '/simulador', icon: 'simulator', enabled: true },
  { group: 'INTELIGÊNCIA COMERCIAL', label: 'Licitações', path: '/licitacoes', icon: 'procurement', enabled: true },
  { group: 'INTELIGÊNCIA COMERCIAL', label: 'Monitoramento', path: '/monitoramento', icon: 'monitoring', enabled: true },
  { group: 'INTELIGÊNCIA COMERCIAL', label: 'Oportunidades', path: '/oportunidades', icon: 'opportunities', enabled: true },
  { group: 'GESTÃO OPERACIONAL', label: 'Documentos', path: '/documentos', icon: 'documents', enabled: true },
  { group: 'GESTÃO OPERACIONAL', label: 'Propostas', path: '/propostas', icon: 'proposals', enabled: true },
  { group: 'GESTÃO OPERACIONAL', label: 'Contratos', path: '/contratos', icon: 'contracts', enabled: true },
  { group: 'GESTÃO OPERACIONAL', label: 'Agenda e tarefas', path: '/agenda', icon: 'agenda', enabled: true },
  { group: 'ADMINISTRAÇÃO', label: 'Minha empresa', path: '/empresa', icon: 'company', enabled: true },
  { group: 'ADMINISTRAÇÃO', label: 'Equipe', path: '/equipe', icon: 'team', enabled: true },
  { group: 'ADMINISTRAÇÃO', label: 'Convites', path: '/convites', icon: 'invitations', enabled: true },
  { group: 'ADMINISTRAÇÃO', label: 'Papéis e permissões', path: '/papeis', icon: 'roles', enabled: true },
];

const SIDEBAR_MIN_WIDTH = 64;
const SIDEBAR_MAX_WIDTH = 264;
const SIDEBAR_COMPACT_WIDTH = 220;
const SIDEBAR_PREFERENCE_PREFIX = 'licitahub.preference.';

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-shell',
  imports: [DatePipe, MatBadgeModule, MatButtonModule, MatMenuModule, MatSidenavModule, MatToolbarModule, MatTooltipModule, RouterLink, RouterLinkActive, RouterOutlet],
  template: `
    @if (theme.ready()) {
    <mat-sidenav-container class="shell-container">
      <mat-sidenav #drawer class="side-nav" [class.rail]="!mobile() && rail()"
        [class.compact]="!mobile() && sidebarWidth() <= sidebarCompactWidth"
        [style.width.px]="mobile() ? null : sidebarWidth()" [mode]="mobile() ? 'over' : 'side'"
        [opened]="mobile() ? drawerOpen() : true" [fixedInViewport]="true"
        aria-label="Navegação principal">
        <a class="brand" routerLink="/dashboard" (click)="closeOnMobile()" aria-label="LicitaHub, início"
          [matTooltip]="'LicitaHub'" [matTooltipDisabled]="mobile() || !rail()" matTooltipPosition="right"
          matTooltipShowDelay="200" matTooltipHideDelay="0" matTooltipClass="sidebar-tooltip">
          <span class="brand-mark" aria-hidden="true">L</span>
          <span class="brand-copy"><strong>LicitaHub</strong><small>Gestão de contratações</small></span>
        </a>
        @if (!mobile()) {
          <div class="sidebar-actions">
            <button mat-icon-button type="button" class="sidebar-toggle" (click)="toggleSidebarWidth()"
              [matTooltip]="rail() ? 'Expandir menu' : 'Recolher menu'" matTooltipPosition="right"
              matTooltipShowDelay="200" matTooltipHideDelay="0" matTooltipClass="sidebar-tooltip"
              [attr.aria-label]="rail() ? 'Expandir menu' : 'Recolher menu'" [attr.aria-expanded]="!rail()">
              <svg aria-hidden="true" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="5" cy="12" r="1" fill="currentColor" stroke="none"/><circle cx="12" cy="12" r="1" fill="currentColor" stroke="none"/><circle cx="19" cy="12" r="1" fill="currentColor" stroke="none"/><path [attr.d]="rail() ? 'm14 8 4 4-4 4' : 'm10 8-4 4 4 4'"/></svg>
            </button>
          </div>
          <div class="resize-handle" role="separator" tabindex="0" aria-label="Redimensionar menu lateral"
            aria-orientation="vertical" [attr.aria-valuemin]="sidebarMinWidth" [attr.aria-valuemax]="sidebarMaxWidth"
            [attr.aria-valuenow]="sidebarWidth()" [attr.aria-valuetext]="rail() ? 'Menu recolhido' : sidebarWidth() + ' pixels'"
            (pointerdown)="startSidebarResize($event)" (keydown)="resizeSidebarByKeyboard($event)"
            [matTooltip]="'Arraste para redimensionar o menu'" [matTooltipDisabled]="!rail()" matTooltipPosition="right" matTooltipShowDelay="200"
            matTooltipHideDelay="0" matTooltipClass="sidebar-tooltip"></div>
        }
        <nav aria-label="Navegação principal" class="navigation">
          @for (item of navigation; track item.path) {
            @if ($first || navigation[$index - 1].group !== item.group) { <div class="nav-caption">{{item.group}}</div> }
            <a class="nav-item" [routerLink]="item.path" routerLinkActive="active"
              [routerLinkActiveOptions]="{ exact: true }" (click)="navigateFromSidebar(item.path)" [attr.aria-label]="item.label"
              [matTooltip]="item.label" [matTooltipDisabled]="mobile() || !rail()" matTooltipPosition="right"
              matTooltipShowDelay="200" matTooltipHideDelay="0" matTooltipClass="sidebar-tooltip">
              <svg class="nav-icon" aria-hidden="true" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                @switch (item.icon) {
                  @case ('dashboard') { <rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/> }
                  @case ('reports') { <path d="M4 20V11m5 9V5m5 15v-7m5 7V3"/> }
                  @case ('simulator') { <rect x="4" y="3" width="16" height="18" rx="2"/><path d="M8 7h8M8 12h2m4 0h2m-8 4h2m4 0h2"/> }
                  @case ('procurement') { <path d="m14 5 5 5M5 19l8-8m-9 9 3-1 9-9-3-3-9 9-1 4ZM13 4l3-3 6 6-3 3"/><path d="M3 21h18"/> }
                  @case ('monitoring') { <circle cx="12" cy="12" r="9"/><path d="M12 12 18 6M12 12l-2 7m2-7h8"/><circle cx="12" cy="12" r="2"/> }
                  @case ('opportunities') { <path d="M9 18h6m-5 3h4m-2-20a7 7 0 0 0-4 12.7c.7.5 1 1.1 1 2.3h6c0-1.2.3-1.8 1-2.3A7 7 0 0 0 12 1Z"/> }
                  @case ('documents') { <path d="M6 3h8l4 4v14H6zM14 3v5h5M9 13h6m-6 4h6"/> }
                  @case ('proposals') { <path d="M5 4h14v16H5zM8 8h8m-8 4h8m-8 4h5"/><path d="m9 2 3 2 3-2"/> }
                  @case ('contracts') { <path d="M6 3h12v18H6zM9 7h6m-6 4h6m-6 4h4"/><path d="m9 18 2 2 4-4"/> }
                  @case ('agenda') { <rect x="3" y="5" width="18" height="16" rx="2"/><path d="M7 3v4m10-4v4M3 10h18m-13 4h2m4 0h2m-8 4h2"/> }
                  @case ('company') { <path d="M3 21h18M5 21V4h10v17m0-11h4v11M8 8h2m2 0h1m-5 4h2m2 0h1m-5 4h2m2 0h1m5-1h1"/> }
                  @case ('team') { <circle cx="9" cy="8" r="3"/><path d="M3 20v-2a6 6 0 0 1 12 0v2zm13-9a3 3 0 1 0 0-6m1 9a5 5 0 0 1 4 5v1h-3"/> }
                  @case ('invitations') { <rect x="3" y="5" width="18" height="14" rx="2"/><path d="m4 7 8 6 8-6"/> }
                  @case ('roles') { <path d="M12 22s8-4 8-11V5l-8-3-8 3v6c0 7 8 11 8 11Z"/><path d="m9 12 2 2 4-4"/> }
                }
              </svg>
              <span class="nav-label">{{ item.label }}</span>
              @if (!item.enabled) { <span class="coming-soon">Em breve</span> }
            </a>
          }
          <a class="settings-gear" routerLink="/configuracoes" routerLinkActive="active" [routerLinkActiveOptions]="{exact:true}"
            (click)="closeOnMobile()" aria-label="Configurações" [matTooltip]="'Configurações'"
            [matTooltipDisabled]="mobile() || !rail()" matTooltipPosition="right" matTooltipShowDelay="200"
            matTooltipHideDelay="0" matTooltipClass="sidebar-tooltip">
            <svg aria-hidden="true" viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M12 8.5a3.5 3.5 0 1 0 0 7 3.5 3.5 0 0 0 0-7Z"/><path d="m19.4 15 .1.1a1.8 1.8 0 0 1-2.5 2.5l-.1-.1a1.8 1.8 0 0 0-3 .9v.2a1.8 1.8 0 0 1-3.6 0v-.2a1.8 1.8 0 0 0-3-.9l-.1.1a1.8 1.8 0 0 1-2.5-2.5l.1-.1a1.8 1.8 0 0 0-.9-3h-.2a1.8 1.8 0 0 1 0-3.6h.2a1.8 1.8 0 0 0 .9-3l-.1-.1a1.8 1.8 0 0 1 2.5-2.5l.1.1a1.8 1.8 0 0 0 3-.9v-.2a1.8 1.8 0 0 1 3.6 0v.2a1.8 1.8 0 0 0 3 .9l.1-.1a1.8 1.8 0 0 1 2.5 2.5l-.1.1a1.8 1.8 0 0 0 .9 3h.2a1.8 1.8 0 0 1 0 3.6h-.2a1.8 1.8 0 0 0-.9 3Z"/></svg>
            <span class="nav-label">Configurações</span>
          </a>
        </nav>
      </mat-sidenav>

      <mat-sidenav-content>
        <mat-toolbar class="topbar">
          @if (mobile()) {
            <button mat-icon-button type="button" class="menu-toggle" (click)="toggleNavigation()"
              [attr.aria-label]="drawerOpen() ? 'Fechar menu' : 'Abrir menu'"
              [attr.aria-expanded]="drawerOpen()">☰</button>
          }
          <span class="topbar-context">{{ pageContext() }}</span>
          <span class="toolbar-spacer"></span>
          @if (workspace.workspaces().length) {
            <button mat-button type="button" class="company-button" [matMenuTriggerFor]="companyMenu"
              [attr.aria-label]="'Espaço ativo: ' + (workspace.activeWorkspace()?.name || 'Espaço pessoal') + '. Selecionar espaço de trabalho'">
              @if (workspace.activeWorkspace()?.type === 'DEMO') { <span class="demo-badge">DEMO</span> }
              <span class="company-name">{{workspace.activeWorkspace()?.name || 'Espaço pessoal'}}</span><span aria-hidden="true">⌄</span>
            </button>
            <mat-menu #companyMenu="matMenu">
              @for (item of workspace.workspaces(); track item.id) {
                <button mat-menu-item type="button" (click)="selectWorkspace(item.id)">
                  {{item.type === 'PERSONAL' ? 'Espaço pessoal' : item.type === 'DEMO' ? 'Demonstração' : item.name}}
                  @if (item.type !== 'PERSONAL') { <span> · {{item.role}}</span> }
                  @if (item.type === 'DEMO') { <span class="demo-badge">DEMO</span> }
                </button>
              }
            </mat-menu>
          }
          <button mat-icon-button type="button" class="notification-button" [matMenuTriggerFor]="notificationMenu"
            [matBadge]="unreadNotifications() > 99 ? '99+' : unreadNotifications()" [matBadgeHidden]="unreadNotifications()===0"
            matBadgeColor="warn" aria-label="Notificações">
            <svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9"/><path d="M10 21h4"/></svg>
          </button>
          <mat-menu #notificationMenu="matMenu" class="notification-menu">
            <div class="notification-menu-heading"><strong>Notificações</strong>
              @if (unreadNotifications()) { <button mat-button type="button" (click)="$event.stopPropagation();markAllNotificationsRead()">Marcar todas como lidas</button> }
            </div>
            @for (notification of notificationItems(); track notification.id) {
              <button mat-menu-item type="button" class="notification-item" (click)="openNotification(notification)">
                <strong>{{notification.title}}</strong><small>{{notification.body}}</small><span>{{notification.createdAt | date:'dd/MM HH:mm'}}</span>
              </button>
            } @empty { <div class="notification-empty">Nenhuma notificação neste espaço.</div> }
            <button mat-menu-item type="button" routerLink="/monitoramento">Abrir monitoramento</button>
          </mat-menu>
          <button mat-button type="button" class="profile-button" [matMenuTriggerFor]="profileMenu"
            aria-label="Abrir menu da conta">Minha conta <span aria-hidden="true">⌄</span></button>
          <mat-menu #profileMenu="matMenu">
            <a mat-menu-item routerLink="/sessoes">Sessões e segurança</a>
            <a mat-menu-item routerLink="/alterar-senha">Alterar senha</a>
            <button mat-menu-item type="button" [disabled]="signingOut()" (click)="logout()">
              {{ signingOut() ? 'Saindo…' : 'Sair' }}
            </button>
          </mat-menu>
        </mat-toolbar>
        <main class="content-area" id="main-content" tabindex="-1">
          @if (logoutError()) { <p class="logout-error" role="alert">{{ logoutError() }}</p> }
          <router-outlet />
        </main>
      </mat-sidenav-content>
    </mat-sidenav-container>
    } @else {
      <main class="shell-loading" role="status" aria-live="polite">Carregando suas preferências…</main>
    }
  `,
  styleUrl: './app-shell.scss',
})
export class AppShell {
  @ViewChild(MatSidenavContent) private sidenavContent?: MatSidenavContent;
  private readonly http = inject(HttpClient);
  private readonly breakpoints = inject(BreakpointObserver);
  private readonly session = inject(AuthSession);
  protected readonly workspace = inject(BusinessWorkspace);
  protected readonly theme = inject(ThemePreference);
  private readonly router = inject(Router);
  protected readonly navigation = NAVIGATION;
  protected readonly mobile = signal(this.breakpoints.isMatched('(max-width: 760px)'));
  protected readonly drawerOpen = signal(false);
  protected readonly sidebarWidth = signal(SIDEBAR_MAX_WIDTH);
  protected readonly sidebarMinWidth = SIDEBAR_MIN_WIDTH;
  protected readonly sidebarMaxWidth = SIDEBAR_MAX_WIDTH;
  protected readonly sidebarCompactWidth = SIDEBAR_COMPACT_WIDTH;
  protected readonly rail = signal(false);
  private resizingPointerId: number | null = null;
  protected readonly signingOut = signal(false);
  protected readonly logoutError = signal('');
  protected readonly unreadNotifications = signal(0);
  protected readonly notificationItems = signal<Array<{id:string;title:string;body:string;createdAt:string;kind:'MONITORING'|'OPPORTUNITY'|'DOCUMENT'|'CONTRACT'|'AGENDA';opportunityId?:string;documentId?:string;contractId?:string;taskId?:string}>>([]);
  private observedRemoteSessionVersion = this.session.remoteSessionChangeVersion();
  protected readonly pageContext = signal(this.resolvePageContext());

  constructor() {
    void this.initializeSidebarPreference();
    void this.workspace.load().then(() => this.loadNotifications()).catch(() => undefined);
    const notificationRefresh=setInterval(()=>void this.loadNotifications(),60_000);
    inject(DestroyRef).onDestroy(()=>clearInterval(notificationRefresh));
    effect(() => {
      const version = this.session.remoteSessionChangeVersion();
      if (version !== this.observedRemoteSessionVersion) {
        this.observedRemoteSessionVersion = version;
        this.theme.resetForAnonymous();
        void this.router.navigateByUrl('/entrar');
      }
    });
    this.breakpoints.observe('(max-width: 760px)').pipe(takeUntilDestroyed()).subscribe(({ matches }) => {
      this.mobile.set(matches);
      this.drawerOpen.set(false);
    });
    this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd),
      takeUntilDestroyed(),
    ).subscribe(() => this.pageContext.set(this.resolvePageContext()));
  }

  private async initializeSidebarPreference(): Promise<void> {
    await this.theme.initialize();
    const accountId = this.theme.profile()?.id;
    if (!accountId) return;
    try {
      const stored = Number(localStorage.getItem(this.sidebarPreferenceKey(accountId)));
      if (Number.isFinite(stored) && stored >= SIDEBAR_MIN_WIDTH && stored <= SIDEBAR_MAX_WIDTH) {
        this.setSidebarWidth(stored, false);
      }
    } catch { /* Keep the default width when browser storage is unavailable. */ }
  }

  private sidebarPreferenceKey(accountId: string): string {
    return `${SIDEBAR_PREFERENCE_PREFIX}${accountId}.sidebar-width`;
  }

  private setSidebarWidth(width: number, persist = true): void {
    const bounded = Math.round(Math.min(SIDEBAR_MAX_WIDTH, Math.max(SIDEBAR_MIN_WIDTH, width)));
    this.sidebarWidth.set(bounded);
    this.rail.set(bounded === SIDEBAR_MIN_WIDTH);
    if (!persist) return;
    const accountId = this.theme.profile()?.id;
    if (!accountId) return;
    try { localStorage.setItem(this.sidebarPreferenceKey(accountId), String(bounded)); }
    catch { /* The current width remains usable for this session. */ }
  }

  protected toggleSidebarWidth(): void {
    this.setSidebarWidth(this.rail() ? SIDEBAR_MAX_WIDTH : SIDEBAR_MIN_WIDTH);
  }

  protected startSidebarResize(event: PointerEvent): void {
    if (this.mobile() || event.button !== 0) return;
    event.preventDefault();
    this.resizingPointerId = event.pointerId;
    this.setSidebarWidth(event.clientX, false);
    (event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId);
  }

  @HostListener('document:pointermove', ['$event'])
  protected moveSidebarResize(event: PointerEvent): void {
    if (this.resizingPointerId !== event.pointerId || this.mobile()) return;
    this.setSidebarWidth(event.clientX, false);
  }

  @HostListener('document:pointerup', ['$event'])
  @HostListener('document:pointercancel', ['$event'])
  protected stopSidebarResize(event: PointerEvent): void {
    if (this.resizingPointerId === event.pointerId) {
      this.resizingPointerId = null;
      this.setSidebarWidth(this.sidebarWidth());
    }
  }

  protected resizeSidebarByKeyboard(event: KeyboardEvent): void {
    const step = event.shiftKey ? 32 : 16;
    if (event.key === 'ArrowLeft') this.setSidebarWidth(this.sidebarWidth() - step);
    else if (event.key === 'ArrowRight') this.setSidebarWidth(this.sidebarWidth() + step);
    else if (event.key === 'Home') this.setSidebarWidth(SIDEBAR_MIN_WIDTH);
    else if (event.key === 'End') this.setSidebarWidth(SIDEBAR_MAX_WIDTH);
    else return;
    event.preventDefault();
  }

  protected toggleNavigation(): void {
    if (this.mobile()) this.drawerOpen.update((open) => !open);
    else this.toggleSidebarWidth();
  }

  protected closeOnMobile(): void {
    if (this.mobile()) this.drawerOpen.set(false);
  }

  protected navigateFromSidebar(path: string): void {
    this.closeOnMobile();
    if (path === '/agenda') this.sidenavContent?.scrollTo({ top: 0, left: 0, behavior: 'auto' });
  }

  protected selectWorkspace(id: string): void {
    this.workspace.selectWorkspace(id);
    void this.loadNotifications();
    void this.router.navigateByUrl('/dashboard');
  }

  protected async openNotification(notification: {id:string;kind:'MONITORING'|'OPPORTUNITY'|'DOCUMENT'|'CONTRACT'|'AGENDA';opportunityId?:string;documentId?:string;contractId?:string;taskId?:string}): Promise<void> {
    const active=this.workspace.activeWorkspace(); if(!active)return;
    const endpoint=notification.kind==='OPPORTUNITY'?'opportunities':notification.kind==='DOCUMENT'?'documents':notification.kind==='CONTRACT'?'contracts':notification.kind==='AGENDA'?'agenda':'monitoring';
    try { await firstValueFrom(this.http.patch(`/api/v1/workspaces/${active.id}/${endpoint}/notifications/${notification.id}/read`,{})); }
    catch { /* The notification may have been removed with its profile. */ }
    await this.loadNotifications();
    if(notification.kind==='OPPORTUNITY'&&notification.opportunityId) await this.router.navigate(['/oportunidades',notification.opportunityId]);
    else if(notification.kind==='DOCUMENT') await this.router.navigateByUrl('/documentos');
    else if(notification.kind==='CONTRACT'&&notification.contractId) await this.router.navigate(['/contratos',notification.contractId]);
    else if(notification.kind==='AGENDA') await this.router.navigateByUrl('/agenda');
    else await this.router.navigateByUrl('/monitoramento');
  }

  protected async markAllNotificationsRead(): Promise<void> {
    const active=this.workspace.activeWorkspace(); if(!active)return;
    try {
      await Promise.all([
        firstValueFrom(this.http.post(`/api/v1/workspaces/${active.id}/monitoring/notifications/read-all`,{})),
        firstValueFrom(this.http.post(`/api/v1/workspaces/${active.id}/opportunities/notifications/read-all`,{})),
        firstValueFrom(this.http.post(`/api/v1/workspaces/${active.id}/documents/notifications/read-all`,{})),
        firstValueFrom(this.http.post(`/api/v1/workspaces/${active.id}/contracts/notifications/read-all`,{})),
        firstValueFrom(this.http.post(`/api/v1/workspaces/${active.id}/agenda/notifications/read-all`,{})),
      ]);
      await this.loadNotifications();
    }
    catch { /* Keep the shell usable when the inbox is temporarily unavailable. */ }
  }

  private async loadNotifications(): Promise<void> {
    const active=this.workspace.activeWorkspace(); if(!active)return;
    try {
      const result=await firstValueFrom(this.http.get<{items:Array<{id:string;title:string;body:string;createdAt:string;procurementId?:string}>;unreadCount:number}>(
        `/api/v1/workspaces/${active.id}/monitoring/notifications`,{params:{page:0,size:5}}));
      const opportunity=await firstValueFrom(this.http.get<{items:Array<{id:string;title:string;body:string;createdAt:string;opportunityId:string}>;unreadCount:number}>(
        `/api/v1/workspaces/${active.id}/opportunities/notifications`,{params:{page:0,size:5}}));
      const documents=await firstValueFrom(this.http.get<{items:Array<{id:string;title:string;body:string;createdAt:string;documentId:string}>;unreadCount:number}>(
        `/api/v1/workspaces/${active.id}/documents/notifications`,{params:{page:0,size:5}}));
      const contracts=await firstValueFrom(this.http.get<{items:Array<{id:string;title:string;body:string;createdAt:string;contractId:string}>;unreadCount:number}>(
        `/api/v1/workspaces/${active.id}/contracts/notifications`,{params:{page:0,size:5}}));
      const agenda=await firstValueFrom(this.http.get<{items:Array<{id:string;title:string;body:string;createdAt:string;taskId:string}>;unreadCount:number}>(
        `/api/v1/workspaces/${active.id}/agenda/notifications`,{params:{page:0,size:5}}));
      const items=[...result.items.map(item=>({...item,kind:'MONITORING' as const})),
        ...opportunity.items.map(item=>({...item,kind:'OPPORTUNITY' as const})),
        ...documents.items.map(item=>({...item,kind:'DOCUMENT' as const})),
        ...contracts.items.map(item=>({...item,kind:'CONTRACT' as const})),
        ...agenda.items.map(item=>({...item,kind:'AGENDA' as const}))]
        .sort((a,b)=>b.createdAt.localeCompare(a.createdAt)).slice(0,5);
      this.notificationItems.set(items); this.unreadNotifications.set(result.unreadCount+opportunity.unreadCount+documents.unreadCount+contracts.unreadCount+agenda.unreadCount);
    } catch { this.notificationItems.set([]); this.unreadNotifications.set(0); }
  }

  private resolvePageContext(): string {
    if (this.router.url === '/configuracoes' || this.router.url.startsWith('/configuracoes/')) return 'Configurações';
    // The opportunity page owns a flowing H1; do not repeat it in the sticky shell toolbar.
    if (this.router.url === '/oportunidades' || this.router.url.startsWith('/oportunidades/')) return '';
    const item = NAVIGATION.find(({ path }) => this.router.url === path || this.router.url.startsWith(path + '/'));
    return item?.label ?? 'LicitaHub';
  }

  protected async logout(): Promise<void> {
    if (this.signingOut()) return;
    this.signingOut.set(true);
    this.logoutError.set('');
    try {
      this.theme.resetForAnonymous();
      await this.session.logout();
      await this.router.navigateByUrl('/entrar');
    } catch {
      this.logoutError.set('Não foi possível encerrar a sessão. Tente novamente.');
    } finally {
      this.signingOut.set(false);
    }
  }
}
