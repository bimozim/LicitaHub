import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { Component } from '@angular/core';
import { provideRouter, Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { vi } from 'vitest';

import { AuthPage } from './auth-page';
import { AuthSession } from './auth-session';

describe('authentication forms', () => {
  @Component({ template: '' })
  class EmptyPage {}
  const token = 'a'.repeat(43);
  const write = vi.fn().mockResolvedValue(undefined);
  const login = vi.fn().mockResolvedValue(undefined);
  const completePasswordChange = vi.fn().mockResolvedValue(undefined);
  const requestPasswordRecovery = vi.fn().mockResolvedValue(undefined);
  const verifyPasswordRecoveryCode = vi.fn().mockResolvedValue(undefined);
  const resendPasswordRecoveryCode = vi.fn().mockResolvedValue(undefined);
  const completePasswordRecovery = vi.fn().mockResolvedValue(undefined);
  const resendSecondsRemaining = vi.fn().mockReturnValue(60);

  beforeEach(() => {
    write.mockClear();
    login.mockClear();
    completePasswordChange.mockClear();
    requestPasswordRecovery.mockClear();
    verifyPasswordRecoveryCode.mockClear();
    resendPasswordRecoveryCode.mockClear();
    completePasswordRecovery.mockClear();
    resendSecondsRemaining.mockReturnValue(60);
    localStorage.removeItem('licitahub.verification-resend-until');
  });

  async function render(mode: string) {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([{ path: 'flow', component: AuthPage, data: { mode } }]),
        { provide: AuthSession, useValue: {
          write, login, completePasswordChange, requestPasswordRecovery, verifyPasswordRecoveryCode,
          resendPasswordRecoveryCode, completePasswordRecovery, resendSecondsRemaining,
        } },
      ],
    });
    return RouterTestingHarness.create('/flow#' + token);
  }

  it('collects e-mail, password and confirmation on registration and posts them together', async () => {
    const harness = await render('registration');
    const page = harness.routeNativeElement!;
    expect(page.querySelector('input[type=email]')).not.toBeNull();
    expect(page.querySelectorAll('input[type=password]')).toHaveLength(2);
    expect(page.textContent).toContain('Criar conta');

    const email = page.querySelector<HTMLInputElement>('[formControlName=email]')!;
    const password = page.querySelector<HTMLInputElement>('[formControlName=password]')!;
    const confirmation = page.querySelector<HTMLInputElement>('[formControlName=passwordConfirmation]')!;
    email.value = 'new.user@gmail.com';
    email.dispatchEvent(new Event('input'));
    password.value = 'first-safe-password';
    password.dispatchEvent(new Event('input'));
    confirmation.value = 'different-password';
    confirmation.dispatchEvent(new Event('input'));
    confirmation.dispatchEvent(new Event('blur'));
    harness.detectChanges();
    expect(page.querySelector('form')?.classList.contains('ng-valid')).toBe(false);
    expect(page.querySelector('[formControlName=passwordConfirmation]')?.classList.contains('ng-invalid')).toBe(true);
    expect(page.textContent).toContain('As senhas não coincidem.');

    confirmation.value = 'first-safe-password';
    confirmation.dispatchEvent(new Event('input'));
    harness.detectChanges();
    page.querySelector('form')!.dispatchEvent(new Event('submit'));
    await harness.fixture.whenStable();
    expect(write).toHaveBeenCalledWith('registration', {
      email: 'new.user@gmail.com', password: 'first-safe-password', passwordConfirmation: 'first-safe-password',
    });
    expect(page.textContent).toContain('Solicitação registrada. Confira sua caixa de entrada');
  });

  it('redirects a successful login to the protected dashboard', async () => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          { path: 'flow', component: AuthPage, data: { mode: 'login' } },
          { path: 'dashboard', component: EmptyPage },
        ]),
        { provide: AuthSession, useValue: {
          write, login, completePasswordChange, requestPasswordRecovery, verifyPasswordRecoveryCode,
          resendPasswordRecoveryCode, completePasswordRecovery, resendSecondsRemaining,
        } },
      ],
    });
    const harness = await RouterTestingHarness.create('/flow');
    const page = harness.routeNativeElement!;
    page.querySelector<HTMLInputElement>('[formControlName=email]')!.value = 'member@example.test';
    page.querySelector<HTMLInputElement>('[formControlName=email]')!.dispatchEvent(new Event('input'));
    page.querySelector<HTMLInputElement>('[formControlName=password]')!.value = 'valid-password';
    page.querySelector<HTMLInputElement>('[formControlName=password]')!.dispatchEvent(new Event('input'));
    page.querySelector('form')!.dispatchEvent(new Event('submit'));
    await harness.fixture.whenStable();
    expect(login).toHaveBeenCalledWith('member@example.test', 'valid-password');
    expect(TestBed.inject(Router).url).toBe('/dashboard');
  });

  it('shows the same compact credential error for login failures and clears it when retrying', async () => {
    login.mockRejectedValueOnce(new HttpErrorResponse({ status: 401 }));
    const harness = await render('login');
    const page = harness.routeNativeElement!;
    const email = page.querySelector<HTMLInputElement>('[formControlName=email]')!;
    const password = page.querySelector<HTMLInputElement>('[formControlName=password]')!;
    email.value = 'unknown@example.test';
    email.dispatchEvent(new Event('input'));
    password.value = 'incorrect-password';
    password.dispatchEvent(new Event('input'));
    page.querySelector('form')!.dispatchEvent(new Event('submit'));
    await harness.fixture.whenStable();
    harness.detectChanges();

    const error = page.querySelector<HTMLElement>('#login-auth-error');
    expect(error?.textContent?.trim()).toBe('E-mail ou senha incorretos');
    expect(error?.getAttribute('role')).toBe('alert');
    expect(password.getAttribute('aria-describedby')).toBe('login-auth-error');
    expect(page.querySelector('.message.error')).toBeNull();

    password.value = 'next-attempt';
    password.dispatchEvent(new Event('input'));
    harness.detectChanges();
    expect(page.querySelector('#login-auth-error')).toBeNull();
  });

  it('exposes safe resend after registration', async () => {
    const registration = await render('registration');
    const page = registration.routeNativeElement!;
    for (const [name, value] of Object.entries({ email: 'person@example.test', password: 'safe-password', passwordConfirmation: 'safe-password' })) {
      const input = page.querySelector<HTMLInputElement>(`[formControlName=${name}]`)!;
      input.value = value;
      input.dispatchEvent(new Event('input'));
    }
    page.querySelector('form')!.dispatchEvent(new Event('submit'));
    await registration.fixture.whenStable();
    const resend = [...page.querySelectorAll('button')].find(button => button.textContent?.includes('Reenviar'))!;
    expect((resend as HTMLButtonElement).disabled).toBe(true);
    expect(resend.textContent).toContain('Reenviar link em 60 s');
    expect(page.textContent).toContain('pasta de spam');
    const routeBefore = location.href;
    expect(registration.routeNativeElement).toBe(page);
    localStorage.setItem('licitahub.verification-resend-until', String(Date.now() - 1));
    window.dispatchEvent(new StorageEvent('storage', { key: 'licitahub.verification-resend-until' }));
    registration.detectChanges();
    expect((resend as HTMLButtonElement).disabled).toBe(false);
    resend.click();
    resend.click();
    await registration.fixture.whenStable();
    expect(write).toHaveBeenCalledTimes(2); // cadastro inicial e somente um reenvio, apesar do clique duplicado
    expect(write).toHaveBeenLastCalledWith('email-verification-resends', { email: 'person@example.test' });
    expect(location.href).toBe(routeBefore);
    expect(registration.routeNativeElement).toBe(page);
    expect((resend as HTMLButtonElement).disabled).toBe(true);

  });

  it('keeps recovery request e-mail only', async () => {
    const reset = await render('resetRequest');
    expect(reset.routeNativeElement?.querySelector('input[type=email]')).not.toBeNull();
    expect(reset.routeNativeElement?.querySelector('input[type=password]')).toBeNull();
  });

  it('requests a recovery code using the submitted e-mail', async () => {
    const request = await render('resetRequest');
    const email = request.routeNativeElement!.querySelector<HTMLInputElement>('[formControlName=email]')!;
    email.value = 'owner@gmail.com';
    email.dispatchEvent(new Event('input'));
    request.routeNativeElement!.querySelector('form')!.dispatchEvent(new Event('submit'));
    await request.fixture.whenStable();
    expect(requestPasswordRecovery).toHaveBeenCalledWith('owner@gmail.com');
  });

  it('accepts a pasted four-digit value with numeric one-time-code semantics', async () => {
    const code = await render('resetCode');
    const page = code.routeNativeElement!;
    const input = page.querySelector<HTMLInputElement>('[formControlName=code]')!;
    expect(input.getAttribute('autocomplete')).toBe('one-time-code');
    expect(input.getAttribute('inputmode')).toBe('numeric');
    input.value = '0427';
    input.dispatchEvent(new Event('input'));
    page.querySelector('form')!.dispatchEvent(new Event('submit'));
    await code.fixture.whenStable();
    expect(verifyPasswordRecoveryCode).toHaveBeenCalledWith('0427');
  });

  it('keeps recovery resend disabled until its countdown expires', async () => {
    const code = await render('resetCode');
    const page = code.routeNativeElement!;
    const resend = [...page.querySelectorAll<HTMLButtonElement>('button')]
      .find(button => button.textContent?.includes('Reenviar código'))!;
    expect(resend.disabled).toBe(true);
    resendSecondsRemaining.mockReturnValue(0);
    await new Promise(resolve => setTimeout(resolve, 300));
    code.detectChanges();
    expect(resend.disabled).toBe(false);
    resend.click();
    await code.fixture.whenStable();
    expect(resendPasswordRecoveryCode).toHaveBeenCalledOnce();
  });

  it.each(['verification', 'reset', 'change'])(
    'accepts 8 and 128 and rejects 7 and 129 in %s',
    async (mode) => {
      const harness = await render(mode);
      const page = harness.routeNativeElement!;
      const current = page.querySelector<HTMLInputElement>('[formControlName=currentPassword]');
      if (current) {
        current.value = 'existing-password';
        current.dispatchEvent(new Event('input'));
      }
      if (mode === 'verification') {
        page.querySelector<HTMLButtonElement>('button[type=button]')!.click();
        harness.detectChanges();
      }
      const fieldName = 'newPassword';
      const password = page.querySelector<HTMLInputElement>(`[formControlName=${fieldName}]`)!;
      const form = page.querySelector('form')!;
      function enter(value: string) {
        password.value = value;
        password.dispatchEvent(new Event('input'));
        if (mode === 'reset' || mode === 'verification') {
          const confirmation = page.querySelector<HTMLInputElement>('[formControlName=passwordConfirmation]')!;
          confirmation.value = value;
          confirmation.dispatchEvent(new Event('input'));
        }
        harness.detectChanges();
        return form.classList.contains('ng-valid');
      }

      expect(page.textContent).toContain('Use de 8 a 128 caracteres.');
      expect(enter('á'.repeat(7))).toBe(false);
      expect(enter('á'.repeat(8))).toBe(true);
      expect(enter('á'.repeat(128))).toBe(true);
      expect(enter('á'.repeat(129))).toBe(false);
      expect(enter(' '.repeat(8))).toBe(false);
    },
  );

  it('lets users reveal and conceal password fields accessibly', async () => {
    const harness = await render('login');
    const page = harness.routeNativeElement!;
    const password = page.querySelector<HTMLInputElement>('[formControlName=password]')!;
    expect(password.type).toBe('password');
    page.querySelector<HTMLButtonElement>('[aria-label="Mostrar senha"]')!.click();
    harness.detectChanges();
    expect(password.type).toBe('text');
    page.querySelector<HTMLButtonElement>('[aria-label="Ocultar senha"]')!.click();
    harness.detectChanges();
    expect(password.type).toBe('password');
  });

  it('offers a mailbox-verified credential claim when a pending password is unknown', async () => {
    const harness = await render('verification');
    const page = harness.routeNativeElement!;
    [...page.querySelectorAll<HTMLButtonElement>('button[type=button]')]
      .find(button => button.textContent?.includes('Abrir em outro dispositivo'))!.click();
    harness.detectChanges();
    expect(page.textContent).toContain('Confirme a nova senha');
    for (const name of ['newPassword', 'passwordConfirmation']) {
      const input = page.querySelector<HTMLInputElement>(`[formControlName=${name}]`)!;
      input.value = 'owner-selected-password';
      input.dispatchEvent(new Event('input'));
    }
    harness.detectChanges();
    page.querySelector('form')!.dispatchEvent(new Event('submit'));
    await harness.fixture.whenStable();
    expect(write).toHaveBeenCalledWith('email-verifications/claim', {
      token, newPassword: 'owner-selected-password', passwordConfirmation: 'owner-selected-password',
    });
  });

  it('confirms normal registrations without resubmitting the password', async () => {
    const harness = await render('verification');
    const page = harness.routeNativeElement!;
    page.querySelector('form')!.dispatchEvent(new Event('submit'));
    await harness.fixture.whenStable();
    expect(write).toHaveBeenCalledWith('email-verifications', { token });
    expect(page.querySelector('[formControlName=password]')).toBeNull();
  });

  it('explains the browser proof fallback without asking for a password on normal confirmation', async () => {
    write.mockRejectedValueOnce(new Error('verification rejected'));
    const harness = await render('verification');
    const page = harness.routeNativeElement!;
    page.querySelector('form')!.dispatchEvent(new Event('submit'));
    await harness.fixture.whenStable();
    expect(page.querySelector('[role=alert]')?.textContent).toContain('Abra o link no navegador do cadastro');
    expect(page.querySelector('[formControlName=newPassword]')).toBeNull();
  });
});
