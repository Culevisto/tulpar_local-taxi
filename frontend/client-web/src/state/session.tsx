import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { api } from '../api/endpoints';
import { session, toApiError, type ApiError } from '../api/http';
import type { ErrorCode, Locale, UserDto } from '../api/types';

type State =
  | { kind: 'loading' }
  | { kind: 'failed'; error: ApiError }
  | { kind: 'guest'; notice: ErrorCode | 'NOT_COMMUTER' | null }
  | { kind: 'user'; user: UserDto };
interface Session {
  state: State; user: UserDto | null;
  signedIn(u: UserDto): void; setUser(u: UserDto): void; logout(): Promise<void>; retry(): void; saveLocale(l: Locale): void;
}
const Ctx = createContext<Session>(null!);
export const useSession = () => useContext(Ctx);

export function SessionProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<State>({ kind: 'loading' });

  /** Сайт только для COMMUTER: под аккаунтом водителя не пускаем. */
  const accept = useCallback(async (u: UserDto) => {
    if (u.role !== 'COMMUTER') {
      await api.logout().catch(() => undefined);
      setState({ kind: 'guest', notice: 'NOT_COMMUTER' });
    } else setState({ kind: 'user', user: u });
  }, []);

  const boot = useCallback(async () => {
    if (!session.hasRefreshToken()) { setState({ kind: 'guest', notice: null }); return; }
    setState({ kind: 'loading' });
    try { await accept(await api.me()); }
    catch (e) {
      const error = toApiError(e);
      // Если сервер отозвал вход, onLost уже переключил экран. Остальное — временный сбой.
      if (session.hasRefreshToken()) setState({ kind: 'failed', error });
    }
  }, [accept]);

  useEffect(() => {
    session.onLost((reason) => setState({ kind: 'guest', notice: reason }));
    void boot();
  }, [boot]);

  const value = useMemo<Session>(() => ({
    state, user: state.kind === 'user' ? state.user : null,
    signedIn: (u) => void accept(u),
    setUser: (user) => setState((s) => (s.kind === 'user' ? { kind: 'user', user } : s)),
    async logout() {
      try { await api.logout(); } catch { /* токены на устройстве стёрты в любом случае */ }
      setState({ kind: 'guest', notice: null });
    },
    retry: () => void boot(),
    saveLocale: (l) => { if (state.kind === 'user') api.updateMe({ preferredLocale: l }).catch(() => undefined); },
  }), [state, accept, boot]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}
