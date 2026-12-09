import { HttpEventType, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { BusinessWorkspace } from '../business/business-workspace';
import { DocumentsPage } from './documents-page';

describe('DocumentsPage', () => {
  const workspaceId = 'personal-workspace-fixture';
  const base = `/api/v1/workspaces/${workspaceId}/documents`;

  async function setup() {
    TestBed.configureTestingModule({
      imports: [DocumentsPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: BusinessWorkspace, useValue: { load: async () => undefined, activeWorkspace: () => ({ id: workspaceId }) } },
      ],
    });
    const fixture = TestBed.createComponent(DocumentsPage);
    const http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    await fixture.whenStable();
    http.expectOne(request => request.url === base && request.params.get('page') === '0')
      .flush({ items: [], total: 0, page: 0, size: 20, expiringCount: 0, expiredCount: 0 });
    http.expectOne(`${base}/alert-settings`).flush({ days: [30, 15, 7, 1], emailEnabled: false });
    await fixture.whenStable();
    fixture.detectChanges();
    return { fixture, http };
  }

  it('loads an honest empty state and keeps validity disclaimers visible', async () => {
    const { fixture, http } = await setup();
    expect(fixture.nativeElement.textContent).toContain('Nenhum documento encontrado.');
    expect(fixture.nativeElement.textContent).toContain('não confirma autenticidade nem aceitação jurídica');
    http.verify();
  });

  it('reports upload progress and refreshes the workspace document list', async () => {
    const { fixture, http } = await setup();
    const page = fixture.componentInstance as unknown as {
      beginCreate(): void;
      onFileChange(event: Event): void;
      save(): Promise<void>;
      form: { title: string };
      uploadProgress(): number;
    };
    page.beginCreate();
    page.form.title = 'Documento de teste';
    const file = new File([new Uint8Array([37, 80, 68, 70])], 'fixture.pdf', { type: 'application/pdf' });
    page.onFileChange({ target: { files: [file] } } as unknown as Event);
    const saving = page.save();
    const request = http.expectOne(request => request.url === base && request.method === 'POST');
    request.event({ type: HttpEventType.UploadProgress, loaded: 5, total: 10 });
    expect(page.uploadProgress()).toBe(50);
    request.flush({ id: 'document-fixture' });
    await new Promise(resolve => setTimeout(resolve, 0));
    http.expectOne(request => request.url === base && request.method === 'GET').flush({
      items: [], total: 0, page: 0, size: 20, expiringCount: 0, expiredCount: 0,
    });
    await saving;
    await fixture.whenStable();
    expect(fixture.nativeElement.textContent).toContain('Documento enviado.');
    http.verify();
  });
});
