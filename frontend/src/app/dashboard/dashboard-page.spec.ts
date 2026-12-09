import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { BusinessWorkspace } from '../business/business-workspace';
import { DashboardPage } from './dashboard-page';

describe('DashboardPage', () => {
  it('loads indicators for the selected personal workspace and displays distinct real and simulated values', async () => {
    TestBed.configureTestingModule({
      imports: [DashboardPage],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]), {
        provide: BusinessWorkspace,
        useValue: { load: async () => undefined, activeWorkspace: () => ({ id: 'personal-analytics', type: 'PERSONAL', name: 'Meu espaço' }), personalDashboard: async () => null },
      }],
    });
    const fixture = TestBed.createComponent(DashboardPage);
    const http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    await fixture.whenStable();
    const request = http.expectOne((r) => r.url === '/api/v1/workspaces/personal-analytics/analytics');
    expect(request.request.params.has('from')).toBe(true);
    expect(request.request.params.has('to')).toBe(true);
    request.flush({ workspaceId: 'personal-analytics', workspaceName: 'Meu espaço', workspaceType: 'PERSONAL', from: '2026-11-01', to: '2026-11-30',
      commercial: { monitoredProcurements: 2, compatibleProcurements: 1, opportunities: 1, proposals: 0, proposalConversionPercent: 0, activeContracts: 0, expiredDocuments: 0, overdueTasks: 0, upcomingCommitments: 0, lostOpportunities: 0, discardedOpportunities: 0 },
      financial: null, personal: { opportunities: 1, proposals: 0, tasks: 0 }, simulated: { opportunities: 3, proposals: 0, contracts: 0 },
      funnel: [{ stage: 'IDENTIFIED', count: 1 }], monthly: [], modalities: [], authorities: [], locations: [], proposalStates: [], lossAndDiscardReasons: [], attention: [], definitions: [] });
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    await fixture.whenStable();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Licitações acompanhadas');
    expect(fixture.nativeElement.textContent).toContain('Registros simulados');
    expect(fixture.nativeElement.textContent).toContain('Os valores financeiros e relatórios comerciais detalhados são restritos');
    http.verify();
  });
});
