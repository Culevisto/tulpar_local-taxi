import { Client, ReconnectionTimeMode, type StompHeaders } from '@stomp/stompjs';
import { getAccessToken, refreshAccessToken } from '../api/http';
import { config } from '../config';
import type { ChannelHandlers, Realtime } from './realtime';

/** Раздел 10: raw WebSocket + STOMP, пульс 10000/10000, повторы с растущей паузой. */
function open<E>(destination: string, connectHeaders: () => Promise<StompHeaders>, onRejected: () => Promise<unknown>, h: ChannelHandlers<E>) {
  let rejected = false;
  let stopped = false;
  const client = new Client({
    brokerURL: config.wsUrl,
    heartbeatIncoming: 10_000,
    heartbeatOutgoing: 10_000,
    connectionTimeout: 15_000,
    reconnectDelay: 1_000,
    maxReconnectDelay: 30_000,
    reconnectTimeMode: ReconnectionTimeMode.EXPONENTIAL,
    async beforeConnect(c) {
      try {
        if (rejected) { rejected = false; await onRejected(); }
        c.connectHeaders = await connectHeaders();
      } catch {
        // Сети нет или вход закончился: CONNECT не пройдёт, и библиотека повторит попытку позже.
      }
    },
    onConnect() {
      client.subscribe(destination, (msg) => {
        try { h.onEvent(JSON.parse(msg.body) as E); } catch (e) { console.warn('Bad STOMP message', e); }
      });
      h.onOnline();
    },
    onStompError() { rejected = true; },
    onWebSocketClose() { if (!stopped) h.onOffline(); },
  });
  client.activate();
  return () => { stopped = true; void client.deactivate(); };
}

export const stompRealtime: Realtime = {
  trip: (tripId, h) =>
    open(`/user/queue/trips/${tripId}`, async () => ({ Authorization: `Bearer ${await getAccessToken()}` }), refreshAccessToken, h),
  track: (token, h) =>
    open(`/topic/track/${token}`, async () => ({ 'X-Share-Token': token }), async () => undefined, h),
};
