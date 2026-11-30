import { Routes } from '@angular/router';
import { authGuard } from './auth/auth.guard';
import { ownerGuard } from './auth/owner.guard';
import { AppLayoutComponent } from './shared/layout/app-layout';

export const routes: Routes = [
  {
    path: 'login',
    loadComponent: () => import('./auth/login/login').then(m => m.LoginComponent),
  },
  {
    path: 'signup',
    loadComponent: () => import('./auth/signup/signup.component').then(m => m.SignupComponent),
  },
  {
    path: '',
    canActivate: [authGuard],
    component: AppLayoutComponent,
    children: [
      { path: '', redirectTo: 'reader', pathMatch: 'full' },
      {
        path: 'reader',
        loadComponent: () => import('./reader/reader').then(m => m.ReaderComponent)
      },
      {
        path: 'bookmarks',
        loadChildren: () => import('./bookmarks/bookmarks.routes').then(m => m.BOOKMARKS_ROUTES)
      },
      {
        path: 'youtube',
        loadComponent: () => import('./youtube/youtube').then(m => m.YoutubeComponent)
      },
      {
        path: 'admin',
        canActivate: [ownerGuard],
        loadComponent: () => import('./admin/admin').then(m => m.AdminComponent)
      },
      {
        path: 'search',
        loadComponent: () => import('./search/search').then(m => m.SearchComponent)
      },
      {
        path: 'billing',
        loadComponent: () => import('./feature-billing/billing.component').then(m => m.BillingComponent)
      },
      {
        path: 'billing/success',
        loadComponent: () => import('./feature-billing/billing-success.component').then(m => m.BillingSuccessComponent)
      },
      {
        path: 'billing/cancelled',
        loadComponent: () => import('./feature-billing/billing-cancelled.component').then(m => m.BillingCancelledComponent)
      },
    ],
  },
];
