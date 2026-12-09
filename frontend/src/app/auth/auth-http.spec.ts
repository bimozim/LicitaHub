import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { authInterceptor } from './auth-http';
import { AuthSession } from './auth-session';
import { TenantContext } from '../business/tenant-context';

describe('identity HTTP integration', () => {
  let http: HttpTestingController;
  let client: HttpClient;
  let session: AuthSession;

  const epochKey = 'licitahub.auth.epoch';
  const sid = '11111111-1111-4111-8111-111111111111';
  let lock: (operation: () => Promise<unknown>) => Promise<unknown>;

  beforeEach(() => {
    localStorage.clear();
    lock = (operation) => operation();
    Object.defineProperty(navigator, 'locks', {
      configurable: true,
      value: { request: (_name: string, operation: () => Promise<unknown>) => lock(operation) },
    });
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([authInterceptor])), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    client = TestBed.inject(HttpClient);
    session = TestBed.inject(AuthSession);
  });

  afterEach(() => http.verify());

  async function authenticate(): Promise<void> {
    const login = session.login('qa@example.test', 'fixture-only-password');
    http.expectOne('/api/v1/auth/csrf').flush(null);
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    http.expectOne('/api/v1/auth/login').flush({ accessToken: 'fixture-token', sessionId: sid });
    await login;
  }

  it('attaches a token only to protected relative identity routes', async () => {
    await authenticate();
    const identity = firstValueFrom(client.get('/api/v1/auth/me'));
    const external = firstValueFrom(client.get('https://example.test/api/v1/auth/me'));
    const own = http.expectOne('/api/v1/auth/me');
    expect(own.request.headers.get('Authorization')).toBe('Bearer fixture-token');
    own.flush({});
    const requests = http.match(() => true);
    expect(requests).toHaveLength(1);
    expect(requests[0].request.headers.has('Authorization')).toBe(false);
    requests[0].flush({});
    await Promise.all([identity, external]);
  });

  it('attaches the current tenant header only to tenant-scoped business requests', async () => {
    await authenticate();
    const tenant = TestBed.inject(TenantContext);
    const businessId = '22222222-2222-4222-8222-222222222222';
    tenant.select(businessId);
    const request = firstValueFrom(client.get(`/api/v1/businesses/${businessId}/dashboard`));
    const pending = http.expectOne(`/api/v1/businesses/${businessId}/dashboard`);
    expect(pending.request.headers.get('Authorization')).toBe('Bearer fixture-token');
    expect(pending.request.headers.get('X-Business-ID')).toBe(businessId);
    pending.flush({});
    await request;

    const company = firstValueFrom(client.get(`/api/v1/businesses/${businessId}`));
    const detail = http.expectOne(`/api/v1/businesses/${businessId}`);
    expect(detail.request.headers.get('Authorization')).toBe('Bearer fixture-token');
    expect(detail.request.headers.get('X-Business-ID')).toBe(businessId);
    detail.flush({});
    await company;

    const list = firstValueFrom(client.get('/api/v1/businesses'));
    const listRequest = http.expectOne('/api/v1/businesses');
    expect(listRequest.request.headers.get('Authorization')).toBe('Bearer fixture-token');
    expect(listRequest.request.headers.has('X-Business-ID')).toBe(false);
    listRequest.flush([]);
    await list;
  });

  it('authenticates personal-workspace requests without inventing a business tenant', async () => {
    await authenticate();
    const request = firstValueFrom(client.get('/api/v1/workspaces/personal-1/dashboard'));
    const pending = http.expectOne('/api/v1/workspaces/personal-1/dashboard');
    expect(pending.request.headers.get('Authorization')).toBe('Bearer fixture-token');
    expect(pending.request.headers.has('X-Business-ID')).toBe(false);
    pending.flush({});
    await request;
  });

  it('shares refresh calls and clears memory on ambiguous failure without retrying', async () => {
    await authenticate();
    const a = session.refresh();
    const b = session.refresh();
    expect(a).toBe(b);
    http.expectOne('/api/v1/auth/csrf').flush(null);
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    http.expectOne('/api/v1/auth/refresh').error(new ProgressEvent('network'));
    await expect(a).resolves.toBe(false);
    expect(session.accessToken()).toBeNull();
    await expect(session.restore()).resolves.toBe(false);
    http.expectNone('/api/v1/auth/refresh');
  });

  it('refreshes and retries one protected GET after an expired access token', async () => {
    await authenticate();
    const response = firstValueFrom(client.get('/api/v1/auth/me'));
    http.expectOne('/api/v1/auth/me').flush(null, { status: 401, statusText: 'Unauthorized' });
    http.expectOne('/api/v1/auth/csrf').flush(null);
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    http.expectOne('/api/v1/auth/refresh').flush({ accessToken: 'new-fixture-token', sessionId: sid });
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    const retry = http.expectOne('/api/v1/auth/me');
    expect(retry.request.headers.get('Authorization')).toBe('Bearer new-fixture-token');
    retry.flush({ id: 'fixture' });
    await expect(response).resolves.toEqual({ id: 'fixture' });
  });

  it('checks the shared generation after waiting for a lock held by another tab', async () => {
    await authenticate();
    let resume!: () => void;
    lock = (operation) => new Promise((resolve) => { resume = () => resolve(operation()); });
    const refresh = session.refresh();
    localStorage.setItem(epochKey, 'active:another-tab');
    resume();
    await expect(refresh).resolves.toBe(false);
    http.expectNone('/api/v1/auth/refresh');
    expect(session.accessToken()).toBeNull();
  });

  it('discards a refresh response received after another context invalidates the generation', async () => {
    await authenticate();
    const refresh = session.refresh();
    http.expectOne('/api/v1/auth/csrf').flush(null);
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    const request = http.expectOne('/api/v1/auth/refresh');
    expect(request.request.headers.get('X-Session-ID')).toBe(sid);
    localStorage.setItem(epochKey, 'blocked:newer-context');
    request.flush({ accessToken: 'late-token', sessionId: sid });
    await expect(refresh).resolves.toBe(false);
    expect(session.accessToken()).toBeNull();
  });

  it('holds logout until refresh completes and blocks restoration after logout', async () => {
    await authenticate();
    let tail: Promise<unknown> = Promise.resolve();
    lock = (operation) => {
      const current = tail.then(operation);
      tail = current.catch(() => {});
      return current;
    };
    const refresh = session.refresh();
    const logout = session.logout();
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    http.expectOne('/api/v1/auth/csrf').flush(null);
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    http.expectNone('/api/v1/auth/logout');
    http.expectOne('/api/v1/auth/refresh').flush({ accessToken: 'rotated', sessionId: sid });
    await expect(refresh).resolves.toBe(true);
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    http.expectOne('/api/v1/auth/csrf').flush(null);
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    const request = http.expectOne('/api/v1/auth/logout');
    expect(request.request.headers.get('X-Session-ID')).toBe(sid);
    request.flush(null);
    await logout;
    expect(session.accessToken()).toBeNull();
    expect(localStorage.getItem(epochKey)).toMatch(/^blocked:/);
  });

  it('discards an authenticated GET response after the account changes', async () => {
    await authenticate();
    const response = firstValueFrom(client.get('/api/v1/auth/me'));
    const rejected = expect(response).rejects.toThrow('The browser session changed');
    localStorage.setItem(epochKey, 'active:new-account');
    http.expectOne('/api/v1/auth/me').flush({});
    await rejected;
  });

  it('fails closed when browser-wide locking is unavailable', async () => {
    Object.defineProperty(navigator, 'locks', { configurable: true, value: undefined });
    await expect(session.login('qa@example.test', 'fixture-only-password')).rejects.toThrow('coordination');
    await expect(session.restore()).resolves.toBe(false);
    http.expectNone('/api/v1/auth/login');
    http.expectNone('/api/v1/auth/refresh');
  });

  it('does not replay a mutation when the bearer token is rejected', async () => {
    await authenticate();
    const request = firstValueFrom(client.post('/api/v1/auth/password-change', {}));
    const rejected = expect(request).rejects.toMatchObject({ status: 401 });
    http.expectOne('/api/v1/auth/password-change').flush(null, { status: 401, statusText: 'Unauthorized' });
    await rejected;
    http.expectNone('/api/v1/auth/refresh');
  });

  it('keeps recovery e-mail and authorization in memory and never persists OTP credentials', async () => {
    const request = session.requestPasswordRecovery('owner@example.test');
    http.expectOne('/api/v1/auth/csrf').flush(null);
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    http.expectOne('/api/v1/auth/password-resets').flush(null, { status: 202, statusText: 'Accepted' });
    await request;
    expect(session.hasRecoveryEmail()).toBe(true);

    const verify = session.verifyPasswordRecoveryCode('0042');
    http.expectOne('/api/v1/auth/csrf').flush(null);
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    const verification = http.expectOne('/api/v1/auth/password-resets/otp/verify');
    expect(verification.request.body).toEqual({ email: 'owner@example.test', code: '0042' });
    verification.flush({ authorization: 'one-time-reset-proof' });
    await verify;
    expect(session.hasRecoveryAuthorization()).toBe(true);
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);

    const reset = session.completePasswordRecovery('new-password-fixture', 'new-password-fixture');
    http.expectOne('/api/v1/auth/csrf').flush(null);
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    const confirmation = http.expectOne('/api/v1/auth/password-resets/confirm');
    expect(confirmation.request.body).toEqual({
      authorization: 'one-time-reset-proof',
      newPassword: 'new-password-fixture',
      passwordConfirmation: 'new-password-fixture',
    });
    confirmation.flush(null, { status: 204, statusText: 'No Content' });
    await reset;
    expect(session.hasRecoveryAuthorization()).toBe(false);
    expect(session.hasRecoveryEmail()).toBe(false);
    expect(JSON.stringify(localStorage)).not.toContain('one-time-reset-proof');
  });
});
