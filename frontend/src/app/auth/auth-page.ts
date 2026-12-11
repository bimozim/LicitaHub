import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AbstractControl, FormBuilder, ReactiveFormsModule, ValidationErrors, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';

import { AuthSession } from './auth-session';
import { BusinessWorkspace } from '../business/business-workspace';

const MIN_NEW_PASSWORD_LENGTH = 8;
const MAX_PASSWORD_LENGTH = 128;
const NON_BLANK_PASSWORD = /[^\u0009-\u000d\u001c-\u0020\u1680\u2000-\u2006\u2008-\u200a\u2028\u2029\u205f\u3000]/;
const PASSWORD_INPUT_VALIDATORS = [
  Validators.required, Validators.pattern(NON_BLANK_PASSWORD), Validators.minLength(MIN_NEW_PASSWORD_LENGTH),
  Validators.maxLength(MAX_PASSWORD_LENGTH),
];

function passwordConfirmationMatches(control: AbstractControl): ValidationErrors | null {
  if (!control.parent || !control.value) return null;
  return control.value === control.parent.get('password')?.value ? null : { passwordMismatch: true };
}

function newPasswordConfirmationMatches(control: AbstractControl): ValidationErrors | null {
  if (!control.parent || !control.value) return null;
  return control.value === control.parent.get('newPassword')?.value ? null : { passwordMismatch: true };
}

const COPY = {
  login: ['Acesse sua conta', 'Entre para continuar no LicitaHub.'],
  registration: ['Crie sua conta', 'Informe seu e-mail e defina sua senha.'],
  verification: ['Confirme seu e-mail', 'Confirme o endereço para ativar a conta e entrar com a senha cadastrada.'],
  resetRequest: ['Recupere sua conta', 'Informe o e-mail usado no cadastro.'],
  resetCode: ['Digite o código', 'Enviamos um código de quatro dígitos se houver uma conta elegível.'],
  reset: ['Defina uma nova senha', 'Confirme a nova senha para concluir a recuperação.'],
  change: ['Altere sua senha', 'A alteração encerra as sessões existentes.'],
} as const;
type Mode = keyof typeof COPY;

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [ReactiveFormsModule, MatButtonModule, MatFormFieldModule, MatInputModule, RouterLink],
  templateUrl: './auth-page.html',
  styleUrl: './auth-page.scss',
})
export class AuthPage {
  private readonly session = inject(AuthSession);
  private readonly businessWorkspace = inject(BusinessWorkspace);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly fb = inject(FormBuilder).nonNullable;
  private readonly token = this.route.snapshot.fragment ?? '';
  private submittedEmail = '';
  protected readonly mode = this.route.snapshot.data['mode'] as Mode;
  protected readonly copy = COPY[this.mode];
  protected readonly passwordLengthMessage = `Use de ${MIN_NEW_PASSWORD_LENGTH} a ${MAX_PASSWORD_LENGTH} caracteres.`;
  protected readonly busy = signal(false);
  protected readonly showPassword = signal(false);
  protected readonly showConfirmation = signal(false);
  protected readonly claimMode = signal(false);
  protected readonly error = signal('');
  protected readonly success = signal('');
  protected readonly notice = signal('');
  protected readonly resendSeconds = signal(0);
  protected readonly verificationResendSeconds = signal(0);
  protected readonly needsEmail = ['login', 'registration', 'resetRequest'].includes(this.mode);
  protected readonly needsPassword = ['login', 'registration'].includes(this.mode);
  protected readonly needsNewPassword = ['reset', 'change'].includes(this.mode);
  protected readonly needsCode = this.mode === 'resetCode';
  protected readonly needsCurrentPassword = this.mode === 'change';
  protected readonly requiresToken = this.mode === 'verification';
  protected readonly hasToken = /^[A-Za-z0-9_-]{43}$/.test(this.token);
  protected readonly form = this.fb.group({
    email: ['', this.needsEmail ? [Validators.required, Validators.email, Validators.maxLength(254)] : []],
    password: ['', this.needsPassword
      ? this.mode === 'login' ? [Validators.required, Validators.maxLength(MAX_PASSWORD_LENGTH)] : PASSWORD_INPUT_VALIDATORS
      : []],
    passwordConfirmation: ['', ['registration', 'reset'].includes(this.mode)
      ? [...PASSWORD_INPUT_VALIDATORS, this.mode === 'reset'
        ? newPasswordConfirmationMatches : passwordConfirmationMatches] : []],
    code: ['', this.needsCode ? [Validators.required, Validators.pattern(/^[0-9]{4}$/)] : []],
    currentPassword: ['', this.needsCurrentPassword ? [Validators.required, Validators.maxLength(MAX_PASSWORD_LENGTH)] : []],
    newPassword: ['', this.needsNewPassword ? PASSWORD_INPUT_VALIDATORS : []],
  });

  constructor() {
    if (this.mode === 'login' && history.state?.passwordResetSuccess === true) {
      this.notice.set('Senha redefinida. Entre com a nova senha.');
      history.replaceState({ ...history.state, passwordResetSuccess: false }, '');
    }
    if (this.mode === 'login' && history.state?.passwordChanged === true) {
      this.notice.set('Senha alterada. Entre novamente com a nova senha.');
      history.replaceState({ ...history.state, passwordChanged: false }, '');
    }
    if (this.mode === 'registration') {
      this.form.controls.password.valueChanges.subscribe(() =>
        this.form.controls.passwordConfirmation.updateValueAndValidity({ emitEvent: false }));
    }
    if (this.mode === 'login') {
      this.form.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.error.set(''));
    }
    if (this.mode === 'reset' || this.mode === 'verification') {
      this.form.controls.newPassword.valueChanges.subscribe(() =>
        this.form.controls.passwordConfirmation.updateValueAndValidity({ emitEvent: false }));
    }
    if (this.mode === 'resetCode') {
      this.resendSeconds.set(this.session.resendSecondsRemaining());
      const timer = window.setInterval(() => this.resendSeconds.set(this.session.resendSecondsRemaining()), 250);
      this.destroyRef.onDestroy(() => window.clearInterval(timer));
    }
    if (this.mode === 'registration') {
      this.updateVerificationCooldown();
      const timer = window.setInterval(() => this.updateVerificationCooldown(), 250);
      const sync = (event: StorageEvent) => {
        if (event.key === 'licitahub.verification-resend-until') this.updateVerificationCooldown();
      };
      window.addEventListener('storage', sync);
      this.destroyRef.onDestroy(() => {
        window.clearInterval(timer);
        window.removeEventListener('storage', sync);
      });
    }
    if (this.requiresToken && location.hash) {
      history.replaceState(history.state, '', location.pathname + location.search);
    }
  }

  protected async submit(): Promise<void> {
    if (this.busy() || this.success()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid || (this.requiresToken && !this.hasToken)) return;

    this.busy.set(true);
    this.error.set('');
    const { email, password, passwordConfirmation, currentPassword, newPassword } = this.form.getRawValue();
    try {
      switch (this.mode) {
        case 'login':
          this.businessWorkspace.clear();
          await this.session.login(email, password);
          await this.router.navigateByUrl(this.businessWorkspace.invitationToken() ? '/aceitar-convite' : '/dashboard');
          break;
        case 'registration':
          this.submittedEmail = email;
          await this.session.write('registration', { email, password, passwordConfirmation });
          this.startVerificationCooldown();
          this.form.reset();
          this.success.set('Solicitação registrada. Confira sua caixa de entrada e a pasta de spam; o envio do e-mail é processado em segundo plano.');
          break;
        case 'verification':
          if (this.claimMode()) {
            await this.session.write('email-verifications/claim', {
              token: this.token, newPassword, passwordConfirmation,
            });
          } else {
            await this.session.write('email-verifications', { token: this.token });
          }
          this.success.set('E-mail confirmado. Sua conta está ativa e você já pode entrar.');
          break;
        case 'resetRequest':
          await this.session.requestPasswordRecovery(email);
          await this.router.navigateByUrl('/codigo-recuperacao');
          break;
        case 'resetCode':
          await this.session.verifyPasswordRecoveryCode(this.form.controls.code.value);
          await this.router.navigateByUrl('/nova-senha');
          break;
        case 'reset':
          await this.session.completePasswordRecovery(newPassword, passwordConfirmation);
          await this.router.navigateByUrl('/entrar', { state: { passwordResetSuccess: true } });
          break;
        case 'change':
          await this.session.completePasswordChange('password-change', { currentPassword, newPassword });
          await this.router.navigateByUrl('/entrar', { state: { passwordChanged: true } });
          break;
      }
      if (this.mode !== 'registration') this.form.reset();
    } catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 429) {
        this.error.set('Muitas tentativas. Aguarde um minuto e tente novamente.');
      } else if (error instanceof HttpErrorResponse && error.status === 401 && this.mode === 'login') {
        this.error.set('E-mail ou senha incorretos');
      } else if (this.mode === 'resetCode') {
        this.error.set('Código inválido, expirado ou já utilizado. Solicite outro código.');
      } else {
        this.error.set(this.mode === 'verification'
          ? 'Não foi possível confirmar. Abra o link no navegador do cadastro ou defina uma senha para concluir.'
          : this.mode === 'reset' ? 'Não foi possível redefinir a senha. Solicite um novo código.'
            : 'Não foi possível concluir a solicitação. Confira os dados e tente novamente.');
      }
    } finally {
      this.busy.set(false);
    }
  }

  protected useCredentialClaim(enabled: boolean): void {
    this.claimMode.set(enabled);
    if (this.mode !== 'verification') return;
    if (enabled) {
      this.form.controls.newPassword.setValidators(PASSWORD_INPUT_VALIDATORS);
      this.form.controls.passwordConfirmation.setValidators([
        ...PASSWORD_INPUT_VALIDATORS, newPasswordConfirmationMatches,
      ]);
    } else {
      this.form.controls.newPassword.reset('');
      this.form.controls.newPassword.clearValidators();
      this.form.controls.passwordConfirmation.clearValidators();
    }
    this.form.controls.newPassword.updateValueAndValidity();
    this.form.controls.passwordConfirmation.updateValueAndValidity();
  }

  protected async resendVerification(): Promise<void> {
    if (this.busy() || this.verificationResendSeconds() > 0 || !this.submittedEmail) return;
    this.busy.set(true);
    try {
      await this.session.write('email-verification-resends', { email: this.submittedEmail });
      this.startVerificationCooldown();
      this.success.set('Se houver um cadastro pendente para esse endereço, enviaremos outro link.');
    } catch {
      this.error.set('Não foi possível solicitar outro link. Aguarde e tente novamente.');
    } finally {
      this.busy.set(false);
    }
  }

  private startVerificationCooldown(): void {
    try {
      localStorage.setItem('licitahub.verification-resend-until', String(Date.now() + 60_000));
    } catch {
      // O servidor continua impondo o intervalo mesmo quando o navegador bloqueia armazenamento local.
    }
    this.updateVerificationCooldown();
  }

  private updateVerificationCooldown(): void {
    let availableAt = 0;
    try {
      availableAt = Number(localStorage.getItem('licitahub.verification-resend-until')) || 0;
    } catch {
      availableAt = 0;
    }
    this.verificationResendSeconds.set(Math.max(0, Math.ceil((availableAt - Date.now()) / 1000)));
  }

  protected async resendRecoveryCode(): Promise<void> {
    if (this.busy() || this.resendSeconds() > 0) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await this.session.resendPasswordRecoveryCode();
      this.resendSeconds.set(60);
      this.notice.set('Se houver uma conta elegível, enviaremos outro código.');
    } catch {
      this.error.set('Não foi possível reenviar agora. Aguarde e tente novamente.');
    } finally {
      this.busy.set(false);
    }
  }
}
