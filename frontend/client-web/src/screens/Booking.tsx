import { Activity, Award, Banknote, Building2, Car, Lock, Plus, QrCode, RotateCw, Shield, ShieldCheck, Trash2, Truck } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api } from '../api/endpoints';
import { ApiError, toApiError } from '../api/http';
import { CAR_CLASSES, isTerminal, LIMITS, type CarClass, type FareBreakdown, type OrderType, type PaymentMethod, type QuoteRequest, type QuoteResponse, type QuoteStop, type StopType } from '../api/types';
import { useI18n } from '../i18n';
import { useCountdown, useIdempotent } from '../lib/hooks';
import { decodePolyline, formatMMSS, formatMoney, inServiceArea, isStraightLine } from '../lib/util';
import { MapView, type TrafficState } from '../map/MapView';
import { useDraft, type DraftStop } from '../state/draft';
import { useSession } from '../state/session';
import { useTrip } from '../state/trip';
import { cx, ErrorBox, Row, Skeleton, Spinner, Switch, useToast } from '../ui/ui';
import { AddressField, type Place } from './AddressField';

const ICONS: Record<CarClass, typeof Car> = { ECONOMY: Car, COMFORT: ShieldCheck, BUSINESS: Award, MINIVAN: Truck };

export function Fare({ b, total, currency }: { b: FareBreakdown; total: number; currency: string }) {
  const { t } = useI18n();
  const m = (v: number) => <span className="tabular-mono">{formatMoney(v, currency)}</span>;
  return (
    <div className="text-xs space-y-1">
      <Row label={t.booking.baseFare}>{m(b.baseFareMinorUnits + b.distanceFareMinorUnits)}</Row>
      <Row label={t.booking.timeFare}>{m(b.timeFareMinorUnits)}</Row>
      <Row label={t.booking.trafficAdj}>{m(b.trafficAdjustmentMinorUnits)}</Row>
      {b.multiStopFeeMinorUnits !== 0 && <Row label={t.booking.multiStop}>{m(b.multiStopFeeMinorUnits)}</Row>}
      <div className="flex justify-between text-sm font-bold pt-1"><span>{t.booking.total}</span>{m(total)}</div>
    </div>
  );
}

export function Booking() {
  const { t, lang, errorText } = useI18n();
  const { user } = useSession();
  const { trip, setTrip, reload } = useTrip();
  const { draft, update } = useDraft();
  const nav = useNavigate();
  const toast = useToast();
  const idem = useIdempotent();

  const [traffic, setTraffic] = useState(true);
  const [trafficState, setTrafficState] = useState<TrafficState>('live');
  const [picking, setPicking] = useState<number | null>(null);
  const [locating, setLocating] = useState(false);
  const [quote, setQuote] = useState<QuoteResponse | null>(null);
  const [quoteError, setQuoteError] = useState<ApiError | null>(null);
  const [quoting, setQuoting] = useState(false);
  const [forcedExpired, setForcedExpired] = useState(false);
  const [refresh, setRefresh] = useState(0);
  const [ordering, setOrdering] = useState(false);
  const [orderError, setOrderError] = useState<ApiError | null>(null);

  const b2b = draft.orderType === 'B2B_BATCH';
  const org = user?.organization ?? null;
  const stops = b2b ? draft.b2b : draft.single;
  const women = draft.womenOnly && !!user?.womenOptionEligible;
  const hasActive = !!trip && !isTerminal(trip.status);

  const setStops = (next: DraftStop[]) => update(b2b ? { b2b: next } : { single: next });
  const setPlace = (i: number, place: Place | null) => {
    // Через функцию: пока адрес точки грузился, остальные остановки могли измениться.
    const list = b2b ? 'b2b' : 'single';
    update((d) => ({ [list]: d[list].map((s, k) => (k === i ? { ...s, place } : s)) }));
  };

  // ---------------------------------------------------------------- цена
  const body = useMemo<QuoteRequest | null>(() => {
    if (!stops.every((s) => s.place) || (b2b && !org)) return null;
    return {
      orderType: draft.orderType, organizationId: b2b ? org!.id : null, womenOnly: women, carClass: null,
      stops: stops.map((s, i): QuoteStop => ({ sequence: i, type: s.type, lat: s.place!.lat, lng: s.place!.lng, address: s.place!.address.slice(0, LIMITS.address), entryPointId: s.place!.entryPointId })),
    };
  }, [stops, b2b, org, draft.orderType, women]);
  const bodyKey = body ? JSON.stringify(body) : '';

  useEffect(() => {
    setQuote(null); setQuoteError(null); setForcedExpired(false); setOrderError(null);
    if (!bodyKey) { setQuoting(false); return; }
    const ctl = new AbortController();
    setQuoting(true);
    const timer = setTimeout(() => {
      api.quote(JSON.parse(bodyKey) as QuoteRequest, ctl.signal).then(setQuote)
        .catch((e) => { if (!ctl.signal.aborted) setQuoteError(toApiError(e)); })
        .finally(() => { if (!ctl.signal.aborted) setQuoting(false); });
    }, 250);
    return () => { clearTimeout(timer); ctl.abort(); };
  }, [bodyKey, refresh]);

  const left = useCountdown(quote?.expiresAt);
  const expired = forcedExpired || left === 0;
  const selected = quote?.quotes.find((q) => q.carClass === draft.carClass) ?? null;
  const route = useMemo(() => decodePolyline(quote?.routePolyline), [quote]);

  // Сервер ищет водителя только выбранного класса и без машин рядом сразу отвечает NO_DRIVER_FOUND.
  // Поэтому, пока пассажир не выбрал класс сам, предлагаем первый, где машины есть.
  useEffect(() => {
    if (!quote || draft.classPicked || selected?.availableDriversNearby) return;
    const better = CAR_CLASSES.find((c) => quote.quotes.some((q) => q.carClass === c && q.availableDriversNearby));
    if (better) update({ carClass: better });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [quote]);

  // ---------------------------------------------------------------- точка с карты и геолокация
  async function placeFromPoint(i: number, p: { lat: number; lng: number }) {
    if (!inServiceArea(p)) { toast(errorText('OUTSIDE_SERVICE_AREA'), 'danger'); return; }
    try {
      const r = await api.geoReverse(p);
      // Когда адрес не найден, сервер присылает координаты. Водителю понятнее ближайший въезд, если он рядом.
      const near = r.nearestEntryPoint;
      const address = near && /^Bishkek \([\d.]+, [\d.]+\)$/.test(r.formattedAddress) ? `${near.name} (~${near.distanceMeters} m)` : r.formattedAddress;
      setPlace(i, { ...p, address, entryPointId: null, barrierCode: null });
      setPicking(null);
    } catch (e) { toast(errorText(toApiError(e).code), 'danger'); }
  }
  function locate() {
    if (!navigator.geolocation) { toast(t.booking.geoDenied, 'danger'); return; }
    setLocating(true);
    navigator.geolocation.getCurrentPosition(
      (pos) => void placeFromPoint(0, { lat: +pos.coords.latitude.toFixed(6), lng: +pos.coords.longitude.toFixed(6) }).finally(() => setLocating(false)),
      () => { setLocating(false); toast(t.booking.geoDenied, 'danger'); },
      { enableHighAccuracy: true, timeout: 10_000 },
    );
  }

  // ---------------------------------------------------------------- заказ
  const payment: PaymentMethod = b2b ? 'ORGANIZATION_INVOICE' : draft.payment;
  async function confirm() {
    if (!selected || expired) return;
    const comment = draft.comment.trim();
    const payload = { quoteId: selected.quoteId, paymentMethod: payment, ...(comment ? { comment } : {}) };
    setOrdering(true); setOrderError(null);
    try {
      setTrip(await idem(payload, (key) => api.createTrip(payload, key)));
      update({ comment: '' });
      nav('/active');
    } catch (e) {
      const err = toApiError(e);
      if (err.code === 'QUOTE_EXPIRED') setForcedExpired(true);
      if (err.code === 'ACTIVE_TRIP_ALREADY_EXISTS') void reload();
      setOrderError(err); setOrdering(false);
    }
  }

  const pins = stops.flatMap((s, i) => (s.place ? [{ lat: s.place.lat, lng: s.place.lng, label: s.place.address, code: s.place.barrierCode, end: i === stops.length - 1 }] : []));
  const stopLabel = (i: number) => (i === 0 ? t.booking.pickup : i === stops.length - 1 ? t.booking.dropoff : `${t.booking.stop} ${i}`);
  const num = (n: number) => <span className="w-4 h-4 rounded-full bg-brand/20 text-brand font-bold text-[10px] flex items-center justify-center shrink-0">{n}</span>;

  return (
    <div className="relative flex-1 sm:min-h-[calc(100vh-3.5rem)] sm:overflow-hidden">
      <div className="absolute inset-x-0 top-0 h-[46vh] sm:h-full z-0">
        <MapView pins={pins} route={route} traffic={traffic} onTraffic={setTrafficState} panel onPick={picking === null ? null : (p) => void placeFromPoint(picking, p)} />
      </div>
      <div className="absolute top-4 right-4 z-20 flex flex-col items-end gap-2">
        <button type="button" aria-pressed={traffic} onClick={() => setTraffic(!traffic)}
          className={cx('inline-flex items-center gap-2 px-3.5 py-2 rounded-full bg-surface/95 backdrop-blur border shadow-lg text-xs font-semibold transition-colors', traffic ? 'text-brand border-brand/40' : 'text-muted border-bordercol')}>
          <span className={cx('w-2 h-2 rounded-full', !traffic ? 'bg-muted' : { live: 'bg-success', none: 'bg-warning', failed: 'bg-danger' }[trafficState])} />
          {!traffic || trafficState === 'live' ? t.booking.trafficOverlay : trafficState === 'none' ? t.booking.trafficNone : t.booking.trafficFailed}
        </button>
        {picking !== null && <button type="button" onClick={() => setPicking(null)} className="px-3.5 py-2 rounded-full bg-brand text-white shadow-lg text-xs font-semibold">{t.booking.pickHint} · {t.booking.stopPicking}</button>}
      </div>

      <section className="panel" aria-label={t.nav.booking}>
        <div className="grid grid-cols-2 p-1 bg-elevated border border-bordercol rounded-btn">
          {(['SINGLE', 'B2B_BATCH'] as OrderType[]).map((o) => (
            <button key={o} type="button" aria-pressed={draft.orderType === o} onClick={() => { update({ orderType: o }); setPicking(null); }}
              className={cx('py-2 rounded-[8px] text-xs font-bold tracking-wide transition-all', draft.orderType === o ? 'bg-surface text-txt shadow-sm' : 'text-muted hover:text-txt')}>{o === 'SINGLE' ? t.booking.tabSingle : t.booking.tabB2b}</button>
          ))}
        </div>

        {hasActive && (
          <div className="flex items-center justify-between gap-2 p-3 rounded-btn bg-brand/10 border border-brand/30 text-xs font-semibold">
            <span>{t.booking.activeExists}</span><button type="button" onClick={() => nav('/active')} className="text-brand underline shrink-0">{t.common.openTrip}</button>
          </div>
        )}

        {b2b && !org ? (
          <div className="p-4 rounded-btn bg-elevated border border-bordercol text-center space-y-2">
            <Building2 className="w-6 h-6 mx-auto text-muted" /><p className="text-sm font-bold">{t.booking.noOrgTitle}</p><p className="text-xs text-muted">{t.booking.noOrgDesc}</p>
          </div>
        ) : <>
          {b2b && (
            <div className="flex items-center justify-between px-3 py-2 rounded-btn bg-accent/10 border border-accent/30 text-accent text-xs font-semibold">
              <span className="flex items-center gap-1.5"><Building2 className="w-3.5 h-3.5" />{org!.name}</span><span className="text-[11px]">{stops.length} {t.booking.stops}</span>
            </div>
          )}

          <div className="space-y-3">
            {stops.map((s, i) => {
              const middle = i > 0 && i < stops.length - 1;
              return (
                <AddressField key={s.key} label={stopLabel(i)} value={s.place} near={stops[0]!.place} badge={b2b ? num(i + 1) : undefined} showGates
                  onChange={(p) => setPlace(i, p)} picking={picking === i} onTogglePick={() => setPicking(picking === i ? null : i)}
                  onLocate={i === 0 ? locate : undefined} locating={locating}
                  extra={middle && (
                    <span className="flex items-center gap-1">
                      {(['WAYPOINT_PICKUP', 'WAYPOINT_DROPOFF'] as StopType[]).map((k) => (
                        <button key={k} type="button" aria-pressed={s.type === k} onClick={() => setStops(stops.map((x, n) => (n === i ? { ...x, type: k } : x)))}
                          className={cx('px-2 py-0.5 rounded-full text-[11px] font-semibold border', s.type === k ? 'bg-brand/10 border-brand text-brand' : 'border-bordercol text-muted')}>{k === 'WAYPOINT_PICKUP' ? t.booking.waypointPickup : t.booking.waypointDropoff}</button>
                      ))}
                      {stops.length === 4 && <button type="button" aria-label={`${t.booking.removeStop} ${i}`} onClick={() => { setPicking(null); setStops(stops.filter((_, n) => n !== i)); }} className="w-6 h-6 flex items-center justify-center text-muted hover:text-danger"><Trash2 className="w-3.5 h-3.5" /></button>}
                    </span>
                  )} />
              );
            })}
            {b2b && stops.length === 3 && (
              <button type="button" onClick={() => { setPicking(null); setStops([...stops.slice(0, -1), { key: `w${Date.now()}`, type: 'WAYPOINT_DROPOFF', place: null }, stops[stops.length - 1]!]); }} className="btn-ghost w-full h-9 text-brand"><Plus className="w-3.5 h-3.5" />{t.booking.addStop}</button>
            )}
          </div>

          {!body && <p className="p-3 rounded-btn bg-elevated border border-bordercol text-xs text-muted">{b2b ? t.booking.chooseStops : t.booking.chooseRoute}</p>}
          {quoteError && <ErrorBox error={quoteError} onRetry={() => setRefresh((n) => n + 1)} />}

          {(quoting || quote) && (
            <div>
              <div className="label !mb-2">{t.booking.carClass}</div>
              <div className="grid grid-cols-2 gap-2">
                {CAR_CLASSES.map((c) => {
                  const q = quote?.quotes.find((x) => x.carClass === c);
                  if (!quote) return <Skeleton key={c} className="h-[84px]" />;
                  if (!q) return null;
                  const on = draft.carClass === c, Icon = ICONS[c];
                  return (
                    <button key={c} type="button" aria-pressed={on} onClick={() => update({ carClass: c, classPicked: true })} className={cx('p-2.5 rounded-btn border text-left transition-all', on ? 'bg-brand/10 border-brand' : 'bg-elevated border-bordercol text-muted hover:text-txt')}>
                      <div className="flex items-center justify-between mb-1"><Icon className={cx('w-4 h-4', on ? 'text-brand' : 'text-muted')} /><span className="text-[11px] font-medium">{Math.max(1, Math.round(q.estimatedPickupSeconds / 60))} {t.common.min}</span></div>
                      <div className="text-xs font-bold tracking-wide text-txt">{c}</div>
                      <div className="tabular-mono text-xs font-semibold text-brand mt-0.5">{formatMoney(q.totalAmountMinorUnits, q.currency)}</div>
                      <div className={cx('text-[10px] mt-0.5', q.availableDriversNearby ? 'text-muted' : 'text-warning')}>{q.availableDriversNearby ? `${q.availableDriversNearby} ${t.booking.carsNearby}` : t.booking.noCars}</div>
                    </button>
                  );
                })}
              </div>
            </div>
          )}

          <div className={cx('flex items-center justify-between p-3 rounded-btn border transition-colors', women ? 'bg-women/10 border-women/40' : 'bg-elevated border-bordercol')}>
            <div className="flex items-start gap-2.5 pr-2">
              <div className={cx('w-7 h-7 rounded-full flex items-center justify-center shrink-0', women ? 'bg-women text-white' : 'bg-women/15 text-women')}><Shield className="w-3.5 h-3.5" /></div>
              <div><div className="text-xs font-bold">{t.booking.womenTitle}</div><div className="text-[11px] text-muted leading-tight">{user?.womenOptionEligible ? t.booking.womenDesc : t.booking.womenNotEligible}</div></div>
            </div>
            <Switch checked={women} disabled={!user?.womenOptionEligible} onChange={(v) => update({ womenOnly: v })} label={t.booking.womenTitle} tone="women" />
          </div>

          <div>
            <div className="label">{t.booking.payment}</div>
            {b2b ? (
              <div className="min-h-10 py-1.5 px-3 rounded-btn bg-elevated border border-bordercol flex flex-wrap items-center justify-between gap-x-2 text-xs font-semibold text-muted">
                <span className="flex items-center gap-2"><Lock className="w-3.5 h-3.5 text-accent" />ORGANIZATION_INVOICE</span><span className="text-[10px] text-accent">{t.booking.orgLocked}</span>
              </div>
            ) : (
              <div className="grid grid-cols-2 gap-2">
                {(['CASH', 'MOCK_QR'] as const).map((m) => (
                  <button key={m} type="button" aria-pressed={payment === m} onClick={() => update({ payment: m })} className={cx('h-9 rounded-btn border text-xs font-semibold flex items-center justify-center gap-1.5 transition-colors', payment === m ? 'bg-accent/10 border-accent text-accent' : 'bg-elevated border-bordercol text-muted hover:text-txt')}>
                    {m === 'CASH' ? <Banknote className="w-3.5 h-3.5" /> : <QrCode className="w-3.5 h-3.5" />}{m}
                  </button>
                ))}
              </div>
            )}
          </div>

          <div>
            <label className="label" htmlFor="comment">{t.booking.comment}</label>
            <input id="comment" maxLength={LIMITS.comment} value={draft.comment} onChange={(e) => update({ comment: e.target.value })} placeholder={t.booking.commentPlaceholder} className="field h-10 px-3" />
          </div>

          {quote && selected && (
            <div className={cx('p-3 rounded-[12px] bg-elevated border space-y-2', expired ? 'border-danger/50' : 'border-bordercol')}>
              <div className="flex items-center justify-between gap-2">
                <span className={cx('inline-flex items-center gap-1.5 text-[11px] font-semibold px-2 py-0.5 rounded-full', quote.trafficSource === 'TOMTOM_LIVE' ? 'bg-success/10 text-success' : 'bg-warning/10 text-warning')}><Activity className="w-3 h-3" />{t.booking.traffic[quote.trafficSource]}</span>
                <span className={cx('tabular-mono text-xs font-bold', expired ? 'text-danger' : 'text-warning')} role="timer" aria-label={t.booking.quote}>{expired ? t.booking.expired : formatMMSS(left ?? 0)}</span>
              </div>
              <div className="text-[11px] text-muted">{(quote.distanceMeters / 1000).toLocaleString(lang === 'ky' ? 'ru' : 'en', { maximumFractionDigits: 1 })} {t.common.km} · {Math.round(quote.trafficAdjustedDurationSeconds / 60)} {t.common.min} · {t.booking.congestion[quote.congestionLevel]}</div>
              {isStraightLine(route, stops.length) && <div className="text-[11px] text-muted">{t.booking.straightLine}</div>}
              <div className="pt-1 border-t border-bordercol/70"><Fare b={selected.breakdown} total={selected.totalAmountMinorUnits} currency={selected.currency} /></div>
              {expired && <button type="button" onClick={() => setRefresh((n) => n + 1)} className="btn-ghost w-full h-9 !bg-surface text-brand"><RotateCw className="w-3.5 h-3.5" />{t.booking.refreshQuote}</button>}
            </div>
          )}

          {selected && !selected.availableDriversNearby && !expired && <p className="text-[11px] text-warning">{t.booking.noCarsHint}</p>}
          {orderError && orderError.code !== 'QUOTE_EXPIRED' && <ErrorBox error={orderError} />}
          <button type="button" onClick={() => void confirm()} disabled={!selected || expired || ordering || hasActive} className="btn-primary w-full h-11 !font-bold text-sm shadow-lg shadow-brand/20">
            {ordering ? <Spinner /> : <><span>{t.booking.confirmRide}</span>{selected && <span className="tabular-mono">· {formatMoney(selected.totalAmountMinorUnits, selected.currency)}</span>}</>}
          </button>
        </>}
      </section>
    </div>
  );
}
