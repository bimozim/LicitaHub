import { HttpClient, HttpParams } from '@angular/common/http';
import { computed, inject, Injectable, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { TenantContext } from './tenant-context';

const ACTIVE_WORKSPACE_KEY = 'licitahub.active-workspace';

export interface MembershipView {
  businessId: string; cnpj: string | null; legalName: string; tradeName: string | null; role: string; state: string;
}
export interface WorkspaceView { id: string; type: 'PERSONAL' | 'BUSINESS' | 'DEMO'; name: string; role: string; businessId: string | null; cnpj: string | null; }
interface WorkspaceList { items: WorkspaceView[]; demoEnabled: boolean; }
export interface CompanyView {
  id: string; cnpj: string; legalName: string; tradeName: string | null; stateRegistration: string | null;
  companySize: string | null; legalNature: string | null; mainCnae: string | null; secondaryCnaes: string[];
  segments: string[]; commercialEmail: string | null; phone: string | null; postalCode: string | null;
  street: string | null; streetNumber: string | null; addressComplement: string | null; district: string | null;
  municipality: string | null; stateCode: string | null; internalStatus: string; createdAt: string; updatedAt: string; version: number;
  workspaceKind: 'BUSINESS' | 'DEMO';
}
export interface BusinessDashboard {
  company: CompanyView; activeMembers: number; pendingInvitations: number;
  missingProfileFields: string[]; recentActivity: { action: string; occurredAt: string }[];
}
export interface BusinessMember { userId: string; email: string; role: string; state: string; joinedAt: string; }
export interface BusinessPage<T> { items: T[]; total: number; page: number; pageSize: number; }
export interface BusinessInvitation { id: string; email: string; role: string; status: string; createdAt: string; lastSentAt: string; expiresAt: string; expired: boolean; }
export interface CompanyInput {
  legalName: string; tradeName?: string; cnpj: string; stateRegistration?: string; companySize?: string; legalNature?: string;
  mainCnae?: string; secondaryCnaes?: string[]; segments?: string[]; commercialEmail?: string; phone?: string;
  postalCode?: string; street?: string; streetNumber?: string; addressComplement?: string; district?: string;
  municipality?: string; stateCode?: string; version?: number;
}

@Injectable({ providedIn: 'root' })
export class BusinessWorkspace {
  private readonly http = inject(HttpClient);
  private readonly tenant = inject(TenantContext);
  readonly memberships = signal<MembershipView[]>([]);
  readonly workspaces = signal<WorkspaceView[]>([]);
  readonly demoEnabled = signal(false);
  private readonly selectedWorkspaceId = signal<string | null>(null);
  readonly activeWorkspace = computed(() => this.workspaces().find(item => item.id === this.selectedWorkspaceId()) ?? null);
  readonly personalWorkspace = computed(() => this.workspaces().find(item => item.type === 'PERSONAL') ?? null);
  readonly activeBusinessId = this.tenant.businessId;
  readonly activeMembership = computed(() => this.memberships().find(item => item.businessId === this.activeBusinessId()) ?? null);
  private pending?: Promise<WorkspaceView[]>;
  private loaded = false;
  private pendingInvitationToken = signal<string | null>(null);

  async load(force = false): Promise<WorkspaceView[]> {
    if (this.loaded && !force) return this.workspaces();
    if (!this.pending) {
      this.pending = firstValueFrom(this.http.get<WorkspaceList>('/api/v1/workspaces', { timeout: 10_000 }))
        .then(({ items, demoEnabled }) => {
          this.workspaces.set(items);
          this.demoEnabled.set(demoEnabled);
          this.memberships.set(items.filter(item => item.businessId !== null).map(item => ({
            businessId: item.businessId!, cnpj: item.cnpj, legalName: item.name, tradeName: null,
            role: item.role, state: 'ACTIVE',
          })));
          const selected = this.selectedWorkspaceId() ?? this.readSelectedWorkspace();
          const target = items.find(item => item.id === selected) ?? items.find(item => item.type === 'PERSONAL') ?? items[0];
          if (target) this.selectWorkspace(target.id);
          this.loaded = true;
          return items;
        }).finally(() => this.pending = undefined);
    }
    return this.pending;
  }

  selectWorkspace(id: string): void {
    const workspace = this.workspaces().find(item => item.id === id);
    if (!workspace) throw new Error('Workspace is unavailable');
    this.selectedWorkspaceId.set(id);
    this.storeSelectedWorkspace(id);
    this.tenant.select(workspace.type === 'PERSONAL' ? null : workspace.businessId);
  }

  select(id: string): void { this.selectWorkspace(id); }

  clear(): void {
    this.memberships.set([]); this.workspaces.set([]); this.demoEnabled.set(false);
    this.selectedWorkspaceId.set(null); this.tenant.select(null); this.loaded = false;
    try { sessionStorage.removeItem(ACTIVE_WORKSPACE_KEY); } catch { /* Storage may be unavailable. */ }
  }

  async createDemo(): Promise<WorkspaceView> {
    const result = await firstValueFrom(this.http.post<WorkspaceView>('/api/v1/workspaces/demo', {}, { timeout: 15_000 }));
    await this.load(true);
    this.selectWorkspace(result.id);
    return result;
  }

  async personalDashboard(id: string): Promise<void> {
    await firstValueFrom(this.http.get(`/api/v1/workspaces/${id}/dashboard`, { timeout: 10_000 }));
  }

  async create(input: CompanyInput): Promise<CompanyView> {
    const result = await firstValueFrom(this.http.post<CompanyView>('/api/v1/businesses', input, { timeout: 15_000 }));
    await this.load(true);
    this.select(result.id);
    return result;
  }

  async getCompany(id = this.requiredBusinessId()): Promise<CompanyView> {
    return firstValueFrom(this.http.get<CompanyView>(`/api/v1/businesses/${id}`, { timeout: 10_000 }));
  }

  async updateCompany(input: CompanyInput, id = this.requiredBusinessId()): Promise<CompanyView> {
    return firstValueFrom(this.http.put<CompanyView>(`/api/v1/businesses/${id}`, input, { timeout: 15_000 }));
  }

  async dashboard(): Promise<BusinessDashboard> {
    const id = this.requiredBusinessId();
    return firstValueFrom(this.http.get<BusinessDashboard>(`/api/v1/businesses/${id}/dashboard`, { timeout: 10_000 }));
  }

  async members(filters: { search?: string; role?: string; state?: string; page?: number; pageSize?: number } = {}): Promise<BusinessPage<BusinessMember>> {
    let params = new HttpParams();
    for (const [key, value] of Object.entries(filters)) if (value !== undefined && value !== '') params = params.set(key, value);
    return firstValueFrom(this.http.get<BusinessPage<BusinessMember>>(`/api/v1/businesses/${this.requiredBusinessId()}/members`, { params, timeout: 10_000 }));
  }

  async invitations(): Promise<BusinessInvitation[]> {
    return firstValueFrom(this.http.get<BusinessInvitation[]>(`/api/v1/businesses/${this.requiredBusinessId()}/invitations`, { timeout: 10_000 }));
  }

  async invite(email: string, role: string): Promise<BusinessInvitation> {
    return firstValueFrom(this.http.post<BusinessInvitation>(`/api/v1/businesses/${this.requiredBusinessId()}/invitations`, { email, role }, { timeout: 10_000 }));
  }

  async setRole(userId: string, role: string): Promise<void> {
    await firstValueFrom(this.http.put<void>(`/api/v1/businesses/${this.requiredBusinessId()}/members/${userId}/role`, { role }, { timeout: 10_000 }));
  }

  async setMemberActive(userId: string, active: boolean): Promise<void> {
    await firstValueFrom(this.http.patch<void>(`/api/v1/businesses/${this.requiredBusinessId()}/members/${userId}/state?active=${active}`, null, { timeout: 10_000 }));
  }

  async removeMember(userId: string): Promise<void> {
    await firstValueFrom(this.http.delete<void>(`/api/v1/businesses/${this.requiredBusinessId()}/members/${userId}`, { timeout: 10_000 }));
  }

  async transferOwnership(userId: string): Promise<void> {
    await firstValueFrom(this.http.post<void>(`/api/v1/businesses/${this.requiredBusinessId()}/ownership`, { userId }, { timeout: 10_000 }));
    await this.load(true);
  }

  async cancelInvitation(id: string): Promise<void> {
    await firstValueFrom(this.http.delete<void>(`/api/v1/businesses/${this.requiredBusinessId()}/invitations/${id}`, { timeout: 10_000 }));
  }

  async resendInvitation(id: string): Promise<BusinessInvitation> {
    return firstValueFrom(this.http.post<BusinessInvitation>(`/api/v1/businesses/${this.requiredBusinessId()}/invitations/${id}/resend`, {}, { timeout: 10_000 }));
  }

  setPendingInvitationToken(token: string | null): void { this.pendingInvitationToken.set(token); }
  invitationToken(): string | null { return this.pendingInvitationToken(); }

  async acceptInvitation(token: string): Promise<{ businessId: string; legalName: string; role: string }> {
    const result = await firstValueFrom(this.http.post<{ businessId: string; legalName: string; role: string }>(
      '/api/v1/business-invitations/accept', { token }, { timeout: 10_000 }));
    this.setPendingInvitationToken(null);
    await this.load(true);
    this.select(result.businessId);
    return result;
  }

  private requiredBusinessId(): string {
    const id = this.activeBusinessId();
    if (!id) throw new Error('No active business tenant');
    return id;
  }

  private readSelectedWorkspace(): string | null {
    try { return sessionStorage.getItem(ACTIVE_WORKSPACE_KEY); } catch { return null; }
  }

  private storeSelectedWorkspace(id: string): void {
    try { sessionStorage.setItem(ACTIVE_WORKSPACE_KEY, id); } catch { /* Server authorization remains authoritative. */ }
  }
}
