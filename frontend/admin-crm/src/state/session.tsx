import { useQueryClient } from '@tanstack/react-query';
import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { login, logout, session } from '../api/http';
import type { StaffView } from '../api/types';

type Notice = Parameters<Parameters<typeof session.onLost>[0]>[0];
interface Session { me: StaffView | null; notice: Notice; signIn(email: string, password: string): Promise<void>; signOut(): Promise<void>; isAdmin: boolean }
const Ctx = createContext<Session>(null!);
export const useSession = () => useContext(Ctx);

export function SessionProvider({ children }: { children: ReactNode }) {
  const qc = useQueryClient();
  const [me, setMe] = useState<StaffView | null>(session.me);
  const [notice, setNotice] = useState<Notice>(null);
  useEffect(() => { session.onLost((r) => { qc.clear(); setNotice(r); setMe(null); }); }, [qc]);
  const value = useMemo<Session>(() => ({
    me, notice,
    isAdmin: me?.role === 'ADMIN',
    async signIn(email, password) { const m = await login(email, password); qc.clear(); setNotice(null); setMe(m); },
    async signOut() { const done = logout(); qc.clear(); setNotice(null); setMe(null); await done; },
  }), [me, notice, qc]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}
