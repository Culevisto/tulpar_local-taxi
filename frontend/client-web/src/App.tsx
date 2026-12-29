import type { ComponentType } from 'react';
import { NavLink, Navigate, Outlet, useNavigate } from 'react-router-dom';
import { I18nProvider, useI18n } from './i18n';
import { Active } from './screens/Active';
import { Booking } from './screens/Booking';
import { History } from './screens/History';
import { Login } from './screens/Login';
import { Profile } from './screens/Profile';
import { Track } from './screens/Track';
import { DraftProvider } from './state/draft';
import { SessionProvider, useSession } from './state/session';
import { TripProvider } from './state/trip';
import { isTerminal } from './api/types';
import { useTrip } from './state/trip';
import { cx, EmptyState, ErrorBox, LangSwitch, Logo, Spinner, ThemeButton, ToastProvider } from './ui/ui';
import { MapPinOff } from 'lucide-react';

let TestPanel: ComponentType | null = null;
export const setTestPanel = (c: ComponentType) => { TestPanel = c; };

function Root() {
  return <I18nProvider><ToastProvider><Outlet />{TestPanel && <TestPanel />}</ToastProvider></I18nProvider>;
}

function Passenger() {
  return <SessionProvider><Gate /></SessionProvider>;
}
function Gate() {
  const { state, retry } = useSession();
  if (state.kind === 'loading') return <div className="min-h-dvh flex items-center justify-center text-brand"><Spinner className="w-8 h-8" /></div>;
  if (state.kind === 'failed') return <div className="min-h-dvh flex items-center justify-center p-4"><div className="w-full max-w-sm space-y-4"><div className="flex items-center gap-2 justify-center"><Logo /><b>Tulpar</b></div><ErrorBox error={state.error} onRetry={retry} /></div></div>;
  if (state.kind === 'guest') return <div className="min-h-dvh flex flex-col"><Login /></div>;
  return <TripProvider><DraftProvider><Shell /></DraftProvider></TripProvider>;
}

function Shell() {
  const { t } = useI18n();
  const { saveLocale } = useSession();
  const { trip } = useTrip();
  const live = !!trip && !isTerminal(trip.status);
  const links = [['/', t.nav.booking], ['/active', t.nav.active], ['/trips', t.nav.history], ['/profile', t.nav.profile]] as const;
  return (
    <div className="min-h-dvh flex flex-col">
      <header className="sticky top-0 z-50 bg-surface/90 backdrop-blur-md border-b border-bordercol px-4 min-h-14 flex flex-wrap items-center justify-between gap-x-2 gap-y-1 py-2 md:py-0">
        <NavLink to="/" className="flex items-center gap-2 shrink-0"><Logo /><span className="font-bold text-base tracking-tight">Tulpar</span><span className="hidden sm:inline-flex items-center px-2 py-0.5 rounded-full text-[11px] font-medium bg-elevated border border-bordercol text-muted">Bishkek</span></NavLink>
        <nav className="order-3 md:order-none w-full md:w-auto flex items-center justify-between md:justify-start gap-1 overflow-x-auto p-1 bg-elevated/70 border border-bordercol rounded-full">
          {links.map(([to, label]) => (
            <NavLink key={to} to={to} end className={({ isActive }) => cx('whitespace-nowrap px-2.5 sm:px-3 py-1 rounded-full text-xs font-medium transition-all flex items-center gap-1.5', isActive ? 'bg-brand text-white shadow-sm' : 'text-muted hover:text-txt')}>
              {label}{to === '/active' && live && <span className="w-1.5 h-1.5 rounded-full bg-warning" />}
            </NavLink>
          ))}
        </nav>
        <div className="flex items-center gap-2 shrink-0"><LangSwitch onChange={saveLocale} /><ThemeButton /></div>
      </header>
      <main className="flex-1 flex flex-col relative"><Outlet /></main>
    </div>
  );
}

function NotFound() {
  const { t } = useI18n();
  const nav = useNavigate();
  return <div className="max-w-xl w-full mx-auto px-4 py-8"><EmptyState icon={<MapPinOff className="w-6 h-6" />} title={t.common.notFound}><button type="button" onClick={() => nav('/')} className="btn-primary px-5 py-2.5 text-sm mx-auto">{t.common.toBooking}</button></EmptyState></div>;
}

export const routes = [{
  element: <Root />,
  children: [
    { path: '/track/:token', element: <Track /> },
    {
      element: <Passenger />,
      children: [
        { path: '/', element: <Booking /> }, { path: '/active', element: <Active /> }, { path: '/trips', element: <History /> }, { path: '/profile', element: <Profile /> },
        { path: '/auth/login', element: <Navigate to="/" replace /> }, { path: '*', element: <NotFound /> },
      ],
    },
  ],
}];
