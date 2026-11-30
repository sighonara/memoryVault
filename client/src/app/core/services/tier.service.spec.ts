import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TierService } from './tier.service';
import { AuthService } from '../../auth/auth.service';
import { ConfigService } from '../../shared/config';
import { UserProfile } from '../models/user-profile.model';

describe('TierService profile lifecycle', () => {
  let tier: TierService;
  let auth: AuthService;
  let http: HttpTestingController;

  const profileOf = (id: string): UserProfile => ({
    id,
    email: 'a@b.c',
    displayName: 'A',
    tier: 'PREMIUM',
    role: 'OWNER',
  });

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ConfigService, useValue: { useCognito: false, cognito: {} } },
      ],
    });
    tier = TestBed.inject(TierService);
    auth = TestBed.inject(AuthService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => localStorage.clear());

  it('logout through the auth service clears the cached profile', () => {
    tier.load();
    http.expectOne('/api/me').flush(profileOf('u1'));
    expect(tier.profile()?.id).toBe('u1');

    auth.logout();

    expect(tier.profile()).toBeNull();
    expect(tier.isOwner()).toBe(false);
    // ensureLoaded must fetch again rather than serve the old profile
    tier.ensureLoaded().subscribe();
    http.expectOne('/api/me').flush(profileOf('u2'));
    expect(tier.profile()?.id).toBe('u2');
  });

  it('clearing the token (expiry or rejected token) also clears the profile', () => {
    tier.load();
    http.expectOne('/api/me').flush(profileOf('u1'));

    auth.clearToken();

    expect(tier.profile()).toBeNull();
  });

  it('storing a token on sign-in clears the previous profile', () => {
    tier.load();
    http.expectOne('/api/me').flush(profileOf('u1'));

    auth.setToken('new-token');

    expect(tier.profile()).toBeNull();
  });

  it('ignores a response that arrives after the profile was cleared', () => {
    tier.load();
    const stale = http.expectOne('/api/me');

    auth.logout();
    stale.flush(profileOf('old-user'));

    expect(tier.profile()).toBeNull();
    // the stale answer is dropped without a refetch; the next caller asks again
    http.verify();
    tier.ensureLoaded().subscribe();
    http.expectOne('/api/me').flush(profileOf('new-user'));
    expect(tier.profile()?.id).toBe('new-user');
  });
});
