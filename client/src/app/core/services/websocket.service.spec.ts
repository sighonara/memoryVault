import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { Subject, of } from 'rxjs';
import { WebSocketService, VaultSignal } from './websocket.service';
import { AuthService } from '../../auth/auth.service';
import { TierService } from './tier.service';
import { UserProfile } from '../models/user-profile.model';

const stomp = vi.hoisted(() => ({ watch: vi.fn() }));

vi.mock('@stomp/rx-stomp', () => ({
  RxStomp: class {
    configure = vi.fn();
    activate = vi.fn();
    deactivate = vi.fn();
    watch = stomp.watch;
  },
}));

describe('WebSocketService', () => {
  let service: WebSocketService;
  let profile: ReturnType<typeof signal<UserProfile | null>>;

  const profileWithId = (id: string): UserProfile => ({
    id,
    email: 'a@b.c',
    displayName: 'A',
    tier: 'FREE',
    role: 'VIEWER',
  });

  beforeEach(() => {
    profile = signal<UserProfile | null>(null);
    stomp.watch.mockReset();
    stomp.watch.mockImplementation(() => of({ body: '{"eventType":"changed"}' }));

    TestBed.configureTestingModule({
      providers: [
        WebSocketService,
        { provide: AuthService, useValue: { getToken: () => 'token', isAuthenticated: () => true, sessionEnded$: new Subject<void>() } },
        { provide: TierService, useValue: { profile } },
      ],
    });
    service = TestBed.inject(WebSocketService);
  });

  it('should be created', () => {
    expect(service).toBeTruthy();
  });

  it('does not subscribe while the profile is not loaded', () => {
    service.connect();
    const received: VaultSignal[] = [];
    service.on('feeds').subscribe((s) => received.push(s));
    TestBed.tick();

    expect(stomp.watch).not.toHaveBeenCalled();
    expect(received).toEqual([]);
  });

  it('builds the topic from the profile id once it has loaded', () => {
    service.connect();
    const received: VaultSignal[] = [];
    service.on('feeds').subscribe((s) => received.push(s));
    TestBed.tick();
    expect(stomp.watch).not.toHaveBeenCalled();

    profile.set(profileWithId('abc'));
    TestBed.tick();

    expect(stomp.watch).toHaveBeenCalledTimes(1);
    expect(stomp.watch).toHaveBeenCalledWith('/topic/user/abc/feeds');
    expect(received).toEqual([{ eventType: 'changed' }]);
  });

  it('never builds a topic containing null or undefined', () => {
    service.connect();
    service.on('jobs').subscribe();
    TestBed.tick();
    profile.set(null);
    TestBed.tick();

    expect(stomp.watch).not.toHaveBeenCalled();
  });

  it('subscribes after connect() when the profile loaded first', () => {
    profile.set(profileWithId('abc'));
    service.on('feeds').subscribe();
    TestBed.tick();
    expect(stomp.watch).not.toHaveBeenCalled();

    service.connect();

    expect(stomp.watch).toHaveBeenCalledTimes(1);
    expect(stomp.watch).toHaveBeenCalledWith('/topic/user/abc/feeds');
  });

  it('tears down the topic subscription when the profile is cleared', () => {
    const topic$ = new Subject<{ body: string }>();
    stomp.watch.mockReturnValue(topic$);
    service.connect();
    profile.set(profileWithId('abc'));
    service.on('feeds').subscribe();
    TestBed.tick();
    expect(topic$.observed).toBe(true);

    profile.set(null);
    TestBed.tick();

    expect(topic$.observed).toBe(false);
  });

  it('resubscribes when the same user signs in again', () => {
    service.connect();
    profile.set(profileWithId('abc'));
    service.on('feeds').subscribe();
    TestBed.tick();
    expect(stomp.watch).toHaveBeenCalledTimes(1);

    profile.set(null);
    TestBed.tick();
    profile.set(profileWithId('abc'));
    TestBed.tick();

    expect(stomp.watch).toHaveBeenCalledTimes(2);
    expect(stomp.watch).toHaveBeenLastCalledWith('/topic/user/abc/feeds');
  });
});
