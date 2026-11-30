import { inject } from '@angular/core';
import { Router, CanActivateFn } from '@angular/router';
import { map } from 'rxjs';
import { TierService } from '../core/services/tier.service';

/** Lets only the owner through; waits for the profile to load before deciding. */
export const ownerGuard: CanActivateFn = () => {
  const tierService = inject(TierService);
  const router = inject(Router);

  return tierService
    .ensureLoaded()
    .pipe(map((profile) => (profile?.role === 'OWNER' ? true : router.parseUrl('/reader'))));
};
