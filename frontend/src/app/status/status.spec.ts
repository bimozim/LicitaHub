import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { vi } from 'vitest';

import { Status } from './status';

describe('Status', () => {
  let fixture: ComponentFixture<Status>;
  let http: HttpTestingController;
  let view: HTMLElement;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [Status],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Status);
    view = fixture.nativeElement;
    fixture.detectChanges();
  });

  afterEach(() => http.verify());

  it('shows loading and then confirms the API response', () => {
    expect(view.textContent).toContain('Verificando a conexão');
    expect(view.querySelector('button')?.disabled).toBe(true);
    http.expectOne({ url: '/api/v1/status', method: 'GET' }).flush({ status: 'ok' });
    fixture.detectChanges();
    expect(view.textContent).toContain('A API respondeu com sucesso.');
  });

  it('shows a generic error and allows a retry', () => {
    http.expectOne('/api/v1/status').flush('private detail', { status: 503, statusText: 'Unavailable' });
    fixture.detectChanges();
    expect(view.textContent).toContain('Não foi possível verificar');
    expect(view.textContent).not.toContain('private detail');

    view.querySelector('button')?.click();
    http.expectOne('/api/v1/status').flush({ status: 'ok' });
    fixture.detectChanges();
    expect(view.textContent).toContain('A API respondeu com sucesso.');
  });

  it('shows the failure state and cancels the request after five seconds', async () => {
    http.expectOne('/api/v1/status').flush(null, { status: 503, statusText: 'Unavailable' });
    fixture.detectChanges();

    vi.useFakeTimers();
    try {
      view.querySelector('button')?.click();
      const request = http.expectOne('/api/v1/status');
      await vi.advanceTimersByTimeAsync(4999);
      fixture.detectChanges();
      expect(request.cancelled).toBe(false);
      expect(view.textContent).toContain('Verificando a conexão');

      await vi.advanceTimersByTimeAsync(1);
      fixture.detectChanges();
      expect(request.cancelled).toBe(true);
      expect(view.textContent).toContain('Não foi possível verificar');
      expect(view.querySelector('button')?.disabled).toBe(false);
    } finally {
      vi.useRealTimers();
    }
  });

  it('cancels a pending request when the component is destroyed', () => {
    const request = http.expectOne('/api/v1/status');
    fixture.destroy();
    expect(request.cancelled).toBe(true);
  });

  it('rejects an unexpected success payload', () => {
    http.expectOne('/api/v1/status').flush({ status: 'unknown' });
    fixture.detectChanges();
    expect(view.textContent).toContain('Não foi possível verificar');
  });
});
