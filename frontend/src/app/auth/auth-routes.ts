import { Routes } from '@angular/router';

import { recoveryAuthorization, recoveryCodeFlow } from './auth-http';

const form = () => import('./auth-page').then((module) => module.AuthPage);

export const authRoutes: Routes = [
  { path: 'login', loadComponent: form, data: { mode: 'login' } },
  { path: 'entrar', loadComponent: form, data: { mode: 'login' } },
  { path: 'cadastro', loadComponent: form, data: { mode: 'registration' } },
  { path: 'verificar-email', loadComponent: form, data: { mode: 'verification' } },
  { path: 'recuperar-senha', loadComponent: form, data: { mode: 'resetRequest' } },
  { path: 'codigo-recuperacao', canActivate: [recoveryCodeFlow], loadComponent: form, data: { mode: 'resetCode' } },
  { path: 'nova-senha', canActivate: [recoveryAuthorization], loadComponent: form, data: { mode: 'reset' } },
  { path: 'redefinir-senha', redirectTo: 'recuperar-senha' },
];
