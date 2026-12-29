import type { ReactNode } from 'react';
import type { Label, Level, Verdict } from '../types';
import { LABEL, LEVEL, VERDICT } from '../utils/format';

/** Lucide icons (ISC licence), inlined: one stroke, no icon font and no request to another host. */
const PATHS = {
  wallet: ['M19 7V4a1 1 0 0 0-1-1H5a2 2 0 0 0 0 4h15a1 1 0 0 1 1 1v4h-3a2 2 0 0 0 0 4h3a1 1 0 0 0 1-1v-2a1 1 0 0 0-1-1', 'M3 5v14a2 2 0 0 0 2 2h15a1 1 0 0 0 1-1v-4'],
  queue: ['m3 17 2 2 4-4', 'm3 7 2 2 4-4', 'M13 6h8', 'M13 12h8', 'M13 18h8'],
  clock: ['M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0Z', 'M12 6v6l4 2'],
  scale: ['m16 16 3-8 3 8c-.87.65-1.92 1-3 1s-2.13-.35-3-1Z', 'm2 16 3-8 3 8c-.87.65-1.92 1-3 1s-2.13-.35-3-1Z', 'M7 21h10', 'M12 3v18', 'M3 7h2c2 0 5-1 7-2 2 1 5 2 7 2h2'],
  ledger: ['M6 3h12a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1Z', 'M9 8h6', 'M9 12h6', 'M9 16h3'],
  logout: ['M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4', 'm16 17 5-5-5-5', 'M21 12H9'],
  check: ['M20 6 9 17l-5-5'],
  cross: ['M18 6 6 18', 'm6 6 12 12'],
  hidden: ['M10.733 5.076a10.744 10.744 0 0 1 11.205 6.575 1 1 0 0 1 0 .696 10.747 10.747 0 0 1-1.444 2.49', 'M14.084 14.158a3 3 0 0 1-4.242-4.242', 'M17.479 17.499a10.75 10.75 0 0 1-15.417-5.151 1 1 0 0 1 0-.696 10.75 10.75 0 0 1 4.446-5.143', 'm2 2 20 20'],
  down: ['m6 9 6 6 6-6'],
  next: ['M5 12h14', 'm12 5 7 7-7 7'],
  download: ['M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4', 'm7 10 5 5 5-5', 'M12 15V3'],
  refresh: ['M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8', 'M21 3v5h-5', 'M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16', 'M8 16H3v5'],
  info: ['M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0Z', 'M12 16v-4', 'M12 8h.01'],
} as const;
export type IconName = keyof typeof PATHS;

export function Icon({ name, size = 18 }: { name: IconName; size?: number }) {
  return (
    <svg className="icon" width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={2}
      strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      {PATHS[name].map((d) => <path key={d} d={d} />)}
    </svg>
  );
}

export function LabelChip({ label }: { label: Label }) {
  return <span className={`chip chip-${label.toLowerCase()}`}>{LABEL[label]}</span>;
}

export function VerdictChip({ verdict }: { verdict?: Verdict }) {
  if (!verdict) return <span className="verdict">Không chấm</span>;
  const right = verdict === 'HIT' || verdict === 'CLEAR';
  return (
    <span className={`verdict ${right ? 'verdict-ok' : 'verdict-bad'}`}>
      <Icon name={right ? 'check' : 'cross'} size={14} />{VERDICT[verdict]}
    </span>
  );
}

/** One, two or three filled steps; ink, because a level is neither right nor wrong. */
export function LevelMeter({ level }: { level: Level }) {
  const steps = { LOW: 1, MEDIUM: 2, HIGH: 3 }[level];
  return (
    <span className="level">
      <span className="meter" aria-hidden="true">{[1, 2, 3].map((n) => <i key={n} className={n <= steps ? 'on' : ''} />)}</span>
      {LEVEL[level]}
    </span>
  );
}

export function Notice({ tone, children }: { tone: 'bad' | 'wait'; children: ReactNode }) {
  return (
    <div className={`notice notice-${tone}`} role="alert">
      <Icon name={tone === 'bad' ? 'cross' : 'info'} />
      <span>{children}</span>
    </div>
  );
}

export function LoadError({ what, message, stale, onRetry }: { what: string; message: string; stale?: boolean; onRetry: () => void }) {
  return (
    <div className="load-error" role="alert">
      <strong>Không tải được {what}</strong>
      <p>{message}.{stale ? ' Dữ liệu đang hiện có thể đã cũ.' : ''}</p>
      <button type="button" className="btn btn-secondary" onClick={onRetry}>Tải lại</button>
    </div>
  );
}

export function Empty({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="empty">
      <Icon name="check" size={24} />
      <strong>{title}</strong>
      <p>{children}</p>
    </div>
  );
}

/** Shown only after 300 ms, and still: a quick answer never flashes a skeleton. */
export function Skeleton({ rows }: { rows: number }) {
  return (
    <div className="skeleton" role="status" aria-label="Đang tải">
      {Array.from({ length: rows }, (_, i) => <div key={i}><i /><i /></div>)}
    </div>
  );
}

export function Select<T extends string>({ label, value, options, onChange }: {
  label: string; value: T; options: [T, string][]; onChange: (v: T) => void;
}) {
  return (
    <span className="select">
      <select aria-label={label} value={value} onChange={(e) => onChange(e.target.value as T)}>
        {options.map(([v, text]) => <option key={v} value={v}>{text}</option>)}
      </select>
      <Icon name="down" size={16} />
    </span>
  );
}
