import { keepPreviousData, QueryClient, QueryClientProvider, useQueryClient } from '@tanstack/react-query';
import { AlertTriangle, Building2, History, LayoutDashboard, LogOut, MapPin, Menu, Route as RouteIcon, Settings as SettingsIcon, UserCheck, Users, X } from 'lucide-react';
import { useEffect, useState, type ComponentType, type ReactNode } from 'react';
import { Link, NavLink, Outlet, useLocation, useRouteError, type RouteObject } from 'react-router-dom';
import { ApiError } from './api/http';
import { I18nProvider, useI18n } from './i18n';
import { Audit } from './screens/Audit';
import { Complaints } from './screens/Complaints';
import { Dashboard } from './screens/Dashboard';
import { DriverDrawer, Drivers } from './screens/Drivers';
import { EntryPoints } from './screens/EntryPoints';
import { Login } from './screens/Login';
import { Organizations } from './screens/Organizations';
import { Settings } from './screens/Settings';
import { Staff } from './screens/Staff';
import { TripDrawer, Trips } from './screens/Trips';
import { SessionProvider, useSession } from './state/session';
import { cx, Forbidden, LangSwitch, LogoMark, ThemeButton, ToastProvider } from './ui/ui';

let TestPanel: ComponentType | null = null;
export const setTestPanel = (c: ComponentType) => { TestPanel = c; };

const client = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 5_000, placeholderData: keepPreviousData,
      // Повторяем только сбои сети и сервера. 4xx и 429 повторять самим нельзя.
      retry: (n, e) => n < 1 && e instanceof ApiError && (e.code === 'NETWORK' || e.status >= 500),
      networkMode: 'always',
    },
  },
});

function Root() {
  return <I18nProvider><QueryClientProvider client={client}><ToastProvider><SessionProvider><LocaleSync /><Gate /></SessionProvider>{TestPanel && <TestPanel />}</ToastProvider></QueryClientProvider></I18nProvider>;
}
/** Сервер отвечает на языке из Accept-Language, поэтому при смене языка данные перечитываем. */
function LocaleSync() {
  const { lang } = useI18n(), qc = useQueryClient();
  const [first] = useState(lang);
  const [seen, setSeen] = useState(first);
  useEffect(() => { if (seen !== lang) { setSeen(lang); void qc.invalidateQueries(); } }, [lang, seen, qc]);
  return null;
}
function Gate() {
  const { me } = useSession();
  return me ? <Shell /> : <Login />;
}

function Shell() {
  const { t } = useI18n();
  const { me, isAdmin, signOut } = useSession();
  const [open, setOpen] = useState(false);
  const { pathname } = useLocation();
  useEffect(() => setOpen(false), [pathname]);
  const items = [
    ['/', LayoutDashboard, t.nav.dashboard], ['/drivers', UserCheck, t.nav.drivers], ['/trips', RouteIcon, t.nav.trips], ['/entry-points', MapPin, t.nav.entrypoints],
    ['/organizations', Building2, t.nav.organizations], ['/complaints', AlertTriangle, t.nav.complaints], ['/audit', History, t.nav.audit],
    ...(isAdmin ? [['/settings', SettingsIcon, t.nav.settings], ['/staff', Users, t.nav.staff]] as const : []),
  ] as const;
  return (
    <div className="h-dvh flex bg-canvas">
      {open && <div className="fixed inset-0 z-40 bg-black/45 md:hidden" onClick={() => setOpen(false)} />}
      <aside className={cx('w-64 shrink-0 flex-col bg-surface border-r border-bordercol md:flex md:static', open ? 'flex fixed inset-y-0 left-0 z-50' : 'hidden')}>
        <div className="h-14 px-4 flex items-center gap-2.5 border-b border-bordercol shrink-0">
          <LogoMark /><div className="flex-1"><div className="font-bold text-sm leading-tight">Tulpar CRM</div><div className="text-[10px] text-muted">{t.brandSub}</div></div>
          <button type="button" className="md:hidden text-muted" aria-label={t.common.close} onClick={() => setOpen(false)}><X className="w-4 h-4" /></button>
        </div>
        <nav className="flex-1 p-3 space-y-1 overflow-y-auto">
          {items.map(([to, Icon, label]) => (
            <NavLink key={to} to={to} end={to === '/'} className={({ isActive }) => cx('w-full px-3 py-2 rounded-btn text-xs font-semibold flex items-center justify-between transition-colors', isActive ? 'bg-brand/10 text-brand' : 'text-muted hover:bg-elevated hover:text-txt')}>
              <span className="flex items-center gap-2.5"><Icon className="w-4 h-4" /> {label}</span>
              {(to === '/settings' || to === '/staff') && <span className="text-[9px] px-1.5 py-0.5 rounded bg-danger/10 text-danger font-bold">ADMIN</span>}
            </NavLink>
          ))}
        </nav>
        <div className="p-3 border-t border-bordercol">
          <button type="button" onClick={() => void signOut()} className="w-full px-3 py-2 rounded-btn border border-bordercol hover:border-danger text-xs font-semibold text-muted hover:text-danger flex items-center justify-center gap-2"><LogOut className="w-3.5 h-3.5" /> {t.signOut}</button>
        </div>
      </aside>
      <div className="flex-1 flex flex-col min-w-0">
        <header className="h-14 px-4 sm:px-6 bg-surface border-b border-bordercol flex items-center justify-between gap-2 shrink-0">
          <div className="flex items-center gap-2 min-w-0">
            <button type="button" className="md:hidden w-8 h-8 -ml-1 flex items-center justify-center" aria-label={t.menu} aria-expanded={open} onClick={() => setOpen(true)}><Menu className="w-5 h-5" /></button>
            {me && <><span className="text-xs font-semibold text-muted hidden sm:inline">{t.role}:</span><span className={cx('px-2.5 py-1 rounded-full text-[11px] font-bold text-white', me.role === 'ADMIN' ? 'bg-danger' : 'bg-accent')}>{me.role}</span></>}
            <span className="text-xs text-muted truncate hidden sm:inline" title={me?.fullName}>{me?.email}</span>
          </div>
          <div className="flex items-center gap-2 shrink-0"><LangSwitch /><ThemeButton /></div>
        </header>
        <main className="flex-1 p-4 sm:p-6 overflow-y-auto"><Outlet /></main>
      </div>
    </div>
  );
}

const Home = () => { const { t } = useI18n(); return <Link to="/" className="btn-brand">{t.forbidden.back}</Link>; };
/** Разделы ADMIN: у MANAGER их нет в меню, а по прямой ссылке открывается экран 403. */
function AdminOnly({ children }: { children: ReactNode }) {
  const { isAdmin } = useSession();
  return isAdmin ? children : <Forbidden action={<Home />} />;
}
function NotFound() {
  const { t } = useI18n();
  return <div className="card p-10 text-center space-y-3 max-w-lg mx-auto mt-10"><h1 className="text-lg font-bold">{t.notFound.title}</h1><p className="text-xs text-muted">{t.notFound.desc}</p><Home /></div>;
}
function CrashText() {
  const { t } = useI18n(), err = useRouteError();
  console.error(err);
  return <div className="min-h-dvh flex items-center justify-center p-4"><div className="card p-8 text-center space-y-3 max-w-md"><AlertTriangle className="w-8 h-8 mx-auto text-danger" /><h1 className="text-lg font-bold">{t.common.boundaryTitle}</h1><p className="text-xs text-muted">{t.common.boundaryDesc}</p><button type="button" className="btn-brand" onClick={() => location.reload()}>{t.common.reload}</button></div></div>;
}

export const routes: RouteObject[] = [{
  element: <Root />, errorElement: <I18nProvider><CrashText /></I18nProvider>,
  children: [
    { path: '/', element: <Dashboard /> },
    { path: '/drivers', element: <Drivers />, children: [{ path: ':driverId', element: <DriverDrawer /> }] },
    { path: '/trips', element: <Trips />, children: [{ path: ':tripId', element: <TripDrawer /> }] },
    { path: '/entry-points', element: <EntryPoints /> },
    { path: '/organizations', element: <Organizations /> },
    { path: '/complaints', element: <Complaints /> },
    { path: '/audit', element: <Audit /> },
    { path: '/settings', element: <AdminOnly><Settings /></AdminOnly> },
    { path: '/staff', element: <AdminOnly><Staff /></AdminOnly> },
    { path: '*', element: <NotFound /> },
  ],
}];
