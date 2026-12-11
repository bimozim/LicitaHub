import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, OnInit, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { timeout } from 'rxjs';

interface StatusResponse {
  status: 'ok';
}

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [MatButtonModule, MatCardModule],
  templateUrl: './status.html',
})
export class Status implements OnInit {
  private readonly http = inject(HttpClient);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly state = signal<'loading' | 'success' | 'error'>('loading');

  ngOnInit(): void {
    this.checkStatus();
  }

  protected checkStatus(): void {
    this.state.set('loading');
    this.http
      .get<StatusResponse>('/api/v1/status')
      .pipe(timeout(5000), takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (response) => this.state.set(response?.status === 'ok' ? 'success' : 'error'),
        error: () => this.state.set('error'),
      });
  }
}
