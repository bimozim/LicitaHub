import { Injectable, signal } from '@angular/core';

@Injectable({ providedIn: 'root' })
export class TenantContext {
  private readonly selected = signal<string | null>(null);
  readonly businessId = this.selected.asReadonly();

  select(id: string | null): void { this.selected.set(id); }
}
