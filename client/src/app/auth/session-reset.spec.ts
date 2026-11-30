import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter, Router, UrlTree, ActivatedRouteSnapshot, RouterStateSnapshot } from '@angular/router';
import { Observable, firstValueFrom } from 'rxjs';
import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';
import { ownerGuard } from './owner.guard';
import { TierService } from '../core/services/tier.service';
import { ConfigService } from '../shared/config';

function makeJwt(exp: number): string {
  return `${btoa(JSON.stringify({ alg: 'HS256' }))}.${btoa(JSON.stringify({ exp }))}.sig`;
}

describe('profile loading through the auth interceptor', () => {
  let http: HttpTestingController;
  let auth: AuthService;
  let tier: TierService;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ConfigService, useValue: { useCognito: false, cognito: {} } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    auth = TestBed.inject(AuthService);
    tier = TestBed.inject(TierService);
  });

  afterEach(() => localStorage.clear());

  it('does not refetch the profile in a loop when /api/me answers 401', () => {
    auth.setToken(makeJwt(Math.floor(Date.now() / 1000) + 3600));

    tier.load();
    const first = http.match('/api/me');
    expect(first.length).toBe(1);
    first[0].flush('', { status: 401, statusText: 'Unauthorized' });

    expect(http.match('/api/me').length).toBe(0);
    http.verify();
    expect(auth.getToken()).toBeNull();
    expect(tier.profile()).toBeNull();
  });

  it('ownerGuard redirects to /reader when the load ends through the expired-token path', async () => {
    auth.setToken(makeJwt(Math.floor(Date.now() / 1000) - 60));

    const result = TestBed.runInInjectionContext(() =>
      ownerGuard({} as ActivatedRouteSnapshot, {} as RouterStateSnapshot),
    );
    const decision = await firstValueFrom(result as Observable<boolean | UrlTree>);

    expect(decision instanceof UrlTree).toBe(true);
    expect(TestBed.inject(Router).serializeUrl(decision as UrlTree)).toBe('/reader');
    http.verify();
  });
});
