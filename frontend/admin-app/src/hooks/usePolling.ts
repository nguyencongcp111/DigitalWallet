import { useCallback, useEffect, useRef, useState } from 'react';
import { messageOf } from '../services/api';

/**
 * Loads now, when `load` changes and every `ms` milliseconds (0: never again by itself). Pauses while the tab is
 * hidden and keeps the last data when a refresh fails.
 */
export function usePolling<T>(load: () => Promise<T>, ms: number) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const request = useRef(0);      // only the newest request may write
  const running = useRef(false);
  const latest = useRef(load);    // a reload kept by an older render still loads what is on screen now

  const reload = useCallback(async () => {
    const mine = ++request.current;
    running.current = true;
    setLoading(true);
    try {
      const result = await latest.current();
      if (mine !== request.current) return;
      setData(result);
      setError(null);
    } catch (e) {
      if (mine === request.current) setError(messageOf(e));
    } finally {
      if (mine === request.current) {
        running.current = false;
        setLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    latest.current = load;
    void reload();
    const refresh = () => {
      if (!document.hidden && !running.current) void reload();
    };
    const timer = ms > 0 ? window.setInterval(refresh, ms) : undefined;
    if (ms > 0) document.addEventListener('visibilitychange', refresh);
    return () => {
      request.current++;
      running.current = false;
      window.clearInterval(timer);
      document.removeEventListener('visibilitychange', refresh);
    };
  }, [load, reload, ms]);

  return { data, error, loading, reload };
}
