import { CheckCircle2, Info, Lock, Phone, QrCode, Route as RouteIcon, SearchX, Share2, Shield, Star, WifiOff, XCircle } from 'lucide-react';
import { useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { isTerminal, type TripDriver, type TripDto, type TripStatus, type TripVehicle } from '../api/types';
import { useI18n } from '../i18n';
import { decodePolyline, formatMoney, pickupEtaSeconds } from '../lib/util';
import { MapView } from '../map/MapView';
import { CancelModal, QrModal, RateModal, ShareModal } from '../modals/modals';
import { useTrip } from '../state/trip';
import { cx, EmptyState, ErrorBox, Pill, Skeleton, Spinner } from '../ui/ui';
import { barrier } from './AddressField';

const STEPS: TripStatus[] = ['SEARCHING_DRIVER', 'DRIVER_ASSIGNED', 'DRIVER_EN_ROUTE', 'DRIVER_ARRIVED', 'IN_PROGRESS', 'COMPLETED'];
export const carName = (v?: Pick<TripVehicle, 'make' | 'model' | 'color'> | null) => [v?.color, v?.make, v?.model].filter(Boolean).join(' ');

export function DriverCard({ d, action }: { d: TripDriver; action?: React.ReactNode }) {
  return (
    <div className="p-3.5 rounded-[12px] bg-elevated border border-bordercol flex items-center gap-3">
      <div className="w-12 h-12 rounded-full bg-brand/15 border border-brand/30 flex items-center justify-center font-bold text-brand text-lg shrink-0">{d.firstName?.[0] ?? '•'}</div>
      <div className="flex-1 min-w-0">
        <div className="flex items-center gap-2"><span className="font-bold text-sm truncate">{d.firstName}</span>{!!d.ratingAverage && <span className="text-xs font-semibold text-warning">★ {d.ratingAverage.toFixed(1)}</span>}</div>
        <div className="text-xs text-muted">{carName(d.vehicle)}</div>
        {d.vehicle?.plateNumber && <div className="mt-1 inline-flex items-center px-2 py-0.5 rounded bg-surface border border-bordercol tabular-mono text-xs font-bold tracking-wide">{d.vehicle.plateNumber}</div>}
      </div>
      {action}
    </div>
  );
}

/** Правило 50% считает сервер, сайт показывает его ответ. */
export const canCancel = (t: TripDto) => !isTerminal(t.status) && t.cancellationAllowed;

export function Active() {
  const { t } = useI18n();
  const { trip, eta: etaSeconds, error, online, reload, setTrip, dismiss } = useTrip();
  const nav = useNavigate();
  const [modal, setModal] = useState<'cancel' | 'qr' | 'share' | 'rate' | 'report' | null>(null);
  const route = useMemo(() => decodePolyline(trip?.routePolyline), [trip?.routePolyline]);

  if (!trip) {
    return (
      <div className="flex-1 max-w-xl w-full mx-auto px-4 py-8">
        {error ? <ErrorBox error={error} onRetry={() => void reload()} />
          : trip === undefined ? <div className="space-y-3" aria-busy><Skeleton className="h-10" /><Skeleton className="h-24" /><Skeleton className="h-40" /></div>
          : <EmptyState icon={<RouteIcon className="w-6 h-6" />} title={t.active.emptyTitle} desc={t.active.emptyDesc}><button type="button" onClick={() => nav('/')} className="btn-primary px-5 py-2.5 text-sm mx-auto">{t.common.toBooking}</button></EmptyState>}
      </div>
    );
  }

  const s = trip.status, over = isTerminal(s), riding = s === 'IN_PROGRESS';
  const step = STEPS.indexOf(s === 'CREATED' ? 'SEARCHING_DRIVER' : s);
  const progress = Math.round(trip.progressPercent);
  const cancellable = canCancel(trip);
  const { stops, paymentStatus: pay } = trip;
  // Раньше IN_PROGRESS сервер отвечает на qr-intent ошибкой INVALID_TRIP_TRANSITION.
  const canPayQr = trip.paymentMethod === 'MOCK_QR' && (pay === 'PENDING' || pay === 'FAILED') && (riding || s === 'COMPLETED');
  const pins = stops.map((x, i) => ({ lat: x.lat, lng: x.lng, label: x.address, code: x.barrierCode, end: i === stops.length - 1 }));
  const leave = () => { dismiss(); nav('/'); };
  const car = trip.driver?.currentLocation;
  const seconds = riding ? etaSeconds : car && stops[0] ? pickupEtaSeconds(car, stops[0]) : null;
  const eta = seconds !== null ? Math.max(1, Math.round(seconds / 60)) : null;

  return (
    <div className="relative flex-1 sm:min-h-[calc(100vh-3.5rem)] sm:overflow-hidden">
      <div className="absolute inset-x-0 top-0 h-[46vh] sm:h-full z-0"><MapView pins={pins} route={route} car={over ? null : car} traffic={!over} fitCar={step === 1 || step === 2} panel /></div>
      <section className="panel" aria-label={t.nav.active}>
        {!online && <div role="status" className="flex items-center gap-2 p-2.5 rounded-btn bg-warning/10 border border-warning/30 text-warning text-xs font-semibold"><WifiOff className="w-4 h-4" />{t.active.reconnecting}</div>}
        {error && online && <ErrorBox error={error} onRetry={() => void reload()} />}

        {step >= 0 && (
          <div>
            <div className="flex items-center justify-between mb-2"><span className="text-xs font-bold uppercase tracking-wider text-brand" data-testid="status">{s}</span><span className="tabular-mono text-xs font-semibold text-muted">{step + 1}/6</span></div>
            <div className="grid grid-cols-6 gap-1" aria-hidden>{STEPS.map((x, i) => <span key={x} title={t.status[x]} className={cx('h-2 rounded-full transition-colors', i <= step ? 'bg-brand' : 'bg-bordercol')} />)}</div>
            <div className="text-xs font-medium text-muted mt-1.5" aria-live="polite">{t.status[s]}</div>
          </div>
        )}

        {step === 0 && (
          <div className="p-4 rounded-[12px] bg-elevated border border-bordercol flex items-center gap-3">
            <div className="w-12 h-12 rounded-full bg-brand/15 border border-brand/30 flex items-center justify-center text-brand shrink-0"><Spinner className="w-5 h-5" /></div>
            <div><div className="font-bold text-sm">{t.active.driverPending}</div><div className="text-xs text-muted">{t.active.driverPendingDesc}</div></div>
          </div>
        )}
        {s === 'COMPLETED' && <Result tone="success" icon={<CheckCircle2 className="w-6 h-6" />} title={t.active.doneTitle} />}
        {s === 'CANCELLED' && <Result tone="danger" icon={<XCircle className="w-6 h-6" />} title={t.active.cancelledTitle} desc={t.active.cancelledDesc} status={s} />}
        {s === 'NO_DRIVER_FOUND' && <Result tone="danger" icon={<SearchX className="w-6 h-6" />} title={t.active.noDriverTitle} desc={t.active.noDriverDesc} status={s} />}

        {trip.driver && <DriverCard d={trip.driver} action={trip.driver.phone && <a href={`tel:${trip.driver.phone}`} aria-label={`${t.active.call} ${trip.driver.phone}`} title={trip.driver.phone} className="w-10 h-10 rounded-full bg-brand text-white flex items-center justify-center shrink-0"><Phone className="w-4 h-4" /></a>} />}
        {trip.womenOnly && <Pill className="inline-flex items-center gap-1.5 bg-women/10 text-women"><Shield className="w-3 h-3" />{t.active.womenBadge}</Pill>}

        {s === 'DRIVER_ARRIVED' ? <p className="text-sm font-bold text-success">{t.active.arrived}</p>
          : eta !== null && !over && step > 0 && <div className="flex justify-between items-baseline"><span className="text-xs font-semibold text-muted">{riding ? t.active.etaDrop : t.active.etaPickup}</span><span className="tabular-mono text-lg font-bold text-brand">{riding ? '' : '≈ '}{eta} {t.common.min}</span></div>}

        {riding && (
          <div className="space-y-2">
            <div className="flex items-center justify-between text-xs"><span className="font-semibold text-muted">{t.active.routeProgress}</span><span className={cx('tabular-mono font-bold', progress >= 50 ? 'text-warning' : 'text-brand')}>{progress}%</span></div>
            <div role="progressbar" aria-valuenow={progress} aria-valuemin={0} aria-valuemax={100} aria-label={t.active.routeProgress} className="w-full h-2 rounded-full bg-bordercol overflow-hidden"><div className="h-full bg-brand transition-all duration-700" style={{ width: `${progress}%` }} /></div>
          </div>
        )}

        {!!stops.length && (
          <div className="space-y-1.5 pl-1 border-l-2 border-brand/40 ml-2" aria-label={t.active.route}>
            {stops.map((x, i) => (
              <div key={x.id} className="flex items-center gap-2 min-h-9 px-2.5 rounded-btn bg-elevated border border-bordercol text-xs">
                <span className={cx('w-4 h-4 rounded-full font-bold text-[10px] flex items-center justify-center shrink-0', x.status === 'COMPLETED' ? 'bg-success/20 text-success' : 'bg-brand/20 text-brand')}>{x.status === 'COMPLETED' ? '✓' : i + 1}</span>
                <span className="truncate flex-1" title={x.address}>{x.address}</span>
                {x.barrierCode && <span className="tabular-mono font-bold text-accent">{barrier(x.barrierCode)}</span>}
              </div>
            ))}
          </div>
        )}

        {s !== 'CANCELLED' && s !== 'NO_DRIVER_FOUND' && (
          <div className="p-3 rounded-[12px] bg-elevated border border-bordercol space-y-2">
            <div className="flex items-center justify-between text-xs"><span className="font-semibold">{t.active.payment}: {trip.paymentMethod}</span><Pill className={pay === 'PAID' ? 'bg-success/10 text-success' : pay === 'FAILED' ? 'bg-danger/10 text-danger' : 'bg-warning/10 text-warning'}>{t.active.paymentStatus[pay]}</Pill></div>
            <div className="flex justify-between text-sm font-bold"><span>{t.booking.total}</span><span className="tabular-mono">{formatMoney(trip.lockedFareMinorUnits, trip.currency)}</span></div>
            {pay !== 'PAID' && trip.paymentMethod === 'CASH' && <p className="text-[11px] text-muted">{t.active.cashHint}</p>}
            {trip.paymentMethod === 'ORGANIZATION_INVOICE' && <p className="text-[11px] text-muted">{t.active.invoiceHint}</p>}
            {trip.paymentMethod === 'MOCK_QR' && !canPayQr && pay === 'PENDING' && <p className="text-[11px] text-muted">{t.active.qrHint}</p>}
            {s === 'COMPLETED' && canPayQr && <button type="button" onClick={() => setModal('qr')} className="btn-primary w-full h-10 text-xs"><QrCode className="w-4 h-4" />{t.active.payNow}</button>}
          </div>
        )}

        {!over && (
          <div className="grid grid-cols-3 gap-2">
            {([['qr', QrCode, t.active.btnQr, 'text-accent', !canPayQr], ['share', Share2, t.active.btnShare, 'text-brand', false], ['report', Star, t.active.btnRate, 'text-warning', step === 0]] as const).map(([k, Icon, text, color, off]) => (
              <button key={k} type="button" disabled={off} onClick={() => setModal(k)} className="btn-ghost p-2.5 flex-col !gap-1"><Icon className={cx('w-4 h-4', color)} /><span>{text}</span></button>
            ))}
          </div>
        )}
        {s === 'COMPLETED' && (
          <div className="grid grid-cols-2 gap-2">
            <button type="button" disabled={trip.myRatingSubmitted} onClick={() => setModal('rate')} className="btn-ghost h-10"><Star className="w-4 h-4 text-warning" />{trip.myRatingSubmitted ? t.active.rated : t.active.rate}</button>
            <button type="button" onClick={() => setModal('report')} className="btn-ghost h-10"><Info className="w-4 h-4 text-muted" />{t.active.report}</button>
          </div>
        )}

        {over ? <button type="button" onClick={leave} className={cx('w-full h-11 text-sm', s === 'COMPLETED' ? 'btn-ghost' : 'btn-primary')}>{t.active.bookAgain}</button> : (
          <div className="space-y-1.5">
            <button type="button" disabled={!cancellable} title={cancellable ? '' : t.active.cancelDisabledHint} onClick={() => setModal('cancel')} className={cx('w-full h-10', cancellable ? 'btn-danger' : 'btn-ghost text-muted')}>{cancellable ? <XCircle className="w-4 h-4" /> : <Lock className="w-4 h-4" />}{t.active.cancelBtn}</button>
            {!cancellable && <p className="text-[11px] text-warning flex items-center gap-1 justify-center"><Info className="w-3.5 h-3.5 shrink-0" />{t.active.cancelDisabledHint}</p>}
          </div>
        )}
      </section>

      {modal === 'cancel' && !over && <CancelModal trip={trip} onClose={() => setModal(null)} onDone={reload} />}
      {modal === 'qr' && <QrModal trip={trip} onClose={() => setModal(null)} onPaid={(paymentStatus) => { setTrip({ ...trip, paymentStatus }); void reload(); }} />}
      {modal === 'share' && !over && <ShareModal trip={trip} onClose={() => setModal(null)} onChange={reload} />}
      {(modal === 'rate' || modal === 'report') && <RateModal trip={trip} start={modal} onClose={() => setModal(null)} onRated={() => void reload()} />}
    </div>
  );
}

function Result({ tone, icon, title, desc, status }: { tone: 'success' | 'danger'; icon: React.ReactNode; title: string; desc?: string; status?: TripStatus }) {
  return (
    <div className="text-center space-y-2 py-2">
      <div className={cx('w-12 h-12 mx-auto rounded-full border flex items-center justify-center', tone === 'success' ? 'bg-success/15 border-success/30 text-success' : 'bg-danger/10 border-danger/30 text-danger')}>{icon}</div>
      {status && <div className="text-xs font-bold uppercase tracking-wider text-danger" data-testid="status">{status}</div>}
      <h1 className="text-lg font-bold">{title}</h1>
      {desc && <p className="text-xs text-muted">{desc}</p>}
    </div>
  );
}
