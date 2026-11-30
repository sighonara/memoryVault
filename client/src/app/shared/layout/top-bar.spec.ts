import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { TestBed } from '@angular/core/testing';
import { computed, signal } from '@angular/core';
import { provideRouter } from '@angular/router';
import { TopBarComponent } from './top-bar';
import { AuthService } from '../../auth/auth.service';
import { WebSocketService } from '../../core/services/websocket.service';
import { TierService } from '../../core/services/tier.service';
import { UserProfile, UserRole } from '../../core/models/user-profile.model';

describe('TopBarComponent', () => {
  const profile = signal<UserProfile | null>(null);

  function render(role: UserRole | null): HTMLElement {
    profile.set(role ? { id: 'abc', email: 'a@b.c', displayName: 'A', tier: 'FREE', role } : null);
    const fixture = TestBed.createComponent(TopBarComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  beforeEach(() => {
    // Plain Vitest cannot resolve external templateUrl/styleUrl, so feed the real template in directly.
    const template = readFileSync(resolve(process.cwd(), 'src/app/shared/layout/top-bar.html'), 'utf-8');
    TestBed.overrideComponent(TopBarComponent, {
      set: { template, templateUrl: undefined, styleUrl: undefined, styles: [] },
    });
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { logout: vi.fn() } },
        { provide: WebSocketService, useValue: { disconnect: vi.fn() } },
        { provide: TierService, useValue: { profile, isOwner: computed(() => profile()?.role === 'OWNER') } },
      ],
    });
  });

  function adminLink(el: HTMLElement): Element | undefined {
    return Array.from(el.querySelectorAll('a')).find((a) => a.textContent?.trim() === 'Admin');
  }

  it('hides the Admin link for a viewer', () => {
    expect(adminLink(render('VIEWER'))).toBeUndefined();
  });

  it('hides the Admin link while the profile is not loaded', () => {
    expect(adminLink(render(null))).toBeUndefined();
  });

  it('shows the Admin link for an owner', () => {
    expect(adminLink(render('OWNER'))).toBeDefined();
  });
});
