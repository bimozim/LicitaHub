import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { routes as developmentRoutes } from './app.routes.development';
import { routes as productionRoutes } from './app.routes';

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

  it('keeps the diagnostic route out of the production router', async () => {
    TestBed.configureTestingModule({ providers: [provideRouter(productionRoutes)] });
    const router = TestBed.inject(Router);

    await expect(router.navigateByUrl('/status')).rejects.toThrow(/Cannot match any routes/);
  });
});
