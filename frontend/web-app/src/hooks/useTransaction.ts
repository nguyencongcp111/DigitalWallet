import { useCallback, useEffect, useRef, useState } from 'react';
import { api } from '../services/api';
import type { Transaction } from '../types';
import { isMoving, waitsForYou } from '../utils/tx';

/** One transaction, kept fresh until it is final: another tab or the server may move it on. */
export function useTransaction(id: string, initial?: Transaction) {
  const [tx, setTx] = useState(initial);
  const [error, setError] = useState<string | null>(null);
  const asked = useRef(0);
  const applied = useRef(0);

  const put = useCallback((t: Transaction) => { applied.current = ++asked.current; setTx(t); setError(null); }, []);
  const reload = useCallback(async () => {
    // An answer older than the one shown is dropped; one merely overtaken by the next question still counts,
    // or a network slower than the interval would never show anything new.
    const mine = ++asked.current;
    try {
      const t = await api.transaction(id);
      if (mine > applied.current) { applied.current = mine; setTx(t); setError(null); }
    } catch (e) {
      if (mine > applied.current) setError(e instanceof Error ? e.message : 'Đã có lỗi xảy ra');
    }
  }, [id]);

  useEffect(() => { void reload(); }, [reload]);

  const every = !tx ? 0 : isMoving(tx) ? 2000 : waitsForYou(tx) ? 5000 : 0;
  useEffect(() => {
    if (!every) return;
    const t = setInterval(reload, every);
    const back = () => { if (document.visibilityState === 'visible') void reload(); };
    document.addEventListener('visibilitychange', back);
    return () => { clearInterval(t); document.removeEventListener('visibilitychange', back); };
  }, [every, reload]);

  return { tx, error, put, reload };
}
