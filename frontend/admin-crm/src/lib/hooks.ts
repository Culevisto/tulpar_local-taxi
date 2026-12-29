import { useInfiniteQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { toApiError, type ApiError } from '../api/http';
import type { CursorPage } from '../api/types';
import { serverNow } from './util';

/** Сколько секунд осталось до момента по часам сервера. 0 — ждать не нужно. */
export function useRemaining(at: number | null | undefined): number {
  const [, tick] = useState(0);
  useEffect(() => {
    if (!at || serverNow() >= at) return;
    const i = setInterval(() => { tick((n) => n + 1); if (serverNow() >= at) clearInterval(i); }, 250);
    return () => clearInterval(i);
  }, [at]);
  return at ? Math.max(0, Math.ceil((at - serverNow()) / 1000)) : 0;
}

export function useDebounced<T>(value: T, ms = 350): T {
  const [v, set] = useState(value);
  useEffect(() => { const i = setTimeout(() => set(value), ms); return () => clearTimeout(i); }, [value, ms]);
  return v;
}

/** Список с курсором (CursorPage). Следующая страница догружается кнопкой. */
export function usePages<T>(key: unknown[], fetchPage: (cursor: string | null, signal: AbortSignal) => Promise<CursorPage<T>>, opts: { enabled?: boolean; refetchInterval?: number } = {}) {
  const q = useInfiniteQuery({
    queryKey: key,
    queryFn: ({ pageParam, signal }) => fetchPage(pageParam, signal),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => (last.pageInfo.hasNext ? last.pageInfo.nextCursor : null),
    ...opts,
  });
  const items = useMemo(() => q.data?.pages.flatMap((p) => p.items), [q.data]);
  return { ...q, items, error: q.error ? toApiError(q.error) : null };
}
export type Pages<T> = ReturnType<typeof usePages<T>>;

/** Действие на сервере: занятость, ошибка, защита от двойного нажатия, затем обновление данных на экране. */
export function useAction<A extends unknown[]>(fn: (...a: A) => Promise<unknown>, onDone?: (result: unknown) => void) {
  const qc = useQueryClient();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const lock = useRef(false), latest = useRef({ fn, onDone });
  latest.current = { fn, onDone };
  const run = useCallback(async (...a: A): Promise<boolean> => {
    if (lock.current) return false;
    lock.current = true; setBusy(true); setError(null);
    try {
      const r = await latest.current.fn(...a);
      void qc.invalidateQueries();
      latest.current.onDone?.(r);
      return true;
    } catch (e) { setError(toApiError(e)); return false; } finally { lock.current = false; setBusy(false); }
  }, [qc]);
  return { run, busy, error, clear: () => setError(null) };
}
