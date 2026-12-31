import { useState } from 'react';

const KEY = 'dw.hideBalance';
const read = () => { try { return localStorage.getItem(KEY) === '1'; } catch { return false; } };

/** Whether amounts on the home page are covered; remembered on this device. */
export function useHidden(): [boolean, () => void] {
  const [hidden, setHidden] = useState(read);
  return [hidden, () => {
    setHidden(!hidden);
    try { localStorage.setItem(KEY, hidden ? '0' : '1'); } catch { /* private mode: only until the page closes */ }
  }];
}
