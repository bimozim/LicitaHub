import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatTooltipModule } from '@angular/material/tooltip';
import { Router, RouterLink } from '@angular/router';
import { BusinessWorkspace } from './business-workspace';
import { cnpjValidator } from './cnpj-validator';

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-onboarding-page',
  imports: [ReactiveFormsModule, MatButtonModule, MatCardModule, MatFormFieldModule, MatInputModule, MatTooltipModule, RouterLink],
  template: `<main class="onboarding"><header class="onboarding-header"><a routerLink="/dashboard" class="back" mat-icon-button matTooltip="Voltar ao LicitaHub" aria-label="Voltar ao LicitaHub"><svg aria-hidden="true" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m15 18-6-6 6-6"/><path d="M9 12h12"/></svg></a><a routerLink="/dashboard" class="brand">LicitaHub</a></header>
    <p class="eyebrow">SEU ESPAÇO DE TRABALHO</p><h1>Como deseja continuar?</h1>
    <p class="intro">Uma empresa não é necessária para usar o LicitaHub. Você pode começar no espaço pessoal e cadastrar uma empresa depois.</p>
    <div class="options">
      <mat-card appearance="outlined"><mat-card-content><h2>Espaço pessoal</h2><p>Explore a estrutura do LicitaHub sem informar CNPJ.</p>
        <button mat-flat-button type="button" [disabled]="busy()" (click)="continuePersonal()">Continuar sem empresa</button></mat-card-content></mat-card>
      <mat-card appearance="outlined"><mat-card-content><h2>Participar de uma empresa</h2><p>Aceite o convite enviado ao seu e-mail pela empresa.</p>
        <a mat-flat-button routerLink="/aceitar-convite">Aceitar convite</a></mat-card-content></mat-card>
      @if (workspace.demoEnabled()) { <mat-card appearance="outlined" class="demo"><mat-card-content><h2>Explorar ambiente de demonstração</h2><span class="badge">DEMONSTRAÇÃO</span><p>Teste a gestão empresarial em dados isolados. Convites para destinatários reais ficam bloqueados.</p>
        <button mat-flat-button type="button" [disabled]="busy()" (click)="startDemo()">Acessar demonstração</button></mat-card-content></mat-card> }
      @if (workspace.workspaces().length > 1) { <mat-card appearance="outlined"><mat-card-content><h2>Meus outros espaços</h2><p>Alterne para uma empresa da qual você já participa.</p>
        <div class="actions">@for (item of workspace.workspaces(); track item.id) { @if (item.type !== 'PERSONAL') { <button mat-flat-button type="button" [disabled]="busy()" (click)="openWorkspace(item.id)">{{item.type === 'DEMO' ? 'Demonstração' : item.name}} · {{item.role}}</button> } }</div>
      </mat-card-content></mat-card> }
      <mat-card appearance="outlined"><mat-card-content><h2>Cadastrar minha empresa</h2><p>Informe os dados de uma empresa que você está autorizado a representar.</p>
        <button mat-flat-button type="button" (click)="toggleCompanyForm()">{{showCompanyForm() ? 'Fechar cadastro' : 'Começar cadastro'}}</button></mat-card-content></mat-card>
    </div>
    @if (showCompanyForm()) { <mat-card appearance="outlined" class="company-form"><mat-card-content><h2>Dados iniciais da empresa</h2><form [formGroup]="form" (ngSubmit)="submit()" novalidate>
      <mat-form-field appearance="outline"><mat-label>Razão social</mat-label><input matInput formControlName="legalName" autocomplete="organization"><mat-error>Informe a razão social.</mat-error></mat-form-field>
      <mat-form-field appearance="outline"><mat-label>CNPJ</mat-label><input matInput formControlName="cnpj" inputmode="text" autocomplete="off" maxlength="18"><mat-hint>Informe o CNPJ válido da empresa.</mat-hint><mat-error>Informe um CNPJ válido.</mat-error></mat-form-field>
      @if (error()) { <p role="alert" class="error">{{error()}}</p> }
      <button mat-flat-button type="submit" [disabled]="busy()">{{busy() ? 'Criando…' : 'Criar empresa e continuar'}}</button>
    </form></mat-card-content></mat-card> }
    </main>`,
  styles: `:host{display:block;color:var(--lh-t)}.onboarding{max-width:980px;min-height:100vh;margin:0 auto;padding:0 24px 32px}.onboarding-header{position:sticky;z-index:3;top:0;display:flex;align-items:center;gap:10px;min-height:62px;margin:0 -24px;padding:6px 20px;border-bottom:1px solid var(--lh-b);background:var(--lh-s)}.brand{font-size:20px;font-weight:750;color:var(--lh-a);text-decoration:none}.back{display:grid;place-items:center;width:44px;height:44px;border-radius:50%;color:var(--lh-m);text-decoration:none}.back:hover{background:var(--lh-soft);color:var(--lh-p)}.eyebrow{margin:34px 0 8px;color:var(--lh-a);font-size:11px;font-weight:750;letter-spacing:.12em}h1{margin:0;color:var(--lh-t);font-size:clamp(28px,5vw,38px)}.intro{max-width:680px;color:var(--lh-m);line-height:1.6;margin:12px 0 24px}.options{display:grid;grid-template-columns:repeat(auto-fit,minmax(230px,1fr));gap:14px}.options mat-card,.company-form{border-color:var(--lh-b);border-radius:14px;background:var(--lh-s);color:var(--lh-t)}.options mat-card-content,.company-form mat-card-content{display:grid;align-content:start;gap:12px;padding:22px}.options h2,.company-form h2{margin:0;color:var(--lh-t);font-size:17px}.options p{margin:0;color:var(--lh-m);line-height:1.5;font-size:13px}.demo{background:color-mix(in srgb,var(--lh-a) 5%,var(--lh-s))!important}.badge{width:max-content;padding:4px 7px;border-radius:4px;background:color-mix(in srgb,var(--lh-a) 15%,var(--lh-s));color:var(--lh-a);font-size:9px;font-weight:800;letter-spacing:.08em}.options mat-card-content{display:flex;flex:1;flex-direction:column;align-items:stretch}.options mat-card-content>button,.options mat-card-content>a,.options .actions{margin-top:auto}.options .actions{display:grid;gap:8px}.options :is(button,a){min-height:2.75rem;height:auto;padding:8px 16px;border-radius:12px;overflow-wrap:anywhere}.options :is(button,a):focus-visible{outline:3px solid var(--mat-sys-primary);outline-offset:2px}.company-form{margin-top:16px}form{display:grid;gap:10px;max-width:540px}.error{color:var(--lh-err)}@media(max-width:600px){.onboarding{padding:0 16px 24px}.onboarding-header{margin:0 -16px;padding-inline:12px}.options{grid-template-columns:1fr}}`,
})
export class OnboardingPage {
  protected readonly workspace = inject(BusinessWorkspace);
  private readonly router = inject(Router);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly showCompanyForm = signal(false);
  protected readonly form = inject(FormBuilder).nonNullable.group({
    legalName: ['', [Validators.required, Validators.minLength(2), Validators.maxLength(200)]],
    cnpj: ['', [Validators.required, Validators.minLength(14), Validators.maxLength(18), cnpjValidator]],
  });

  constructor() { void this.workspace.load().catch(() => this.error.set('Não foi possível carregar seus espaços. Atualize a página para tentar novamente.')); }

  protected toggleCompanyForm(): void { this.showCompanyForm.update(value => !value); }

  protected async continuePersonal(): Promise<void> {
    this.busy.set(true); this.error.set('');
    try {
      const workspaces = await this.workspace.load();
      const personal = workspaces.find(item => item.type === 'PERSONAL');
      if (!personal) throw new Error('Personal workspace unavailable');
      this.workspace.selectWorkspace(personal.id);
      await this.router.navigateByUrl('/dashboard');
    } catch { this.error.set('Não foi possível abrir seu espaço pessoal. Tente novamente.'); }
    finally { this.busy.set(false); }
  }

  protected async startDemo(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true); this.error.set('');
    try { await this.workspace.createDemo(); await this.router.navigateByUrl('/dashboard'); }
    catch { this.error.set('O ambiente de demonstração não está disponível. Tente novamente.'); }
    finally { this.busy.set(false); }
  }

  protected async openWorkspace(id: string): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true); this.error.set('');
    try { await this.workspace.load(); this.workspace.selectWorkspace(id); await this.router.navigateByUrl('/dashboard'); }
    catch { this.error.set('Não foi possível abrir esse espaço. Atualize os dados e tente novamente.'); }
    finally { this.busy.set(false); }
  }

  protected async submit(): Promise<void> {
    if (this.busy()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.busy.set(true); this.error.set('');
    try {
      await this.workspace.create(this.form.getRawValue());
      await this.router.navigateByUrl('/dashboard');
    } catch { this.error.set('Não foi possível criar a empresa. Verifique os dados ou se o CNPJ já está cadastrado.'); }
    finally { this.busy.set(false); }
  }
}
