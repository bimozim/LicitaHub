import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { BusinessWorkspace } from '../business/business-workspace';
import { FieldHelp } from '../business/field-help';
import {
  Details,
  emptyDetails,
  invalidStep,
  Mode,
  Saved,
  Status,
  Summary,
  templates,
} from './simulation-model';
import { SimulationResults } from './simulation-results';

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-simulator-page',
  imports: [FormsModule, MatButtonModule, DatePipe, RouterLink, SimulationResults, FieldHelp],
  templateUrl: './simulator-page.html',
  styleUrl: './simulator-page.scss',
})
export class SimulatorPage {
  protected readonly workspace = inject(BusinessWorkspace);
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  protected readonly templates = templates;
  protected readonly steps = [
    'Modalidade',
    'Dados da licitação',
    'Itens e lotes',
    'Custos e preços',
    'Propostas',
    'Resultado',
  ];
  protected readonly statuses = { DRAFT: 'Rascunho', READY: 'Calculada', ARCHIVED: 'Arquivada' };
  protected readonly busy = signal(true);
  protected readonly error = signal('');
  protected readonly notice = signal('');
  protected readonly step = signal(0);
  protected readonly history = signal<Summary[]>([]);
  protected readonly total = signal(0);
  protected readonly saved = signal<Saved | null>(null);
  protected readonly dirty = signal(false);
  protected search = '';
  protected filter: Status | '' = '';
  protected page = 0;
  protected readonly size = 12;
  protected mode: Mode = 'FICTIONAL';
  protected title = '';
  protected details: Details = emptyDetails();
  protected editing = false;
  protected templateIndex = '';
  protected lotName = '';
  protected selectedLot = '';
  protected lots: string[] = [];

  constructor() {
    void this.run(async () => {
      await this.workspace.load();
      await this.refresh();
      const procurementId = this.route.snapshot.queryParamMap.get('procurement');
      if (procurementId) {
        const created = await firstValueFrom(this.http.post<Saved>(
          this.url + '/from-procurement/' + encodeURIComponent(procurementId), {}));
        this.display(created);
        this.step.set(1);
        this.notice.set('Rascunho iniciado com os dados públicos desta contratação.');
        await this.router.navigate([], { relativeTo: this.route, queryParams: { simulation: created.summary.id }, replaceUrl: true });
      } else {
        const simulationId = this.route.snapshot.queryParamMap.get('simulation');
        if (simulationId) {
          const saved = await firstValueFrom(this.http.get<Saved>(this.url + '/' + encodeURIComponent(simulationId)));
          this.display(saved);
          this.step.set(saved.summary.status === 'DRAFT' ? 1 : 5);
        }
      }
    });
  }

  private get url() {
    const active = this.workspace.activeWorkspace();
    if (!active) throw new Error('workspace');
    return '/api/v1/workspaces/' + active.id + '/simulations';
  }
  protected get canWrite() {
    const active = this.workspace.activeWorkspace();
    return !!active && active.role !== 'VIEWER';
  }
  protected get readOnly() {
    return !this.canWrite || this.saved()?.summary.status === 'ARCHIVED';
  }

  private async run(action: () => Promise<void>) {
    this.busy.set(true);
    this.error.set('');
    try {
      await action();
    } catch (error) {
      const code = error instanceof HttpErrorResponse ? error.status : 0;
      this.error.set(
        code === 409
          ? 'Esta simulação mudou. Reabra a versão atual pelo histórico.'
          : code === 403
            ? 'Seu acesso não permite esta operação.'
            : code === 400
              ? 'Verifique os campos, os limites de valores e as casas decimais.'
              : 'Não foi possível concluir a operação. Tente novamente.',
      );
    } finally {
      this.busy.set(false);
    }
  }
  protected async list(page: number) {
    if (this.busy()) return;
    this.page = page;
    await this.run(() => this.refresh());
  }
  private async refresh() {
    const params = {
      search: this.search,
      page: this.page,
      size: this.size,
      ...(this.filter ? { status: this.filter } : {}),
    };
    const result = await firstValueFrom(
      this.http.get<{ items: Summary[]; total: number }>(this.url, { params }),
    );
    this.history.set(result.items);
    this.total.set(result.total);
  }
  protected start(mode: Mode) {
    this.saved.set(null);
    this.details = emptyDetails();
    this.mode = mode;
    this.title = '';
    this.templateIndex = '';
    this.editing = true;
    this.dirty.set(false);
    this.notice.set('');
    this.error.set('');
    this.resetLots();
    this.step.set(1);
  }
  protected mark() {
    this.dirty.set(true);
    this.notice.set('');
  }
  protected leave() {
    if (this.dirty() && !window.confirm('Descartar as alterações ainda não salvas?')) return;
    this.editing = false;
    this.step.set(0);
    this.dirty.set(false);
  }
  private display(row: Saved) {
    this.saved.set(row);
    this.title = row.summary.title;
    this.mode = row.summary.mode;
    this.details = structuredClone(row.details);
    this.editing = true;
    this.dirty.set(false);
    this.resetLots();
  }
  protected async open(row: Summary) {
    await this.run(async () => {
      this.display(await firstValueFrom(this.http.get<Saved>(this.url + '/' + row.id)));
      this.notice.set('');
      this.step.set(row.status === 'DRAFT' ? 1 : 5);
    });
  }
  protected applyTemplate() {
    if (this.templateIndex === '') return;
    const model = templates[Number(this.templateIndex)];
    if (
      this.details.items.length &&
      !window.confirm('Substituir os itens e condições pelo modelo fictício?')
    )
      return;
    if (!this.title.trim()) this.title = model.name;
    this.details.source = 'ILLUSTRATIVE_TEMPLATE';
    this.details.object = model.name;
    this.details.requirements = model.conditions;
    this.details.items = structuredClone(model.items);
    this.resetLots();
    this.mark();
  }
  private resetLots() {
    this.lots = [...new Set(this.details.items.map((i) => i.lot))];
    if (!this.lots.length) this.lots.push('Lote 1');
    this.selectedLot = this.lots[0];
    this.lotName = '';
  }
  protected addLot() {
    const name = this.lotName.trim();
    if (!name || this.details.items.length >= 100) return;
    this.selectedLot = name;
    if (!this.lots.includes(name)) this.lots.push(name);
    this.addItem();
    this.lotName = '';
  }
  protected addItem() {
    this.details.items.push({
      lot: this.selectedLot,
      name: '',
      quantity: 1,
      estimate: 0,
      unitCost: 0,
      offer: 0,
    });
    this.mark();
  }
  protected remove(index: number, kind: 'items' | 'competitors') {
    if (!window.confirm('Remover esta linha da simulação?')) return;
    this.details[kind].splice(index, 1);
    this.mark();
  }
  protected async save(status: 'DRAFT' | 'READY') {
    const prior = this.saved();
    if (this.busy() || this.readOnly) return;
    if (!this.title.trim()) {
      this.step.set(1);
      this.error.set('Informe um título para salvar.');
      return;
    }
    if (status === 'READY' && (!this.details.object.trim() || !this.details.procedure.trim())) {
      this.step.set(1);
      this.error.set('Informe a modalidade e o objeto para calcular o resultado.');
      return;
    }
    if (status === 'READY' && !this.details.items.length) {
      this.step.set(2);
      this.error.set('Inclua pelo menos um item para calcular o resultado.');
      return;
    }
    const invalid = invalidStep(this.details);
    if (invalid) {
      this.step.set(invalid.step);
      this.error.set(invalid.message);
      return;
    }
    await this.run(async () => {
      const body = {
        title: this.title,
        mode: this.mode,
        status,
        details: this.details,
        version: prior?.summary.version,
      };
      const url = this.url;
      this.display(
        await firstValueFrom(
          prior
            ? this.http.put<Saved>(url + '/' + prior.summary.id, body)
            : this.http.post<Saved>(url, body),
        ),
      );
      if (status === 'READY') this.step.set(5);
      this.notice.set(status === 'READY' ? 'Resultado calculado e salvo.' : 'Rascunho salvo.');
      await this.refresh();
    });
  }
  protected async duplicate(row: Summary) {
    await this.run(async () => {
      this.display(
        await firstValueFrom(this.http.post<Saved>(this.url + '/' + row.id + '/duplicate', {})),
      );
      this.step.set(1);
      this.notice.set('Cópia salva como rascunho.');
      await this.refresh();
    });
  }
  protected async createOpportunity():Promise<void>{const row=this.saved();const active=this.workspace.activeWorkspace();if(!row||!active||this.busy())return;
    await this.run(async()=>{const created=await firstValueFrom(this.http.post<{summary:{id:string}}>(
      `/api/v1/workspaces/${active.id}/opportunities/from-simulation/${row.summary.id}`,{}));
      await this.router.navigate(['/oportunidades',created.summary.id]);});
  }

  protected async archive(row: Summary) {
    if (!window.confirm('Arquivar esta simulação? Ela continuará disponível para consulta.'))
      return;
    await this.run(async () => {
      await firstValueFrom(
        this.http.post(this.url + '/' + row.id + '/archive', { version: row.version }),
      );
      this.notice.set('Simulação arquivada.');
      this.page = 0;
      await this.refresh();
    });
  }
}
