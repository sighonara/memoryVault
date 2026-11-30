import { Injectable, inject, OnDestroy } from '@angular/core';
import { RxStomp } from '@stomp/rx-stomp';
import { toObservable } from '@angular/core/rxjs-interop';
import { NEVER, Observable, Subject, distinctUntilChanged, filter, map, switchMap } from 'rxjs';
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
  private rxStomp: RxStomp | null = null;
  private destroy$ = new Subject<void>();
  private userId$ = toObservable(inject(TierService).profile).pipe(
    map((profile) => profile?.id ?? null),
    filter((id): id is string => !!id),
    distinctUntilChanged()
  );

  connect(): void {
    if (this.rxStomp) return;

    if (!this.authService.isAuthenticated()) return;
    const token = this.authService.getToken()!;

    this.rxStomp = new RxStomp();
    this.rxStomp.configure({
      brokerURL: this.getWsUrl(),
      connectHeaders: {
        Authorization: `Bearer ${token}`,
      },
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      reconnectDelay: 5000,
    });
    this.rxStomp.activate();
  }

  disconnect(): void {
    if (this.rxStomp) {
      this.rxStomp.deactivate();
      this.rxStomp = null;
    }
  }

  /**
   * Subscribe to a user-scoped topic (e.g., 'feeds', 'jobs', 'videos', 'ingests', 'sync').
   * Returns an Observable of VaultSignal for that topic.
   */
  on(topicSuffix: string): Observable<VaultSignal> {
    // Nothing is subscribed until the profile (and so the user id) has loaded.
    return this.userId$.pipe(
      switchMap((userId) => {
        if (!this.rxStomp) {
          return NEVER; // not connected
        }
        return this.rxStomp.watch(this.buildTopic(userId, topicSuffix));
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
