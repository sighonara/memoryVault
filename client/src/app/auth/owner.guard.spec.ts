import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, UrlTree, ActivatedRouteSnapshot, RouterStateSnapshot } from '@angular/router';
import { Observable, Subject, firstValueFrom, of } from 'rxjs';
import { ownerGuard } from './owner.guard';
import { TierService } from '../core/services/tier.service';
import { UserProfile, UserRole } from '../core/models/user-profile.model';

describe('ownerGuard', () => {
  let ensureLoaded: ReturnType<typeof vi.fn>;

  function run(): Promise<boolean | UrlTree> {
    const result = TestBed.runInInjectionContext(() =>
      ownerGuard({} as ActivatedRouteSnapshot, {} as RouterStateSnapshot),
    );
    return firstValueFrom(result as Observable<boolean | UrlTree>);
  }

  function profileWithRole(role: UserRole): UserProfile {
    return { id: 'abc', email: 'a@b.c', displayName: 'A', tier: 'FREE', role };
  }

  beforeEach(() => {
    ensureLoaded = vi.fn();
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: TierService, useValue: { ensureLoaded } }],
    });
  });

  it('redirects a viewer to /reader', async () => {
    ensureLoaded.mockReturnValue(of(profileWithRole('VIEWER')));
    const result = await run();
    expect(result instanceof UrlTree).toBe(true);
    expect(TestBed.inject(Router).serializeUrl(result as UrlTree)).toBe('/reader');
  });

  it('allows an owner', async () => {
    ensureLoaded.mockReturnValue(of(profileWithRole('OWNER')));
    expect(await run()).toBe(true);
  });

  it('redirects when the profile could not be loaded', async () => {
    ensureLoaded.mockReturnValue(of(null));
    const result = await run();
    expect(result instanceof UrlTree).toBe(true);
    expect(TestBed.inject(Router).serializeUrl(result as UrlTree)).toBe('/reader');
  });

  it('waits for the profile to load before deciding', async () => {
    const pending$ = new Subject<UserProfile | null>();
    ensureLoaded.mockReturnValue(pending$);
    let settled = false;
    const decision = run().then((r) => {
      settled = true;
      return r;
    });
    await Promise.resolve();
    expect(settled).toBe(false);

    pending$.next(profileWithRole('OWNER'));
    pending$.complete();
    expect(await decision).toBe(true);
  });
});
