import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react';
import { ApiError, api, setUnauthorizedHandler, tokenStore } from '../services/api';
import type { Account, TokenResponse } from '../types';

interface AuthState {
  account: Account | null;
  loading: boolean;
  signIn: (t: TokenResponse) => void;
  signOut: () => void;
  refresh: () => Promise<void>;
  setAccount: (a: Account) => void;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [account, setAccount] = useState<Account | null>(null);
  const [loading, setLoading] = useState(true);

  const signOut = useCallback(() => {
    const token = tokenStore.get();
    if (token) void api.logout(token);   // revoke this session server-side (audit BH-11)
    tokenStore.clear();
    setAccount(null);
  }, []);

  const refresh = useCallback(async () => {
    if (!tokenStore.get()) {
      setLoading(false);
      return;
    }
    try {
      const me = await api.me();
      if (me.role === 'ADMIN') signOut();   // an administrator has no wallet
      else setAccount(me);
    } catch (e) {
      // Only an invalid/expired session logs the user out; transient errors keep the token.
      if (e instanceof ApiError && e.status === 401) signOut();
    } finally {
      setLoading(false);
    }
  }, [signOut]);

  useEffect(() => {
    setUnauthorizedHandler(signOut);
    void refresh();
  }, [refresh, signOut]);

  const signIn = (t: TokenResponse) => {
    tokenStore.set(t.accessToken);
    setAccount(t.account);
  };

  return (
    <AuthContext.Provider value={{ account, loading, signIn, signOut, refresh, setAccount }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider');
  return ctx;
}
