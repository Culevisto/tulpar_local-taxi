import { useEffect, useRef, useState } from 'react';
import { ApiError } from '../api/http';
import { serverNow, uuid } from './util';

/** Сколько секунд осталось до момента, по часам сервера. null — момента нет. */
export function useCountdown(expiresAt: string | number | null | undefined): number | null {
  const target = expiresAt == null ? null : typeof expiresAt === 'number' ? expiresAt : Date.parse(expiresAt);
  const [, tick] = useState(0);
  useEffect(() => {
    if (target === null) return;
    const i = setInterval(() => { tick((n) => n + 1); if (serverNow() >= target) clearInterval(i); }, 500);
    return () => clearInterval(i);
  }, [target]);
  return target === null ? null : Math.max(0, Math.ceil((target - serverNow()) / 1000));
}

/**
 * Idempotency-Key: повтор того же действия после обрыва связи уходит с тем же ключом, чтобы не создать
 * вторую поездку или оплату. После окончательного ответа сервера или при других данных ключ новый.
 */
export function useIdempotent() {
  const ref = useRef<{ payload: string; key: string } | null>(null);
  return async function run<T>(payload: unknown, fn: (key: string) => Promise<T>): Promise<T> {
    const p = JSON.stringify(payload);
    if (ref.current?.payload !== p) ref.current = { payload: p, key: uuid() };
    try {
      const r = await fn(ref.current.key);
      ref.current = null;
      return r;
    } catch (e) {
      const uncertain = e instanceof ApiError && (e.code === 'NETWORK' || e.status >= 500);
      if (!uncertain) ref.current = null;
      throw e;
    }
  };
}
