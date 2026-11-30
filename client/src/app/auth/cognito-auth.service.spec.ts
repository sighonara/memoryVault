import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { CognitoAuthService } from './cognito-auth.service';
import { ConfigService } from '../shared/config';

vi.mock('amazon-cognito-identity-js', () => {
  class CognitoUserPool {}
  class AuthenticationDetails {}
  class CognitoUser {
    authenticateUser(_details: unknown, callbacks: { onSuccess: (r: unknown) => void }) {
      callbacks.onSuccess({
        getIdToken: () => ({
          payload: { email: 'a@b.c', 'custom:role': 'OWNER' },
          getJwtToken: () => 'jwt',
        }),
      });
    }
  }
  return { CognitoUserPool, AuthenticationDetails, CognitoUser };
});

describe('CognitoAuthService', () => {
  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        { provide: ConfigService, useValue: { cognito: { userPoolId: 'pool', clientId: 'client' } } },
      ],
    });
  });

  it('does not take a role from the token claims', async () => {
    const response = await firstValueFrom(TestBed.inject(CognitoAuthService).login('a@b.c', 'pw'));
    expect(response.token).toBe('jwt');
    expect(response.email).toBe('a@b.c');
    expect(response.role).toBeUndefined();
  });
});
