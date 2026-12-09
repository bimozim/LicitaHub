import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { BusinessWorkspace } from '../business/business-workspace';
import { ProcurementPage } from './procurement-page';

describe('ProcurementPage', () => {
  it('introduces the public source and does not invent procurements before a PNCP query', async () => {
    TestBed.configureTestingModule({
      imports: [ProcurementPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: BusinessWorkspace, useValue: { load: async () => undefined, activeWorkspace: () => null } },
      ],
    });
    const fixture = TestBed.createComponent(ProcurementPage);
    const requests = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    requests.expectOne((request) => request.url === '/api/v1/procurements/sync-status').flush(idleStatus());
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Consulte contratações públicas reais publicadas no PNCP.');
    expect(fixture.nativeElement.textContent).toContain('Pesquise contratações públicas');
    expect(fixture.nativeElement.textContent).not.toContain('Edital fictício');
  });

  it('renders an actionable details label after loading real catalogue rows', async () => {
    TestBed.configureTestingModule({
      imports: [ProcurementPage],
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: BusinessWorkspace, useValue: { load: async () => undefined, activeWorkspace: () => null } },
      ],
    });
    const fixture = TestBed.createComponent(ProcurementPage);
    const requests = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    requests.expectOne((request) => request.url === '/api/v1/procurements/sync-status').flush(idleStatus());
    fixture.nativeElement.querySelector('.filters').dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    requests.expectOne((request) => request.url === '/api/v1/procurements').flush({
      items: [{ id: 'a', controlNumber: 'control', purchaseNumber: null, year: 2026, modalityId: 6,
        modality: 'Pregão - Eletrônico', status: null, object: 'Objeto público', organization: null,
        municipality: null, uf: null, estimatedTotal: null, proposalOpenAt: null, proposalCloseAt: null,
        publishedOn: null, sourceUrl: null, fetchedAt: '2026-12-05T00:00:00Z' }],
      total: 1, page: 0, size: 12, referenceDate: '2026-12-05', syncedRecords: 1, stale: false, sync: idleStatus(),
    });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.procurement-card button').textContent.trim()).toBe('Ver detalhes');
    requests.verify();
  });

  it('does not offer manual synchronization to ordinary users', async () => {
    TestBed.configureTestingModule({
      imports: [ProcurementPage],
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: BusinessWorkspace, useValue: { load: async () => undefined, activeWorkspace: () => null } },
      ],
    });
    const fixture = TestBed.createComponent(ProcurementPage);
    const requests = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    requests.expectOne((request) => request.url === '/api/v1/procurements/sync-status').flush(idleStatus());
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).not.toContain('Solicitar atualização');
    requests.verify();
  });
});

function idleStatus() {
  return { state: 'IDLE', nextPage: 1, totalPages: null, importedRecords: 0, catalogRecords: 0,
    updatedAt: null, completedAt: null, nextAttemptAt: null, canRequestSync: false };
}
