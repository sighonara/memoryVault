import { Injectable, computed, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, catchError, of, share, tap } from 'rxjs';
import { UserProfile, Tier } from '../models/user-profile.model';

@Injectable({ providedIn: 'root' })
export class TierService {
  private http = inject(HttpClient);

  readonly profile = signal<UserProfile | null>(null);
  readonly tier = signal<Tier>('FREE');
  readonly isOwner = computed(() => this.profile()?.role === 'OWNER');

  private loaded = false;
  private inFlight$: Observable<UserProfile | null> | null = null;

  /** Fetches the signed-in user's profile; concurrent calls share one request. */
  load(): void {
    this.fetch().subscribe();
  }

  /** Emits the profile once it is known (null if it could not be loaded), then completes. */
  ensureLoaded(): Observable<UserProfile | null> {
    return this.loaded ? of(this.profile()) : this.fetch();
  }

  /** Forgets the signed-in user (call on logout so the next sign-in reloads the profile). */
  clear(): void {
    this.profile.set(null);
    this.tier.set('FREE');
    this.loaded = false;
  }

  isAtLeast(required: Tier): boolean {
    const order: Tier[] = ['FREE', 'PREMIUM', 'ARCHIVE'];
    return order.indexOf(this.tier()) >= order.indexOf(required);
  }

  private fetch(): Observable<UserProfile | null> {
    if (!this.inFlight$) {
      this.inFlight$ = this.http.get<UserProfile>('/api/me').pipe(
        tap((p) => {
          this.profile.set(p);
          this.tier.set(p.tier);
          this.loaded = true;
          this.inFlight$ = null;
        }),
        catchError(() => {
          this.profile.set(null);
          this.tier.set('FREE');
          this.inFlight$ = null;
          return of(null);
        }),
        share(),
      );
    }
    return this.inFlight$;
  }
}
