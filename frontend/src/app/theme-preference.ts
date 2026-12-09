import { DOCUMENT } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { inject, Injectable, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

export type ThemeMode = 'light' | 'dark' | 'system';
export interface AccountProfile { id: string; email: string; state: 'ACTIVE' | 'PENDING' | 'DISABLED' | string; }

@Injectable({ providedIn: 'root' })
export class ThemePreference {
  private readonly http = inject(HttpClient);
  private readonly document = inject(DOCUMENT);
  private readonly modeSignal = signal<ThemeMode>('light');
  private readonly profileSignal = signal<AccountProfile | null>(null);
  private readonly readySignal = signal(false);
  private media?: MediaQueryList;
  private mediaListener?: (event: MediaQueryListEvent) => void;
  private loading?: Promise<void>;

  readonly mode = this.modeSignal.asReadonly();
  readonly profile = this.profileSignal.asReadonly();
  readonly ready = this.readySignal.asReadonly();

  initialize(): Promise<void> {
    if (this.readySignal()) return Promise.resolve();
    if (!this.loading) {
      this.loading = firstValueFrom(this.http.get<AccountProfile>('/api/v1/auth/me', { timeout: 8000 }))
        .then((profile) => {
          this.profileSignal.set(profile);
          this.modeSignal.set(this.read(profile.id));
        })
        .catch(() => {
          this.profileSignal.set(null);
          this.modeSignal.set('light');
        })
        .finally(() => {
          this.apply();
          this.readySignal.set(true);
          this.loading = undefined;
        });
    }
    return this.loading;
  }

  setMode(mode: ThemeMode): void {
    this.modeSignal.set(mode);
    const id = this.profileSignal()?.id;
    if (id) {
      try { localStorage.setItem(this.key(id), mode); } catch { /* Theme remains active for this page. */ }
    }
    this.apply();
  }

  resetForAnonymous(): void {
    this.profileSignal.set(null);
    this.modeSignal.set('light');
    this.readySignal.set(false);
    this.apply();
  }

  private read(id: string): ThemeMode {
    try {
      const value = localStorage.getItem(this.key(id));
      return value === 'dark' || value === 'system' || value === 'light' ? value : 'light';
    } catch { return 'light'; }
  }

  private key(id: string): string { return `licitahub.preference.${id}.theme`; }

  private apply(): void {
    const root = this.document.documentElement;
    root.dataset['themeMode'] = this.modeSignal();
    this.media?.removeEventListener('change', this.mediaListener!);
    this.media = undefined;
    if (this.modeSignal() === 'system' && typeof matchMedia !== 'undefined') {
      this.media = matchMedia('(prefers-color-scheme: dark)');
      this.mediaListener = () => root.dataset['systemDark'] = String(this.media?.matches ?? false);
      this.media.addEventListener('change', this.mediaListener);
      root.dataset['systemDark'] = String(this.media.matches);
    } else {
      delete root.dataset['systemDark'];
    }
  }
}
