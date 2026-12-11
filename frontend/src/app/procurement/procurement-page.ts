import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { CurrencyPipe, DatePipe, DecimalPipe } from '@angular/common';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { firstValueFrom } from 'rxjs';
import { BusinessWorkspace } from '../business/business-workspace';
import { FieldHelp } from '../business/field-help';

interface ProcurementSummary {
  id: string; controlNumber: string; purchaseNumber: string | null; year: number; modalityId: number;
  modality: string; status: string | null; object: string; organization: string | null; municipality: string | null;
  uf: string | null; estimatedTotal: number | null; proposalOpenAt: string | null; proposalCloseAt: string | null;
  publishedOn: string | null; sourceUrl: string | null; fetchedAt: string;
}
interface ProcurementItem {
  number: number; type: string | null; description: string; quantity: number | null; unit: string | null;
  estimatedUnitValue: number | null; totalValue: number | null; budgetConfidential: boolean; status: string | null; judgmentCriterion: string | null;
}
interface ProcurementDocument { sequence: number; type: string | null; title: string | null; publishedOn: string | null; url: string | null; }
interface ProcurementDetail {
  procurement: ProcurementSummary; supplementaryInfo: string | null; legalBasis: string | null;
  items: ProcurementItem[]; documents: ProcurementDocument[]; officialPortalUrl: string; stale: boolean;
}
interface SyncStatus {
  state: 'IDLE' | 'QUEUED' | 'PROCESSING' | 'RETRY_WAIT' | 'COMPLETED' | 'FAILED';
  nextPage: number; totalPages: number | null; importedRecords: number; catalogRecords: number;
  updatedAt: string | null; completedAt: string | null; nextAttemptAt: string | null; canRequestSync: boolean;
}
interface Page { items: ProcurementSummary[]; total: number; page: number; size: number; referenceDate: string; syncedRecords: number; stale: boolean; sync: SyncStatus; }

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-procurement-page',
  imports: [FormsModule, DatePipe, DecimalPipe, CurrencyPipe, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule, FieldHelp],
  templateUrl: './procurement-page.html',
  styleUrl: './procurement-page.scss',
})
export class ProcurementPage {
  private readonly http = inject(HttpClient);
  protected readonly router = inject(Router);
  protected readonly workspace = inject(BusinessWorkspace);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly detailBusy = signal(false);
  protected readonly simulationBusy = signal(false);
  protected readonly opportunityBusy = signal(false);
  protected readonly pageData = signal<Page | null>(null);
  protected readonly syncStatus = signal<SyncStatus | null>(null);
  protected readonly syncRequestBusy = signal(false);
  protected readonly syncNotice = signal('');
  protected readonly selected = signal<ProcurementDetail | null>(null);
  protected searchText = '';
  protected modality = 6;
  protected uf = '';
  protected page = 0;
  protected readonly size = 12;
  protected readonly modalities = [
    { id: 1, name: 'Leilão - Eletrônico' }, { id: 2, name: 'Diálogo Competitivo' },
    { id: 3, name: 'Concurso' }, { id: 4, name: 'Concorrência - Eletrônica' },
    { id: 5, name: 'Concorrência - Presencial' }, { id: 6, name: 'Pregão - Eletrônico' },
    { id: 7, name: 'Pregão - Presencial' }, { id: 8, name: 'Dispensa de Licitação' },
    { id: 9, name: 'Inexigibilidade' }, { id: 10, name: 'Manifestação de Interesse' },
    { id: 11, name: 'Pré-qualificação' }, { id: 12, name: 'Credenciamento' }, { id: 13, name: 'Leilão - Presencial' },
  ];
  protected readonly states = ['', 'AC','AL','AP','AM','BA','CE','DF','ES','GO','MA','MT','MS','MG','PA','PB','PR','PE','PI','RJ','RN','RS','RO','RR','SC','SP','SE','TO'];

  private syncPoll?: ReturnType<typeof setTimeout>;

  constructor() {
    void this.workspace.load().catch(() => undefined);
    void this.loadSyncStatus();
    inject(DestroyRef).onDestroy(() => { if (this.syncPoll) clearTimeout(this.syncPoll); });
  }

  protected async search(page = 0): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true); this.error.set(''); this.page = page; this.selected.set(null);
    try {
      const params: Record<string, string | number> = { modality: this.modality, search: this.searchText.trim(), page, size: this.size };
      if (this.uf) params['uf'] = this.uf;
      const result = await firstValueFrom(this.http.get<Page>('/api/v1/procurements', { params }));
      this.pageData.set(result);
      this.syncStatus.set(result.sync);
      this.pollIfActive();
    } catch (failure) {
      const status = failure instanceof HttpErrorResponse ? failure.status : 0;
      this.error.set(status === 503
        ? 'O serviço público do PNCP está temporariamente indisponível. Tente novamente em instantes.'
        : 'Não foi possível consultar o catálogo do PNCP. Confira os filtros e tente novamente.');
    } finally { this.busy.set(false); }
  }

  protected async requestSync(): Promise<void> {
    if (this.syncRequestBusy() || !this.syncStatus()?.canRequestSync) return;
    this.syncRequestBusy.set(true); this.syncNotice.set(''); this.error.set('');
    try {
      const status = await firstValueFrom(this.http.post<SyncStatus>('/api/v1/admin/pncp/synchronizations', {
        modality: this.modality, uf: this.uf || null,
      }));
      this.syncStatus.set(status);
      this.syncNotice.set('Atualização solicitada. A pesquisa continua disponível enquanto o catálogo é processado.');
      this.pollIfActive();
    } catch (failure) {
      const code = failure instanceof HttpErrorResponse ? failure.status : 0;
      this.error.set(code === 429 ? 'Aguarde o intervalo de segurança antes de solicitar outra atualização.'
        : code === 403 ? 'A atualização manual está restrita à administração da plataforma.'
          : 'Não foi possível solicitar a atualização do catálogo. Os dados locais continuam disponíveis.');
    } finally { this.syncRequestBusy.set(false); }
  }

  private async loadSyncStatus(): Promise<void> {
    try {
      const params: Record<string, string | number> = { modality: this.modality };
      if (this.uf) params['uf'] = this.uf;
      this.syncStatus.set(await firstValueFrom(this.http.get<SyncStatus>('/api/v1/procurements/sync-status', { params })));
      this.pollIfActive();
    } catch { /* Keep the locally searchable catalogue usable if status is unavailable. */ }
  }

  private pollIfActive(): void {
    if (this.syncPoll) clearTimeout(this.syncPoll);
    const state = this.syncStatus()?.state;
    if (state !== 'QUEUED' && state !== 'PROCESSING' && state !== 'RETRY_WAIT') return;
    this.syncPoll = setTimeout(() => void this.loadSyncStatus(), 5000);
  }

  protected async open(row: ProcurementSummary): Promise<void> {
    if (this.detailBusy()) return;
    this.detailBusy.set(true); this.error.set(''); this.selected.set(null);
    try { this.selected.set(await firstValueFrom(this.http.get<ProcurementDetail>('/api/v1/procurements/' + row.id))); }
    catch (failure) {
      this.error.set(failure instanceof HttpErrorResponse && failure.status === 503
        ? 'O PNCP não respondeu ao carregar itens e documentos. Tente novamente mais tarde.'
        : 'Não foi possível carregar os detalhes desta contratação.');
    } finally { this.detailBusy.set(false); }
  }

  protected async simulate(): Promise<void> {
    const item = this.selected(); const active = this.workspace.activeWorkspace();
    if (!item || !active || this.simulationBusy()) return;
    this.simulationBusy.set(true); this.error.set('');
    try {
      const created = await firstValueFrom(this.http.post<{ summary: { id: string } }>(
        `/api/v1/workspaces/${active.id}/simulations/from-procurement/${item.procurement.id}`, {}));
      await this.router.navigate(['/simulador'], { queryParams: { simulation: created.summary.id } });
    } catch (failure) {
      const status = failure instanceof HttpErrorResponse ? failure.status : 0;
      this.error.set(status === 403 ? 'Seu perfil não permite criar simulações neste espaço.'
        : 'Não foi possível iniciar a simulação. Verifique seu espaço de trabalho e tente novamente.');
    } finally { this.simulationBusy.set(false); }
  }

  protected async createOpportunity(itemKey?:string):Promise<void>{
    const item=this.selected();const active=this.workspace.activeWorkspace();if(!item||!active||this.opportunityBusy())return;
    this.opportunityBusy.set(true);this.error.set('');
    try{const result=await firstValueFrom(this.http.post<{summary:{id:string}}>(`/api/v1/workspaces/${active.id}/opportunities/from-procurement/${item.procurement.id}`,{},
      {params:itemKey?{itemKey}:{}}));
      await this.router.navigate(['/oportunidades',result.summary.id]);
    }catch(failure){this.error.set(failure instanceof HttpErrorResponse&&failure.status===409?'Esta contratação já possui uma oportunidade neste espaço. Consulte o quadro.':'Não foi possível criar a oportunidade. Verifique suas permissões e tente novamente.');}
    finally{this.opportunityBusy.set(false);}
  }

  protected pageCount(): number { const data = this.pageData(); return data ? Math.max(1, Math.ceil(data.total / data.size)) : 1; }
  protected syncLabel(state: SyncStatus['state']): string {
    return ({ IDLE: 'Aguardando a primeira sincronização automática', QUEUED: 'Na fila de processamento',
      PROCESSING: 'Atualizando em segundo plano', RETRY_WAIT: 'Aguardando nova tentativa',
      COMPLETED: 'Catálogo atualizado', FAILED: 'Sincronização interrompida' })[state];
  }
}
