import { createContext, useContext, useMemo, useState, type ReactNode } from 'react';
import type { CarClass, OrderType, StopType } from '../api/types';
import type { Place } from '../screens/AddressField';

export interface DraftStop { key: string; type: StopType; place: Place | null }
export interface Draft { orderType: OrderType; single: DraftStop[]; b2b: DraftStop[]; carClass: CarClass; /** Пассажир сам выбрал класс: больше не меняем за него. */ classPicked: boolean; womenOnly: boolean; payment: 'CASH' | 'MOCK_QR'; comment: string }
const initial: Draft = {
  orderType: 'SINGLE', carClass: 'ECONOMY', classPicked: false, womenOnly: false, payment: 'CASH', comment: '',
  single: [{ key: 'a', type: 'PICKUP', place: null }, { key: 'b', type: 'DROPOFF', place: null }],
  b2b: [{ key: 'a', type: 'PICKUP', place: null }, { key: 'w', type: 'WAYPOINT_DROPOFF', place: null }, { key: 'b', type: 'DROPOFF', place: null }],
};
const Ctx = createContext<{ draft: Draft; update(p: Partial<Draft> | ((d: Draft) => Partial<Draft>)): void }>(null!);
export const useDraft = () => useContext(Ctx);
/** Черновик заказа живёт над экранами: уход в историю и обратно ничего не стирает. */
export function DraftProvider({ children }: { children: ReactNode }) {
  const [draft, setDraft] = useState(initial);
  const value = useMemo(() => ({ draft, update: (p: Partial<Draft> | ((d: Draft) => Partial<Draft>)) => setDraft((d) => ({ ...d, ...(typeof p === 'function' ? p(d) : p) })) }), [draft]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}
