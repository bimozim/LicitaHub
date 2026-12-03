import { Routes } from '@angular/router';

export const routes: Routes = [
  { path: '', redirectTo: 'status', pathMatch: 'full' },
  {
    path: 'status',
    loadComponent: () => import('./status/status').then((module) => module.Status),
  },
];
