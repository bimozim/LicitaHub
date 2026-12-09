import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { BusinessWorkspace } from './business-workspace';
import { TenantContext } from './tenant-context';

describe('BusinessWorkspace', () => {
  let workspace: BusinessWorkspace;
  let http: HttpTestingController;

  beforeEach(() => {
    sessionStorage.removeItem('licitahub.active-workspace');
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    workspace = TestBed.inject(BusinessWorkspace);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  const personal = { id: 'personal-1', type: 'PERSONAL', name: 'Espaço pessoal', role: 'PERSONAL', businessId: null, cnpj: null } as const;
  const company = { id: 'company-1', type: 'BUSINESS', name: 'Empresa Ltda', role: 'OWNER', businessId: 'company-1', cnpj: '11222333000181' } as const;
  const demo = { id: 'demo-1', type: 'DEMO', name: 'Ambiente de demonstração', role: 'OWNER', businessId: 'demo-1', cnpj: null } as const;

  it('loads a persistent personal workspace first without setting a business tenant', async () => {
    const loaded = workspace.load();
    http.expectOne('/api/v1/workspaces').flush({ items: [personal, company], demoEnabled: false });
    await loaded;

    expect(workspace.activeWorkspace()?.type).toBe('PERSONAL');
    expect(workspace.personalWorkspace()?.id).toBe('personal-1');
    expect(TestBed.inject(TenantContext).businessId()).toBeNull();
    expect(workspace.demoEnabled()).toBe(false);
  });

  it('switches only among server-provided workspaces and sets the tenant for business contexts', async () => {
    const loaded = workspace.load();
    http.expectOne('/api/v1/workspaces').flush({ items: [personal, company, demo], demoEnabled: true });
    await loaded;

    workspace.selectWorkspace('company-1');
    expect(workspace.activeWorkspace()?.type).toBe('BUSINESS');
    expect(TestBed.inject(TenantContext).businessId()).toBe('company-1');
    expect(() => workspace.selectWorkspace('other-company')).toThrow();

    workspace.selectWorkspace('personal-1');
    expect(TestBed.inject(TenantContext).businessId()).toBeNull();
    expect(sessionStorage.getItem('licitahub.active-workspace')).toBe('personal-1');
  });

  it('restores the active context after a page reload only when the server still authorizes it', async () => {
    sessionStorage.setItem('licitahub.active-workspace', 'company-1');
    const loaded = workspace.load();
    http.expectOne('/api/v1/workspaces').flush({ items: [personal, company], demoEnabled: false });
    await loaded;

    expect(workspace.activeWorkspace()?.id).toBe('company-1');
    expect(TestBed.inject(TenantContext).businessId()).toBe('company-1');
    workspace.clear();
    expect(sessionStorage.getItem('licitahub.active-workspace')).toBeNull();
  });

  it('creates or opens the isolated demo workspace through the authenticated API', async () => {
    const pending = workspace.createDemo();
    http.expectOne({ url: '/api/v1/workspaces/demo', method: 'POST' }).flush(demo);
    await new Promise<void>(resolve => setTimeout(resolve, 0));
    http.expectOne('/api/v1/workspaces').flush({ items: [personal, demo], demoEnabled: true });
    await pending;

    expect(workspace.activeWorkspace()?.type).toBe('DEMO');
    expect(TestBed.inject(TenantContext).businessId()).toBe('demo-1');
    expect(workspace.activeWorkspace()?.cnpj).toBeNull();
  });
});
