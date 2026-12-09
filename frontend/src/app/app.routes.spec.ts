import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { vi } from 'vitest';

import { routes as developmentRoutes } from './app.routes.development';
import { routes as productionRoutes } from './app.routes';
import { workspaceRoutes } from './workspace-routes';
import { AuthSession } from './auth/auth-session';
import { BusinessWorkspace } from './business/business-workspace';

describe('diagnostic routing', () => {
  it('redirects the development root to the lazy diagnostic and uses the HTTP contract', async () => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter(developmentRoutes),
        provideHttpClient(),
        provideHttpClientTesting(),
      ],
    });

    const harness = await RouterTestingHarness.create('/');
    expect(TestBed.inject(Router).url).toBe('/status');
    const http = TestBed.inject(HttpTestingController);
    http.expectOne({ url: '/api/v1/status', method: 'GET' }).flush({ status: 'ok' });
    harness.detectChanges();

    expect(harness.routeNativeElement?.textContent).toContain('A API respondeu com sucesso.');
    http.verify();
  });

  it('keeps the diagnostic route out of production and protects the workspace routes', () => {
    const hasDiagnostic = productionRoutes.some((route) => route.path === 'status');
    const workspace = workspaceRoutes[0];
    expect(hasDiagnostic).toBe(false);
    expect(workspace?.loadComponent).toBeDefined();
    expect(workspace?.component).toBeUndefined();
    expect(workspace?.canActivate).toHaveLength(1);
    expect(workspace?.canActivateChild).toHaveLength(1);
    expect(workspace?.children?.map((route) => route.path)).toContain('dashboard');
    const reports = workspace?.children?.find((route) => route.path === 'relatorios');
    expect(reports?.loadComponent).toBeDefined();
    expect(reports?.component).toBeUndefined();
    const procurements = workspace?.children?.find((route) => route.path === 'licitacoes');
    expect(procurements?.loadComponent).toBeDefined();
    expect(procurements?.component).toBeUndefined();
  });

  it.each([true, false])('always keeps /login public when a session exists: %s', async (hasSession) => {
    const restore = vi.fn().mockResolvedValue(hasSession);
    TestBed.configureTestingModule({
      providers: [
        provideRouter(productionRoutes),
        { provide: AuthSession, useValue: { restore } },
        { provide: BusinessWorkspace, useValue: { clear: vi.fn(), invitationToken: () => null } },
      ],
    });

    const harness = await RouterTestingHarness.create('/login');
    expect(TestBed.inject(Router).url).toBe('/login');
    expect(harness.routeNativeElement?.textContent).toContain('Acesse sua conta');
    expect(restore).not.toHaveBeenCalled();
  });
});
