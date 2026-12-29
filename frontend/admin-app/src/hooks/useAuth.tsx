import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react';
import { ApiError, api, messageOf, setUnauthorizedHandler, tokenStore } from '../services/api';
import type { Account } from '../types';

export const NOT_ADMIN = 'Tài khoản này không có quyền quản trị';

interface AuthState {
  account: Account | null;
  loading: boolean;
  /** Why the person is back at the login page. */
  notice: string | null;
  /** The server did not answer whether the stored session is still good; {@link check} asks again. */
  unchecked: string | null;
  check: () => void;
  signIn: (email: string, password: string) => Promise<void>;
  signOut: () => void;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [account, setAccount] = useState<Account | null>(null);
  const [loading, setLoading] = useState(true);
  const [notice, setNotice] = useState<string | null>(null);
  const [unchecked, setUnchecked] = useState<string | null>(null);

  const end = useCallback((reason: string | null) => {
    const token = tokenStore.get();
    if (token) void api.logout(token);   // revoke this session server-side (audit BH-11)
    tokenStore.clear();
    setAccount(null);
    setNotice(reason);
  }, []);

  const check = useCallback(() => {
    setUnchecked(null);
    if (!tokenStore.get()) return setLoading(false);
    setLoading(true);
    api.me()
      .then((me) => (me.role === 'ADMIN' ? setAccount(me) : end(NOT_ADMIN)))
      .catch((e) => {
        if (!(e instanceof ApiError && e.status === 401)) setUnchecked(messageOf(e));   // keep the token: the server may be back soon
      })
      .finally(() => setLoading(false));
  }, [end]);

  useEffect(() => {
    setUnauthorizedHandler(() => {
      if (tokenStore.get()) end('Phiên đăng nhập đã kết thúc. Vui lòng đăng nhập lại.');
    });
    check();
  }, [end, check]);

  const signIn = useCallback(async (email: string, password: string) => {
    setNotice(null);
    const t = await api.login(email, password);
    if (t.account.role !== 'ADMIN') {
      void api.logout(t.accessToken);
      throw new Error(NOT_ADMIN);
    }
    tokenStore.set(t.accessToken);
    setAccount(t.account);
  }, []);

  const signOut = useCallback(() => end(null), [end]);

  return <AuthContext.Provider value={{ account, loading, notice, unchecked, check, signIn, signOut }}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider');
  return ctx;
}
