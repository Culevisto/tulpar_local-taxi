import { CheckCircle2, LinkIcon, ShieldCheck, WifiOff, XCircle } from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useParams } from 'react-router-dom';
import { api } from '../api/endpoints';
import { toApiError, type ApiError } from '../api/http';
import { isTerminal, type TrackDto } from '../api/types';
import { useI18n } from '../i18n';
import { decodePolyline, formatMMSS, formatTime, pickupEtaSeconds } from '../lib/util';
import { MapView } from '../map/MapView';
import { getRealtime } from '../state/trip';
import { cx, ErrorBox, LangSwitch, Logo, Row, Skeleton } from '../ui/ui';
import { carName } from './Active';

/** Публичная страница: без входа и без личных данных. */
export function Track() {
  const { token = '' } = useParams();
  const { t } = useI18n();
  const [data, setData] = useState<TrackDto | null>(null);
  const [gone, setGone] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const [online, setOnline] = useState(true);
  const live = useRef(true);
  const heardAt = useRef(0);

  const load = useCallback(async () => {
    try { const d = await api.track(token); if (live.current) { setData(d); setError(null); } }
    catch (e) {
      const err = toApiError(e);
      if (!live.current) return;
      if (err.code === 'SHARE_LINK_REVOKED_OR_EXPIRED') setGone(true); else setError(err);
    }
  }, [token]);

  useEffect(() => { live.current = true; setData(null); setGone(false); setError(null); void load(); return () => { live.current = false; }; }, [load]);

  const over = gone || error?.code === 'RESOURCE_NOT_FOUND' || (!!data && isTerminal(data.status));
  const listen = !!data && !over;
  useEffect(() => {
    if (!listen) return;
    return getRealtime().track(token, {
      onEvent(e) {
        heardAt.current = Date.now();
        if (e.eventType === 'TRACK_TERMINATED') {
          const { status } = e;
          if (status === 'REVOKED') setGone(true);
          else setData((d) => (d ? { ...d, status, driverLocation: null, routePolyline: null, etaSeconds: null, completedAt: e.completedAt, progressPercent: status === 'COMPLETED' ? 100 : d.progressPercent } : d));
          return;
        }
        setData((d) => {
          // Имя водителя и машина приходят только через REST: дочитываем, когда водитель появился.
          if (d && !d.vehicle) void load();
          return d && { ...d, status: e.status, driverLocation: { lat: e.lat, lng: e.lng, heading: e.heading, updatedAt: e.timestamp }, etaSeconds: e.etaSeconds, progressPercent: e.progressPercent };
        });
      },
      onOnline() { setOnline(true); void load(); },
      onOffline() { setOnline(false); },
    });
  }, [listen, token, load]);
  useEffect(() => {
    if (!listen) return;
    // В этот канал сервер пишет, только когда машина движется. «Водитель назначен» и «водитель на месте» без движения
    // не приходят, а после перезапуска сервера события пропадают совсем. Поэтому в тишине дочитываем через REST.
    const i = setInterval(() => { if (!online || Date.now() - heardAt.current > 9_000) void load(); }, 10_000);
    return () => clearInterval(i);
  }, [listen, online, load]);

  const route = useMemo(() => decodePolyline(data?.routePolyline), [data?.routePolyline]);
  const from = data?.pickupAddress ?? undefined, to = data?.dropoffAddress ?? undefined;
  const pins = useMemo(() => (route ? [{ ...route[0]!, label: from }, { ...route[route.length - 1]!, label: to, end: true }] : []), [route, from, to]);
  const { driverFirstName: driver, vehicle } = data ?? {};
  // До начала поездки etaSeconds с сервера — это длина всей поездки, поэтому показываем время до посадки (см. pickupEtaSeconds).
  const riding = data?.status === 'IN_PROGRESS', arrived = data?.status === 'DRIVER_ARRIVED';
  const eta = riding ? data.etaSeconds : !arrived && data?.driverLocation && route ? pickupEtaSeconds(data.driverLocation, route[0]!) : null;

  let body: ReactNode;
  if (gone) body = <Final tone="muted" icon={<LinkIcon className="w-8 h-8" />} title={t.track.goneTitle} sub={t.track.goneSub} />;
  else if (error?.code === 'RESOURCE_NOT_FOUND') body = <Final tone="muted" icon={<LinkIcon className="w-8 h-8" />} title={t.track.missingTitle} sub={t.track.missingSub} />;
  else if (!data) body = <div className="flex-1 p-4 space-y-3">{error ? <ErrorBox error={error} onRetry={() => { setError(null); void load(); }} /> : <><Skeleton className="h-2/3" /><Skeleton className="h-20" /></>}</div>;
  else if (data.status === 'COMPLETED') body = (
    <Final tone="success" icon={<CheckCircle2 className="w-8 h-8" />} title={data.completedAt ? `${t.track.completedAt} ${formatTime(data.completedAt)}` : t.track.completedTitle} sub={t.track.completedSub}>
      {(driver || vehicle) && <div className="w-full p-3.5 rounded-[12px] bg-elevated border border-bordercol text-left text-xs space-y-1.5">
        {driver && <Row label={t.track.driver}><b>{driver}</b></Row>}{vehicle && <><Row label={t.track.vehicle}>{carName(vehicle)}</Row><Row label={t.track.plate}><span className="tabular-mono font-bold">{vehicle.plateNumber}</span></Row></>}
      </div>}
    </Final>
  );
  else if (over) body = <Final tone="danger" icon={<XCircle className="w-8 h-8" />} title={data.status === 'NO_DRIVER_FOUND' ? t.active.noDriverTitle : t.track.cancelledTitle} sub={data.status === 'NO_DRIVER_FOUND' ? t.track.noDriverSub : t.track.cancelledSub} />;
  else body = <>
    <div className="flex-1 relative min-h-0">
      <div className="absolute inset-0 z-0"><MapView pins={pins} route={route} car={data.driverLocation} fitCar={!riding && !arrived} /></div>
      <div className="absolute top-3 left-3 z-10 inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full bg-surface/90 backdrop-blur border border-bordercol text-[11px] font-semibold text-brand">{online ? <span className="w-1.5 h-1.5 rounded-full bg-brand" /> : <WifiOff className="w-3 h-3 text-warning" />}{online ? t.track.badge : t.active.reconnecting}</div>
    </div>
    <div className="p-4 bg-surface border-t border-bordercol space-y-3 shrink-0">
      <div className="flex items-center justify-between gap-3">
        <div><div className="text-[11px] text-muted">{riding ? t.track.eta : t.track.etaPickup}</div><div className="tabular-mono text-2xl font-bold text-brand">{eta == null ? '—' : riding ? formatMMSS(eta) : `≈ ${Math.max(1, Math.round(eta / 60))} ${t.common.min}`}</div><div className="text-[11px] font-semibold" data-testid="track-status">{t.status[data.status]}</div></div>
        <div className="text-right">{driver || vehicle ? <><div className="font-bold text-sm">{driver}</div><div className="text-xs text-muted">{carName(vehicle)}</div>{vehicle && <div className="tabular-mono text-xs font-bold mt-0.5 px-2 py-0.5 rounded bg-elevated border border-bordercol inline-block">{vehicle.plateNumber}</div>}</> : <span className="text-xs text-muted">{t.track.waiting}</span>}</div>
      </div>
      <div className="w-full h-2 rounded-full bg-bordercol overflow-hidden"><div className="h-full bg-brand rounded-full transition-all duration-700" style={{ width: `${data.progressPercent}%` }} /></div>
      <div className="flex items-center justify-center gap-1.5 text-[11px] text-muted pt-1"><ShieldCheck className="w-3.5 h-3.5 text-success" />{t.track.privacy}</div>
    </div>
  </>;

  return (
    <div className="min-h-dvh sm:flex sm:items-center sm:justify-center sm:p-8 bg-canvas">
      <main className="w-full h-dvh sm:max-w-[390px] sm:h-[680px] bg-surface sm:border-[6px] border-bordercol sm:rounded-[36px] overflow-hidden sm:shadow-2xl flex flex-col">
        <header className="h-14 px-4 flex items-center justify-between border-b border-bordercol bg-surface shrink-0 z-10"><div className="flex items-center gap-2"><Logo small /><span className="font-bold text-sm">Tulpar</span></div><LangSwitch /></header>
        {body}
      </main>
    </div>
  );
}

function Final({ tone, icon, title, sub, children }: { tone: 'success' | 'danger' | 'muted'; icon: ReactNode; title: string; sub: string; children?: ReactNode }) {
  return (
    <div className="flex-1 flex flex-col items-center justify-center p-6 text-center space-y-4" role="status">
      <div className={cx('w-16 h-16 rounded-full border flex items-center justify-center', tone === 'success' ? 'bg-success/15 border-success/30 text-success' : tone === 'danger' ? 'bg-danger/10 border-danger/30 text-danger' : 'bg-elevated border-bordercol text-muted')}>{icon}</div>
      <h1 className="text-xl font-bold tracking-tight">{title}</h1><p className="text-sm text-muted">{sub}</p>{children}
    </div>
  );
}
