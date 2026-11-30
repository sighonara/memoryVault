import { Injectable, inject, OnDestroy } from '@angular/core';
import { RxStomp } from '@stomp/rx-stomp';
import { toObservable } from '@angular/core/rxjs-interop';
import {
  BehaviorSubject,
  NEVER,
  Observable,
  Subject,
  combineLatest,
  distinctUntilChanged,
  filter,
  map,
  switchMap,
  takeUntil,
} from 'rxjs';
import { AuthService } from '../../auth/auth.service';
import { TierService } from './tier.service';

export interface VaultSignal {
  eventType: string;
  contentType?: string;
  mutationType?: string;
  [key: string]: any;
}

@Injectable({ providedIn: 'root' })
export class WebSocketService implements OnDestroy {
  private authService = inject(AuthService);
  private client$ = new BehaviorSubject<RxStomp | null>(null);
  private destroy$ = new Subject<void>();
  // Null is kept (not filtered) so a sign-out tears down subscriptions and a later sign-in re-creates them.
  private userId$ = toObservable(inject(TierService).profile).pipe(
    map((profile) => profile?.id ?? null),
    distinctUntilChanged()
  );

  constructor() {
    // Any credential change closes the socket, so the next connect() carries the new token.
    this.authService.sessionEnded$.pipe(takeUntil(this.destroy$)).subscribe(() => this.disconnect());
  }

  connect(): void {
    if (this.client$.value) return;

    if (!this.authService.isAuthenticated()) return;
    const token = this.authService.getToken()!;

    const rxStomp = new RxStomp();
    rxStomp.configure({
      brokerURL: this.getWsUrl(),
      connectHeaders: {
        Authorization: `Bearer ${token}`,
      },
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      reconnectDelay: 5000,
    });
    rxStomp.activate();
    this.client$.next(rxStomp);
  }

  disconnect(): void {
    const client = this.client$.value;
    if (client) {
      client.deactivate();
      this.client$.next(null);
    }
  }

  /**
   * Subscribe to a user-scoped topic (e.g., 'feeds', 'jobs', 'videos', 'ingests', 'sync').
   * Returns an Observable of VaultSignal for that topic.
   */
  on(topicSuffix: string): Observable<VaultSignal> {
    // Nothing is subscribed until the profile (and so the user id) has loaded.
    // Re-evaluated whenever the user or the connection changes: no user or no client means no subscription.
    return combineLatest([this.userId$, this.client$]).pipe(
      switchMap(([userId, client]) => {
        if (!userId || !client) {
          return NEVER;
        }
        return client.watch(this.buildTopic(userId, topicSuffix));
      }),
      map((message) => {
        try {
          return JSON.parse(message.body) as VaultSignal;
        } catch {
          console.warn('Malformed WebSocket signal:', message.body);
          return null;
        }
      }),
      filter((signal): signal is VaultSignal => signal !== null)
    );
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
    this.disconnect();
  }

  private buildTopic(userId: string, suffix: string): string {
    return `/topic/user/${userId}/${suffix}`;
  }

  private getWsUrl(): string {
    // In dev, the Angular proxy handles /ws → backend
    // In prod, construct from current origin
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    return `${protocol}//${window.location.host}/ws`;
  }
}
