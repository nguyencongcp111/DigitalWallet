import { useEffect, useRef, useState, type ReactNode } from 'react';
import type { TxStatus } from '../types';
import { STATUS_LABEL, statusTone } from '../utils/format';
import { Icon, type IconName } from './Icon';
import { NotificationBell } from './NotificationBell';

/** Title of the page and the bell; on a phone a page with `back` shows an arrow instead of the bell. */
export function PageHead({ title, back }: { title: string; back?: () => void }) {
  return (
    <header className="page-head">
      {back && <button type="button" className="icon-btn back" aria-label="Quay lại" onClick={back}><Icon name="back" size={22} /></button>}
      <h1>{title}</h1>
      <NotificationBell />
    </header>
  );
}

type Tone = 'bad' | 'wait' | 'ok' | 'info';
const TONE_ICON: Record<Tone, IconName> = { bad: 'info', wait: 'clock', ok: 'check', info: 'info' };

export function Alert({ tone = 'bad', children }: { tone?: Tone; children: ReactNode }) {
  if (!children) return null;
  return <div className={`alert alert-${tone}`} role={tone === 'bad' ? 'alert' : 'status'}><Icon name={TONE_ICON[tone]} /><div>{children}</div></div>;
}

export function LoadError({ children, onRetry }: { children: ReactNode; onRetry: () => void }) {
  return (
    <div className="load-error" role="alert">
      <p>{children}</p>
      <button type="button" className="btn btn-secondary btn-small" onClick={onRetry}>Thử lại</button>
    </div>
  );
}

export function StatusBadge({ status }: { status: TxStatus }) {
  return <span className={`status status-${statusTone(status)}`}>{STATUS_LABEL[status]}</span>;
}

export function Field({ label, hint, error, children }: { label: string; hint?: ReactNode; error?: ReactNode; children: ReactNode }) {
  return (
    <label className="field">
      <span className="field-label">{label}</span>
      {children}
      {error ? <span className="field-error" role="alert">{error}</span> : hint && <span className="field-hint">{hint}</span>}
    </label>
  );
}

/** One line of a `<dl className="rows">`. */
export function Row({ label, children }: { label: string; children: ReactNode }) {
  return <div><dt>{label}</dt><dd>{children}</dd></div>;
}

export function Spinner({ label = 'Đang tải…' }: { label?: string }) {
  return <p className="loading" role="status">{label}</p>;
}

/** The clipboard only exists on https and localhost; elsewhere the text stands alone, uncut. */
export function Copy({ value, label, shown = value }: { value: string; label: string; shown?: string }) {
  const [copied, setCopied] = useState(false);
  useEffect(() => {
    if (!copied) return;
    const t = setTimeout(() => setCopied(false), 2000);
    return () => clearTimeout(t);
  }, [copied]);
  if (!navigator.clipboard) return <span className="copy">{shown.includes('…') ? value : shown}</span>;
  return (
    <span className="copy">
      <span title={value}>{shown}</span>
      <button type="button" className="icon-btn" aria-label={`Sao chép ${label}`}
        onClick={() => navigator.clipboard.writeText(value).then(() => setCopied(true), () => undefined)}>
        <Icon name={copied ? 'check' : 'copy'} size={18} />
      </button>
      <span className="sr-only" role="status">{copied ? 'Đã sao chép' : ''}</span>
    </span>
  );
}

export function Steps({ steps, current }: { steps: string[]; current: number }) {
  return (
    <div className="steps">
      <p aria-hidden="true">Bước {current + 1}/{steps.length} <strong>{steps[current]}</strong></p>
      <ol aria-label="Các bước">
        {steps.map((s, i) => (
          <li key={s} className={i < current ? 'done' : i === current ? 'now' : ''} aria-current={i === current ? 'step' : undefined}>
            <i>{i < current ? <Icon name="check" size={14} /> : i + 1}</i><span>{s}</span>
          </li>
        ))}
      </ol>
    </div>
  );
}

/** Head of a step that replaced the form the person was in: takes the focus that would otherwise fall back to the top of the page. */
export function StepHead({ take = true, role, children }: { take?: boolean; role?: string; children: ReactNode }) {
  const head = useRef<HTMLElement>(null);
  useEffect(() => { if (take) head.current?.focus(); }, []); // eslint-disable-line react-hooks/exhaustive-deps
  return <header ref={head} tabIndex={-1} role={role}>{children}</header>;
}
