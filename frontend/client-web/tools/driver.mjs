/**
 * Водитель-робот для проверки сайта на НАСТОЯЩЕМ бэкенде, запущенном у вас на компьютере.
 *   npm run driver                  оба тестовых водителя ждут заказ и довозят пассажира
 *   npm run driver -- --fast        то же, но поездка быстрее
 *   npm run driver -- --decline     водители отказываются от заказов
 *   npm run driver -- --cancel      водитель берёт заказ и отменяет его
 *   npm run driver -- --hold        водитель останавливается на 30% пути (удобно проверять отмену)
 *
 * Работает как приложение водителя: вход по коду, предложения и координаты через WebSocket, статусы через REST.
 * Водители и код 123456 есть только в профиле dev, поэтому скрипт запускается только с localhost.
 */
import { randomUUID } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Client } from '@stomp/stompjs';

const API = process.env.TULPAR_API ?? 'http://localhost:8080/api/v1';
const WS = process.env.TULPAR_WS ?? 'ws://localhost:8080/ws';
if (![API, WS].every((u) => ['localhost', '127.0.0.1'].includes(new URL(u).hostname))) {
  console.error('Этот скрипт только для бэкенда на вашем компьютере (localhost).');
  process.exit(1);
}
const args = new Set(process.argv.slice(2));
const TICK = args.has('--fast') ? 300 : 1000;
const STEPS = args.has('--fast') ? 14 : 30;
const DRIVERS = [
  { name: 'Azamat', phone: '+996555987654', home: { lat: 42.8451, lng: 74.6142 } },
  { name: 'Bermet', phone: '+996555876543', home: { lat: 42.8215, lng: 74.621 } },
];
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

class Driver {
  constructor(d) { Object.assign(this, d); this.pos = d.home; this.tokenFile = join(tmpdir(), `tulpar-dev-driver-${d.name}.txt`); }
  log(...a) { console.log(`[${this.name}]`, ...a); }

  async call(method, path, body, { auth = true, key = false } = {}) {
    if (auth && Date.parse(this.expires) - Date.now() < 30_000) await this.refresh();
    const res = await fetch(API + path, {
      method,
      headers: {
        ...(body ? { 'Content-Type': 'application/json' } : {}),
        ...(auth ? { Authorization: `Bearer ${this.token}` } : {}),
        ...(key ? { 'Idempotency-Key': randomUUID() } : {}),
      },
      body: body ? JSON.stringify(body) : undefined,
    });
    if (res.status === 204) return null;
    const json = await res.json().catch(() => ({}));
    if (!res.ok) throw Object.assign(new Error(`${method} ${path}: ${res.status} ${json.errorCode ?? ''} ${json.detail ?? ''}`), { code: json.errorCode });
    return json;
  }
  keep(t) {
    this.token = t.accessToken; this.expires = t.accessTokenExpiresAt; this.refreshToken = t.refreshToken;
    writeFileSync(this.tokenFile, t.refreshToken, { mode: 0o600 });
  }
  refresh() {
    this.refreshing ??= this.call('POST', '/auth/refresh', { refreshToken: this.refreshToken }, { auth: false })
      .then((t) => this.keep(t)).finally(() => { this.refreshing = null; });
    return this.refreshing;
  }
  async login() {
    // Прошлый вход помним: сервер разрешает запросить код только раз в минуту.
    try { this.refreshToken = readFileSync(this.tokenFile, 'utf8'); await this.refresh(); return; } catch { /* входим заново */ }
    await this.call('POST', '/auth/otp/request', { phone: this.phone, intendedRole: 'DRIVER' }, { auth: false });
    this.keep(await this.call('POST', '/auth/otp/verify', { phone: this.phone, otpCode: '123456' }, { auth: false }));
  }

  async start() {
    await this.login();
    this.stomp = new Client({
      brokerURL: WS, reconnectDelay: 2000,
      beforeConnect: async (c) => { if (Date.parse(this.expires) - Date.now() < 30_000) await this.refresh(); c.connectHeaders = { Authorization: `Bearer ${this.token}` }; },
      onConnect: () => {
        this.stomp.subscribe('/user/queue/driver/offers', (m) => void this.onOffer(JSON.parse(m.body)));
        this.log('на линии, жду заказ');
      },
      onStompError: (f) => this.log('ошибка WebSocket:', f.headers.message),
    });
    const active = await this.call('GET', '/trips/active');
    if (!active) await this.call('POST', '/drivers/me/availability', { online: true, ...this.pos });
    this.stomp.activate();
    if (active) { this.log('продолжаю поездку', active.id); void this.drive(active); }
  }

  async onOffer(o) {
    if (o.eventType !== 'DISPATCH_OFFER') { this.log('предложение снято:', o.reason); return; }
    this.log(`заказ: ${o.pickup.address}, ${o.lockedFareMinorUnits / 100} ${o.currency}`);
    await sleep(TICK * 2);
    try {
      if (args.has('--decline')) { await this.call('POST', `/trips/${o.tripId}/offers/${o.offerId}/decline`, { reason: 'busy' }); this.log('отказался'); return; }
      await this.drive(await this.call('POST', `/trips/${o.tripId}/offers/${o.offerId}/accept`, undefined, { key: true }));
    } catch (e) { this.log(e.message); }
  }

  /** Едем «по кварталам»: сначала на север или юг, потом на восток или запад. */
  async go(to, onStep) {
    const from = this.pos, corner = { lat: to.lat, lng: from.lng };
    const half = STEPS / 2;
    for (let i = 1; i <= STEPS; i++) {
      const [a, b, k] = i <= half ? [from, corner, i / half] : [corner, to, (i - half) / half];
      const next = { lat: a.lat + (b.lat - a.lat) * k, lng: a.lng + (b.lng - a.lng) * k };
      const dx = (next.lng - this.pos.lng) * Math.cos((next.lat * Math.PI) / 180), dy = next.lat - this.pos.lat;
      if (dx || dy) this.heading = Math.round((Math.atan2(dx, dy) * 180) / Math.PI + 360) % 360;
      this.pos = next;
      if (this.stomp.connected) {
        this.stomp.publish({
          destination: '/app/driver/telemetry',
          body: JSON.stringify({ ...next, heading: this.heading ?? 0, speedKmh: 38, accuracyMeters: 8, recordedAt: new Date().toISOString() }),
        });
      }
      await sleep(TICK);
      if (onStep && await onStep(i / STEPS) === false) return;
    }
  }

  async drive(trip) {
    const path = `/trips/${trip.id}`;
    const status = async (targetStatus) => { trip = await this.call('POST', `${path}/status`, { targetStatus, ...this.pos }); this.log(targetStatus); await sleep(TICK * 2); };
    try {
      this.log('взял заказ', trip.id);
      await sleep(TICK * 2);
      if (args.has('--cancel')) { await this.call('POST', `${path}/cancel`, { reason: 'Car problem' }); this.log('отменил поездку'); return; }
      if (trip.status === 'DRIVER_ASSIGNED') await status('DRIVER_EN_ROUTE');
      if (trip.status === 'DRIVER_EN_ROUTE') { await this.go(trip.stops[0]); await status('DRIVER_ARRIVED'); }
      if (trip.status === 'DRIVER_ARRIVED') await status('IN_PROGRESS');
      const rest = trip.stops.slice(1).filter((s) => s.status !== 'COMPLETED');
      for (const s of rest) {
        await this.go(s, async (k) => {
          if (!args.has('--hold') || k < 0.4) return;
          this.log('стою на месте (--hold). Отмените поездку на сайте или остановите меня: Ctrl+C');
          for (;;) { await sleep(3000); if (!(await this.call('GET', '/trips/active'))) throw new Error('поездка закончилась без меня'); }
        });
        if (s.type !== 'DROPOFF') { trip = await this.call('POST', `${path}/stops/${s.id}/complete`); this.log('остановка пройдена:', s.address); }
      }
      await status('COMPLETED');
      if (trip.paymentMethod === 'CASH') { await sleep(TICK * 3); await this.call('POST', `${path}/payment/confirm-cash`, undefined, { key: true }); this.log('получил наличные'); }
    } catch (e) { this.log(e.message); }
    this.log('снова жду заказ');
  }
}

for (const d of DRIVERS) {
  await new Driver(d).start().catch((e) => {
    console.error(`[${d.name}]`, e.cause?.code === 'ECONNREFUSED' ? `Бэкенд не отвечает по адресу ${API}. Сначала запустите его.` : e.message);
    process.exitCode = 1;
  });
}
