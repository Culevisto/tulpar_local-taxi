import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { session } from '../api/http';
import type { Locale } from '../api/types';
import { storage } from '../lib/util';
import { en, type Dict } from './en';
import { ky } from './ky';

interface I18n { t: Dict; lang: Locale; setLang(l: Locale): void; errorText(code: keyof Dict['errors']): string }
const Ctx = createContext<I18n>(null!);
export const useI18n = () => useContext(Ctx);

export function I18nProvider({ children }: { children: ReactNode }) {
  const [lang, setLang] = useState<Locale>(() => {
    const l: Locale = storage.get('tulpar.lang') === 'ky' ? 'ky' : 'en';
    session.setLocale(l);
    return l;
  });
  useEffect(() => { document.documentElement.lang = lang; }, [lang]);
  const value = useMemo<I18n>(() => {
    const t = lang === 'ky' ? ky : en;
    return {
      t, lang,
      setLang(l) { session.setLocale(l); storage.set('tulpar.lang', l); setLang(l); },
      errorText: (code) => t.errors[code] ?? t.errors.UNKNOWN,
    };
  }, [lang]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}
