import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { vi } from 'vitest';
import { BusinessWorkspace } from '../business/business-workspace';
import { ReportsPage } from './reports-page';

describe('ReportsPage', () => {
  it('queries a paginated report only for the active workspace and renders its empty state', async () => {
    TestBed.configureTestingModule({ imports: [ReportsPage], providers: [provideHttpClient(), provideHttpClientTesting(), {
      provide: BusinessWorkspace, useValue: { activeWorkspace: () => ({ id: 'workspace-report-fixture', type: 'PERSONAL' }) },
    }] });
    const fixture = TestBed.createComponent(ReportsPage);
    const http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    const request = http.expectOne((r) => r.url === '/api/v1/workspaces/workspace-report-fixture/analytics/reports/OPPORTUNITIES');
    expect(request.request.params.get('pageSize')).toBe('25');
    expect(request.request.params.get('from')).toBeTruthy();
    request.flush({ type: 'OPPORTUNITIES', workspaceName: 'Espaço pessoal', simulated: false, from: '2026-11-01', to: '2026-11-30', columns: ['Oportunidade'], rows: [], total: 0, page: 0, pageSize: 25, generatedAt: '2026-11-30T12:00:00Z' });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Nenhum registro no período');
    expect(fixture.nativeElement.textContent).toContain('Espaço pessoal');
    const exports = fixture.nativeElement.querySelectorAll('.exports button');
    expect(exports.length).toBe(2);
    expect([...exports].every((button: HTMLButtonElement) => !button.disabled)).toBe(true);
    http.verify();
  });

  it('downloads a report from the active workspace before revoking its blob URL', async () => {
    TestBed.configureTestingModule({ imports: [ReportsPage], providers: [provideHttpClient(), provideHttpClientTesting(), {
      provide: BusinessWorkspace, useValue: { activeWorkspace: () => ({ id: 'workspace-report-fixture', type: 'PERSONAL' }) },
    }] });
    const fixture = TestBed.createComponent(ReportsPage);
    const http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    const initial = http.expectOne((r) => r.url === '/api/v1/workspaces/workspace-report-fixture/analytics/reports/OPPORTUNITIES');
    initial.flush({ type: 'OPPORTUNITIES', workspaceName: 'Espaço pessoal', simulated: false, from: '2026-11-01', to: '2026-11-30', columns: [], rows: [], total: 0, page: 0, pageSize: 25, generatedAt: '2026-11-30T12:00:00Z' });
    await fixture.whenStable();

    const createUrl = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:report-fixture');
    const revokeUrl = vi.spyOn(URL, 'revokeObjectURL');
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      expect(this.isConnected).toBe(true);
      expect(this.download).toMatch(/^licitahub-opportunities-.*\.csv$/);
    });
    const download = (fixture.componentInstance as unknown as { download: (format: 'csv' | 'pdf') => Promise<void> }).download('csv');
    const exportRequest = http.expectOne((r) => r.url === '/api/v1/workspaces/workspace-report-fixture/analytics/reports/OPPORTUNITIES/export');
    expect(exportRequest.request.params.get('format')).toBe('csv');
    exportRequest.flush(new Blob(['Workspace;Período;Relatório'], { type: 'text/csv;charset=UTF-8' }));
    await download;
    expect(createUrl).toHaveBeenCalled();
    expect(click).toHaveBeenCalledTimes(1);
    expect(revokeUrl).not.toHaveBeenCalled();
    await new Promise((resolve) => setTimeout(resolve, 1050));
    expect(revokeUrl).toHaveBeenCalledWith('blob:report-fixture');
    http.verify();
  });
});
