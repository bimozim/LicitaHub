import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ThemePreference } from './theme-preference';

describe('ThemePreference', () => {
  let theme: ThemePreference;
  let http: HttpTestingController;

  beforeEach(() => {
    for (const key of Object.keys(localStorage)) if (key.startsWith('licitahub.preference.')) localStorage.removeItem(key);
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    theme = TestBed.inject(ThemePreference);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
    vi.unstubAllGlobals();
    delete document.documentElement.dataset['themeMode'];
    delete document.documentElement.dataset['systemDark'];
  });

  it('defaults to light and persists a non-sensitive preference under the authenticated account id', async () => {
    const initialized = theme.initialize();
    http.expectOne('/api/v1/auth/me').flush({ id: 'account-a', email: 'a@example.test', state: 'ACTIVE' });
    await initialized;
    expect(theme.mode()).toBe('light');
    theme.setMode('dark');
    expect(document.documentElement.dataset['themeMode']).toBe('dark');
    expect(localStorage.getItem('licitahub.preference.account-a.theme')).toBe('dark');
    expect(Object.keys(localStorage)).not.toContain('licitahub.auth-token');
  });

  it('does not inherit another account theme after initializing under a different identity', async () => {
    localStorage.setItem('licitahub.preference.account-a.theme', 'dark');
    const initialized = theme.initialize();
    http.expectOne('/api/v1/auth/me').flush({ id: 'account-b', email: 'b@example.test', state: 'ACTIVE' });
    await initialized;
    expect(theme.mode()).toBe('light');
    theme.setMode('system');
    expect(document.documentElement.dataset['themeMode']).toBe('system');
    expect(localStorage.getItem('licitahub.preference.account-b.theme')).toBe('system');
    expect(localStorage.getItem('licitahub.preference.account-a.theme')).toBe('dark');
  });

  it('restores each account preference after a new initialization', async () => {
    localStorage.setItem('licitahub.preference.account-a.theme', 'dark');
    const initialized = theme.initialize();
    http.expectOne('/api/v1/auth/me').flush({ id: 'account-a', email: 'a@example.test', state: 'ACTIVE' });
    await initialized;
    expect(theme.mode()).toBe('dark');
    expect(document.documentElement.style.colorScheme).not.toBe('light');
  });

  it('tracks operating-system changes while automatic mode is active', async () => {
    let listener: ((event: MediaQueryListEvent) => void) | undefined;
    const media = {
      matches: true,
      addEventListener: (_type: string, callback: (event: MediaQueryListEvent) => void) => listener = callback,
      removeEventListener: () => undefined,
    } as unknown as MediaQueryList;
    vi.stubGlobal('matchMedia', () => media);

    const initialized = theme.initialize();
    http.expectOne('/api/v1/auth/me').flush({ id: 'account-c', email: 'c@example.test', state: 'ACTIVE' });
    await initialized;
    theme.setMode('system');
    expect(document.documentElement.dataset['systemDark']).toBe('true');

    Object.defineProperty(media, 'matches', { configurable: true, value: false });
    listener?.({ matches: false } as MediaQueryListEvent);
    expect(document.documentElement.dataset['systemDark']).toBe('false');
    expect(document.documentElement.dataset['themeMode']).toBe('system');
  });
});
