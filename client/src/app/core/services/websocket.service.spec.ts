import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { of } from 'rxjs';
import { WebSocketService, VaultSignal } from './websocket.service';
import { AuthService } from '../../auth/auth.service';
import { TierService } from './tier.service';
import { UserProfile } from '../models/user-profile.model';

describe('WebSocketService', () => {
  let service: WebSocketService;
  let profile: ReturnType<typeof signal<UserProfile | null>>;
  let watch: ReturnType<typeof vi.fn>;

  const profileWithId = (id: string): UserProfile => ({
    id,
    email: 'a@b.c',
    displayName: 'A',
    tier: 'FREE',
    role: 'VIEWER',
  });

  beforeEach(() => {
    profile = signal<UserProfile | null>(null);
    watch = vi.fn(() => of({ body: '{"eventType":"changed"}' }));

    TestBed.configureTestingModule({
      providers: [
        WebSocketService,
        { provide: AuthService, useValue: { getToken: vi.fn(), isAuthenticated: vi.fn() } },
        { provide: TierService, useValue: { profile } },
      ],
    });
    service = TestBed.inject(WebSocketService);
    (service as any).rxStomp = { watch, deactivate: vi.fn() };
  });

  it('should be created', () => {
    expect(service).toBeTruthy();
  });

  it('does not subscribe while the profile is not loaded', () => {
    const received: VaultSignal[] = [];
    service.on('feeds').subscribe((s) => received.push(s));
    TestBed.tick();

    expect(watch).not.toHaveBeenCalled();
    expect(received).toEqual([]);
  });

  it('builds the topic from the profile id once it has loaded', () => {
    const received: VaultSignal[] = [];
    service.on('feeds').subscribe((s) => received.push(s));
    TestBed.tick();
    expect(watch).not.toHaveBeenCalled();

    profile.set(profileWithId('abc'));
    TestBed.tick();

    expect(watch).toHaveBeenCalledTimes(1);
    expect(watch).toHaveBeenCalledWith('/topic/user/abc/feeds');
    expect(received).toEqual([{ eventType: 'changed' }]);
  });

  it('never builds a topic containing null or undefined', () => {
    service.on('jobs').subscribe();
    TestBed.tick();
    profile.set(null);
    TestBed.tick();

    for (const call of watch.mock.calls) {
      expect(call[0]).not.toContain('null');
      expect(call[0]).not.toContain('undefined');
    }
    expect(watch).not.toHaveBeenCalled();
  });
});
