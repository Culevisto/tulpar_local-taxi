import type { TrackEvent, TripEvent } from '../api/types';

export interface ChannelHandlers<E> {
  onEvent(e: E): void;
  /** Канал подключён (в том числе повторно). По контракту после этого надо перечитать состояние через REST. */
  onOnline(): void;
  onOffline(): void;
}
export interface Realtime {
  /** Личная очередь поездки. Возвращает функцию отключения. */
  trip(tripId: string, h: ChannelHandlers<TripEvent>): () => void;
  /** Публичная страница поездки, вход по X-Share-Token. */
  track(token: string, h: ChannelHandlers<TrackEvent>): () => void;
}
