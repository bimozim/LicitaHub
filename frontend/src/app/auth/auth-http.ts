import { HttpErrorResponse, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { catchError, from, switchMap, throwError, tap } from 'rxjs';

import { AuthSession } from './auth-session';
import { TenantContext } from '../business/tenant-context';

const PROTECTED_IDENTITY = /^\/api\/v1\/auth\/(?:me|sessions(?:\/[0-9a-f-]+)?|password-change)$/;
const BUSINESS_API = /^\/api\/v1\/businesses\/[0-9a-f-]+(?:\/|$)/;
const BUSINESS_COLLECTION = /^\/api\/v1\/businesses(?:\?.*)?$/;
const WORKSPACE_API = /^\/api\/v1\/workspaces(?:\/|$)/;
const PROCUREMENT_API = /^\/api\/v1\/procurements(?:\/|$)/;
const PLATFORM_ADMIN_API = /^\/api\/v1\/admin\/pncp(?:\/|$)/;

function bearer(request: HttpRequest<unknown>, token: string | null): HttpRequest<unknown> {
  return token ? request.clone({ setHeaders: { Authorization: 'Bearer ' + token } }) : request;
}

export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const tenantRequest = BUSINESS_API.test(request.url);
  const businessRequest = tenantRequest || BUSINESS_COLLECTION.test(request.url) || WORKSPACE_API.test(request.url);
  const protectedRequest = PROTECTED_IDENTITY.test(request.url) || businessRequest
    || PROCUREMENT_API.test(request.url) || PLATFORM_ADMIN_API.test(request.url)
    || request.url.startsWith('/api/v1/business-invitations/');
  if (!protectedRequest) return next(request);
  const session = inject(AuthSession);
  const original = session.sessionContext();
  const originalToken = original?.accessToken ?? null;
  const tenantId = tenantRequest ? inject(TenantContext).businessId() : null;
  const headers: Record<string, string> = {};
  if (originalToken) headers['Authorization'] = 'Bearer ' + originalToken;
  if (tenantId) headers['X-Business-ID'] = tenantId;

  return next(Object.keys(headers).length ? request.clone({ setHeaders: headers }) : request).pipe(
    tap(() => {
      if (original && session.sessionContext()?.sessionId !== original.sessionId) {
        throw new Error('The browser session changed');
      }
    }),
    catchError((error: unknown) => {
      if (!(error instanceof HttpErrorResponse) || error.status !== 401 || request.method !== 'GET') {
        return throwError(() => error);
      }
      const current = session.sessionContext();
      if (!original || !current || current.sessionId !== original.sessionId) return throwError(() => error);
      const ready = current.accessToken !== originalToken ? Promise.resolve(true) : session.refresh();
      return from(ready).pipe(switchMap((valid) => valid && session.sessionContext()?.sessionId === original.sessionId
        ? next(request.clone({ setHeaders: {
          Authorization: 'Bearer ' + session.accessToken(),
          ...(tenantId ? { 'X-Business-ID': tenantId } : {}),
        } })).pipe(tap(() => {
          if (session.sessionContext()?.sessionId !== original.sessionId) {
            throw new Error('The browser session changed');
          }
        }))
        : throwError(() => error)));
    }),
  );
};

export const authenticated: CanActivateFn = async () => {
  const session = inject(AuthSession);
  const router = inject(Router);
  return await session.restore() ? true : router.createUrlTree(['/entrar']);
};

export const recoveryCodeFlow: CanActivateFn = () => {
  const session = inject(AuthSession);
  const router = inject(Router);
  return session.hasRecoveryEmail() ? true : router.createUrlTree(['/recuperar-senha']);
};

export const recoveryAuthorization: CanActivateFn = () => {
  const session = inject(AuthSession);
  const router = inject(Router);
  return session.hasRecoveryAuthorization() ? true : router.createUrlTree(['/recuperar-senha']);
};
