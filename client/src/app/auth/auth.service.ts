import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, Subject } from 'rxjs';
import { ConfigService } from '../shared/config';
import { CognitoAuthService } from './cognito-auth.service';
import { TierService } from '../core/services/tier.service';

export interface LoginResponse {
  token: string;
  email: string;
  displayName: string;
  /** Informational only; the signed-in role comes from `/api/me`. */
  role?: string;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private http = inject(HttpClient);
  private cognitoAuth = inject(CognitoAuthService);
  private config = inject(ConfigService);
  private tierService = inject(TierService);

  /** Emits whenever the stored credentials change (sign-out, expiry, rejected token, new sign-in). */
  readonly sessionEnded$ = new Subject<void>();

  private get useCognito(): boolean {
    return this.config.useCognito;
  }

  login(email: string, password: string): Observable<LoginResponse> {
    return this.useCognito
      ? this.cognitoAuth.login(email, password)
      : this.http.post<LoginResponse>('/api/auth/login', { email, password });
  }

  getToken(): string | null {
    return localStorage.getItem('auth_token');
  }

  /** Storing a token means a (new) sign-in: forget any cached profile from a previous session. */
  setToken(token: string): void {
    localStorage.setItem('auth_token', token);
    this.resetSession();
  }

  /** Every sign-out path (logout, expiry, rejected token) ends here, so the cached profile is reset too. */
  clearToken(): void {
    localStorage.removeItem('auth_token');
    this.resetSession();
  }

  private resetSession(): void {
    this.tierService.clear();
    this.sessionEnded$.next();
  }

  logout(): void {
    if (this.useCognito) {
      this.cognitoAuth.logout();
    }
    this.clearToken();
  }

  isAuthenticated(): boolean {
    const token = this.getToken();
    if (!token) return false;
    if (this.isTokenExpired(token)) {
      this.clearToken();
      return false;
    }
    return true;
  }

  isTokenExpired(token: string): boolean {
    try {
      const payload = JSON.parse(atob(token.split('.')[1]));
      return Date.now() > payload.exp * 1000;
    } catch {
      return true;
    }
  }
}
