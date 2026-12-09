import { Routes } from '@angular/router';
import { authenticated } from './auth/auth-http';
import { businessRequired } from './business/business-guards';

export const workspaceRoutes: Routes = [
  {
    path: '', loadComponent: () => import('./app-shell').then((module) => module.AppShell),
    canActivate: [authenticated], canActivateChild: [authenticated],
    children: [
      { path: 'dashboard', loadComponent: () => import('./dashboard/dashboard-page').then((m) => m.DashboardPage) },
      { path: 'relatorios', loadComponent: () => import('./dashboard/reports-page').then((m) => m.ReportsPage) },
      { path: 'simulador', loadComponent: () => import('./simulation/simulator-page').then(m => m.SimulatorPage) },
      { path: 'licitacoes', loadComponent: () => import('./procurement/procurement-page').then(m => m.ProcurementPage) },
      { path: 'monitoramento', loadComponent: () => import('./monitoring/monitoring-page').then(m => m.MonitoringPage) },
      { path: 'oportunidades', loadComponent: () => import('./opportunities/opportunities-page').then(m => m.OpportunitiesPage) },
      { path: 'oportunidades/:id', loadComponent: () => import('./opportunities/opportunities-page').then(m => m.OpportunitiesPage) },
      { path: 'documentos', loadComponent: () => import('./documents/documents-page').then(m => m.DocumentsPage) },
      { path: 'propostas', loadComponent: () => import('./proposals/proposals-page').then(m => m.ProposalsPage) },
      { path: 'contratos', loadComponent: () => import('./contracts/contracts-page').then(m => m.ContractsPage) },
      { path: 'contratos/:id', loadComponent: () => import('./contracts/contracts-page').then(m => m.ContractsPage) },
      { path: 'agenda', loadComponent: () => import('./agenda/agenda-page').then(m => m.AgendaPage) },
      { path: 'empresa', canActivate: [businessRequired], loadComponent: () => import('./business/company-page').then(m => m.CompanyPage) },
      { path: 'equipe', canActivate: [businessRequired], loadComponent: () => import('./business/team-page').then(m => m.TeamPage) },
      { path: 'convites', canActivate: [businessRequired], loadComponent: () => import('./business/invitations-page').then(m => m.InvitationsPage) },
      { path: 'papeis', canActivate: [businessRequired], loadComponent: () => import('./business/roles-page').then(m => m.RolesPage) },
      { path: 'sessoes', loadComponent: () => import('./auth/sessions-page').then((m) => m.SessionsPage) },
      { path: 'alterar-senha', loadComponent: () => import('./auth/auth-page').then((m) => m.AuthPage), data: { mode: 'change' } },
      { path: 'configuracoes', loadComponent: () => import('./dashboard/settings-page').then((m) => m.SettingsPage) },
      { path: 'indisponivel/:feature', loadComponent: () => import('./dashboard/unavailable-page').then((m) => m.UnavailablePage) },
      { path: '**', redirectTo: 'dashboard' },
    ],
  },
];
