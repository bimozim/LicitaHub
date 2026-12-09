import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { BusinessWorkspace } from './business-workspace';

export const businessRequired: CanActivateFn = async () => {
  const workspace = inject(BusinessWorkspace);
  const router = inject(Router);
  try {
    await workspace.load();
    return ['BUSINESS', 'DEMO'].includes(workspace.activeWorkspace()?.type ?? '')
      ? true : router.createUrlTree(['/onboarding']);
  } catch {
    return router.createUrlTree(['/entrar']);
  }
};

export const onboardingRequired: CanActivateFn = async () => {
  const workspace = inject(BusinessWorkspace);
  const router = inject(Router);
  try {
    return (await workspace.load()).length ? router.createUrlTree(['/dashboard']) : true;
  } catch {
    return router.createUrlTree(['/entrar']);
  }
};
