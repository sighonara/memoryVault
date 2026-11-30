import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { WebSocketService } from './websocket.service';
import { AuthService } from '../../auth/auth.service';
import { TierService } from './tier.service';
import { ConfigService } from '../../shared/config';

const stomp = vi.hoisted(() => ({ instances: [] as any[] }));

vi.mock('@stomp/rx-stomp', () => ({
  RxStomp: class {
    configure = vi.fn();
    activate = vi.fn();
    deactivate = vi.fn();
    watch = vi.fn();
    constructor() {
      stomp.instances.push(this);
    }
  },
}));

function makeJwt(tag: string): string {
  const exp = Math.floor(Date.now() / 1000) + 3600;
  return `${btoa(JSON.stringify({ alg: 'HS256' }))}.${btoa(JSON.stringify({ exp, tag }))}.sig`;
}

describe('WebSocketService across sign-out', () => {
  let ws: WebSocketService;
  let auth: AuthService;

  beforeEach(() => {
    localStorage.clear();
    stomp.instances.length = 0;
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ConfigService, useValue: { useCognito: false, cognito: {} } },
        { provide: TierService, useValue: { profile: signal(null), clear: vi.fn() } },
      ],
    });
    auth = TestBed.inject(AuthService);
    ws = TestBed.inject(WebSocketService);
  });

  afterEach(() => localStorage.clear());

  it('deactivates the client on sign-out and builds a fresh one with the new token on the next connect', () => {
    const firstToken = makeJwt('first');
    auth.setToken(firstToken);
    ws.connect();
    expect(stomp.instances.length).toBe(1);

    auth.clearToken();
    expect(stomp.instances[0].deactivate).toHaveBeenCalledTimes(1);

    const secondToken = makeJwt('second');
    auth.setToken(secondToken);
    ws.connect();

    expect(stomp.instances.length).toBe(2);
    const config = stomp.instances[1].configure.mock.calls[0][0];
    expect(config.connectHeaders.Authorization).toBe(`Bearer ${secondToken}`);
    expect(stomp.instances[1].activate).toHaveBeenCalled();
  });
});
