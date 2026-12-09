import { HttpClient } from '@angular/common/http';
import { DestroyRef, inject, Injectable, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

interface Access {
  accessToken: string;
  sessionId: string;
}

export interface SessionView {
  id: string;
  createdAt: string;
  lastUsedAt: string;
  expiresAt: string;
  current: boolean;
}

const EPOCH_KEY = 'licitahub.auth.epoch';

@Injectable({ providedIn: 'root' })
export class AuthSession {
  private readonly http = inject(HttpClient);
  private readonly credential = signal<Access | null>(null);
  private readonly remoteSessionVersion = signal(0);
  private readonly recoveryEmail = signal<string | null>(null);
  private readonly recoveryAuthorization = signal<string | null>(null);
  private resendAvailableAt = 0;
  private readonly channel = typeof BroadcastChannel === 'undefined'
    ? undefined : new BroadcastChannel('licitahub-session');
  private epoch = this.sharedEpoch();
  private csrf?: Promise<void>;
  private pending?: Promise<boolean>;
  private restored = false;

  constructor() {
    const synchronize = () => {
      if (this.epoch !== this.sharedEpoch()) {
        this.credential.set(null);
        this.restored = true;
        this.remoteSessionVersion.update((version) => version + 1);
      }
    };
    const onStorage = (event: StorageEvent) => {
      if (event.key === EPOCH_KEY || event.key === null) synchronize();
    };
    window.addEventListener('storage', onStorage);
    this.channel?.addEventListener('message', synchronize);
    inject(DestroyRef).onDestroy(() => {
      window.removeEventListener('storage', onStorage);
      this.channel?.close();
    });
  }

  accessToken(): string | null {
    return this.sessionContext()?.accessToken ?? null;
  }

  sessionContext(): Access | null {
    return this.epoch === this.sharedEpoch() ? this.credential() : null;
  }

  remoteSessionChangeVersion(): number {
    return this.remoteSessionVersion();
  }

  async write<T>(endpoint: string, body: object): Promise<T> {
    return this.post<T>(endpoint, body);
  }

  async requestPasswordRecovery(email: string): Promise<void> {
    await this.post<void>('password-resets', { email });
    this.recoveryEmail.set(email);
    this.recoveryAuthorization.set(null);
    this.resendAvailableAt = Date.now() + 60_000;
  }

  hasRecoveryEmail(): boolean {
    return this.recoveryEmail() !== null;
  }

  async resendPasswordRecoveryCode(): Promise<void> {
    const email = this.recoveryEmail();
    if (!email) throw new Error('Recovery flow is not initialized');
    await this.post<void>('password-resets/resend', { email });
    this.resendAvailableAt = Date.now() + 60_000;
  }

  resendSecondsRemaining(): number {
    return Math.max(0, Math.ceil((this.resendAvailableAt - Date.now()) / 1000));
  }

  async verifyPasswordRecoveryCode(code: string): Promise<void> {
    const email = this.recoveryEmail();
    if (!email) throw new Error('Recovery flow is not initialized');
    const response = await this.post<{ authorization: string }>('password-resets/otp/verify', { email, code });
    this.recoveryAuthorization.set(response.authorization);
  }

  hasRecoveryAuthorization(): boolean {
    return this.recoveryAuthorization() !== null;
  }

  async completePasswordRecovery(newPassword: string, passwordConfirmation: string): Promise<void> {
    const authorization = this.recoveryAuthorization();
    if (!authorization) throw new Error('Recovery authorization is not available');
    await this.exclusive(async () => {
      await this.post<void>('password-resets/confirm', { authorization, newPassword, passwordConfirmation });
      this.recoveryAuthorization.set(null);
      this.recoveryEmail.set(null);
      this.invalidate();
    });
  }

  async login(email: string, password: string): Promise<void> {
    const epoch = this.sharedEpoch();
    await this.exclusive(async () => {
      this.requireEpoch(epoch);
      this.invalidate();
      const response = await this.post<Access>('login', { email, password });
      this.publish(true);
      this.credential.set(response);
    });
  }

  restore(): Promise<boolean> {
    if (this.accessToken()) return Promise.resolve(true);
    if (this.pending) return this.pending;
    return this.restored ? Promise.resolve(false) : this.refresh();
  }

  refresh(): Promise<boolean> {
    if (!this.pending) {
      const epoch = this.epoch;
      const expected = this.sessionContext()?.sessionId;
      this.pending = this.exclusive(async () => {
        if (epoch !== this.sharedEpoch() || epoch?.startsWith('blocked:')) return false;
        try {
          const response = await this.post<Access>('refresh', {}, expected);
          if (epoch !== this.sharedEpoch() || (expected && expected !== response.sessionId)) {
            return false;
          }
          this.credential.set(response);
          return true;
        } catch {
          if (epoch === this.sharedEpoch()) this.invalidate();
          return false;
        }
      }).catch(() => false).finally(() => {
        this.pending = undefined;
        this.restored = true;
      });
    }
    return this.pending;
  }

  async logout(): Promise<void> {
    const epoch = this.epoch;
    const expected = this.sessionContext()?.sessionId;
    await this.exclusive(async () => {
      this.requireEpoch(epoch);
      this.invalidate();
      await this.post<void>('logout', {}, expected);
    });
  }

  async revoke(id: string, current: boolean): Promise<void> {
    const epoch = this.epoch;
    await this.exclusive(async () => {
      this.requireEpoch(epoch);
      await this.prepareCsrf();
      await firstValueFrom(this.http.delete('/api/v1/auth/sessions/' + encodeURIComponent(id), { timeout: 10_000 }));
      if (current) this.invalidate();
    });
  }

  async completePasswordChange(endpoint: 'password-resets/confirm' | 'password-change', body: object): Promise<void> {
    const epoch = this.epoch;
    await this.exclusive(async () => {
      this.requireEpoch(epoch);
      await this.post<void>(endpoint, body);
      this.invalidate();
    });
  }

  list(): Promise<SessionView[]> {
    return firstValueFrom(this.http.get<SessionView[]>('/api/v1/auth/sessions'));
  }

  private async post<T>(endpoint: string, body: object, expected?: string): Promise<T> {
    await this.prepareCsrf();
    const headers = expected ? { 'X-Session-ID': expected } : undefined;
    return firstValueFrom(this.http.post<T>('/api/v1/auth/' + endpoint, body, { headers, timeout: 10_000 }));
  }

  private prepareCsrf(): Promise<void> {
    if (!this.csrf) {
      this.csrf = firstValueFrom(this.http.get<void>('/api/v1/auth/csrf', { timeout: 10_000 }))
        .finally(() => this.csrf = undefined);
    }
    return this.csrf;
  }

  private sharedEpoch(): string | null {
    try {
      return localStorage.getItem(EPOCH_KEY);
    } catch {
      return 'blocked:storage-unavailable';
    }
  }

  private publish(canRestore: boolean): void {
    const epoch = (canRestore ? 'active:' : 'blocked:') + crypto.randomUUID();
    localStorage.setItem(EPOCH_KEY, epoch);
    this.epoch = epoch;
    this.channel?.postMessage('session-changed');
  }

  private invalidate(): void {
    this.credential.set(null);
    this.restored = true;
    this.publish(false);
  }

  private requireEpoch(epoch: string | null): void {
    if (epoch !== this.sharedEpoch()) throw new Error('The browser session changed');
  }

  private async exclusive<T>(operation: () => Promise<T>): Promise<T> {
    if (!navigator.locks || this.sharedEpoch() === 'blocked:storage-unavailable') {
      throw new Error('Browser session coordination is unavailable');
    }
    return await navigator.locks.request('licitahub-session', operation);
  }
}
