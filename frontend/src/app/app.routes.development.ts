import { Routes } from '@angular/router';
import { authRoutes } from './auth/auth-routes';
import { workspaceRoutes } from './workspace-routes';
import { authenticated } from './auth/auth-http';

export const routes: Routes = [
  { path: '', redirectTo: 'status', pathMatch: 'full' },
  {
    path: 'status',
    loadComponent: () => import('./status/status').then((module) => module.Status),
  },
  ...authRoutes,
  { path: 'onboarding', canActivate: [authenticated], loadComponent: () => import('./business/onboarding-page').then(m => m.OnboardingPage) },
  { path: 'aceitar-convite', loadComponent: () => import('./business/invitation-accept-page').then(m => m.InvitationAcceptPage) },
  ...workspaceRoutes,
];
