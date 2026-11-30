import { TestBed } from '@angular/core/testing';
import { StatsPanelComponent } from './stats-panel';

/**
 * Plain Vitest does not run the Angular compiler, so signal inputs cannot be bound
 * in a rendered fixture. The template calls formatBytes() for the storage figure,
 * so the display logic is tested on the component instance.
 */
describe('StatsPanelComponent storage display', () => {
  function component(): StatsPanelComponent {
    return TestBed.runInInjectionContext(() => new StatsPanelComponent());
  }

  it('renders a dash when storage usage is not available', () => {
    expect(component().formatBytes(null)).toBe('—');
    expect(component().formatBytes(undefined)).toBe('—');
  });

  it('formats a known storage figure', () => {
    expect(component().formatBytes(2048)).toBe('2.0 KB');
    expect(component().formatBytes(0)).toBe('0 B');
  });
});
