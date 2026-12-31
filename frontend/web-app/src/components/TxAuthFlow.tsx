import { useEffect, useRef, useState, type FormEvent } from 'react';
import { ApiError, api } from '../services/api';
import type { Transaction } from '../types';
import { money, newIdempotencyKey } from '../utils/format';
import { counterparty } from '../utils/tx';
import { Alert, Field } from './ui';

/** Known only right after creation: `null` when no mail could be sent, `undefined` when the person came back later. */
export type OtpMeta = { sentTo: string; until: number } | null | undefined;

const otpMeta = (otp: Transaction['otp']): OtpMeta => (otp ? { sentTo: otp.sentTo, until: Date.now() + otp.resendAfterSeconds * 1000 } : null);

/** Navigation state of a transaction the person is going through right now. */
export type Running = { flow: true; at: string; otp?: OtpMeta };
export const resumeState = (t: Transaction): Running => ({ flow: true, at: t.type === 'DEPOSIT' ? '/deposit' : '/transfer' });
export const runningState = (t: Transaction): Running => ({ ...resumeState(t), otp: otpMeta(t.otp) });

function useSecondsUntil(until: number) {
  const [now, setNow] = useState(Date.now);
  const left = Math.max(0, Math.ceil((until - now) / 1000));
  useEffect(() => {
    setNow(Date.now());
    if (until <= Date.now()) return;
    const t = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(t);
  }, [until]);
  return left;
}

/** OTP (UC02), then the password when the system asks for more. The page owns the transaction and keeps it fresh. */
export function TxAuthFlow({ tx, otp, onChange, onStale }: {
  tx: Transaction; otp: OtpMeta; onChange: (t: Transaction) => void; onStale: () => void;
}) {
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [info, setInfo] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [meta, setMeta] = useState(otp);
  const wait = useSecondsUntil(meta?.until ?? 0);
  // A retried click after a network error / 5xx reuses the same key, so no second email is sent.
  const resendKey = useRef<string | null>(null);
  const field = useRef<HTMLInputElement>(null);
  // The button was disabled while waiting, which drops the focus; after a refusal the next thing to do is type again.
  useEffect(() => { if (error) { field.current?.focus(); field.current?.select(); } }, [error]);

  const run = async (fn: () => Promise<Transaction>) => {
    setBusy(true); setError(null); setInfo(null);
    try {
      onChange(await fn());
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Đã có lỗi xảy ra');
      if (e instanceof ApiError && ['OTP_ATTEMPTS_EXCEEDED', 'TRANSACTION_EXPIRED', 'INVALID_STATE'].includes(e.code)) onStale();
    } finally {
      setBusy(false);
    }
  };

  const resend = async () => {
    setBusy(true); setError(null); setInfo(null);
    resendKey.current ??= newIdempotencyKey();
    try {
      const r = await api.resendOtp(tx.transactionId, resendKey.current);
      resendKey.current = null;
      setMeta(otpMeta(r.otp));
      setCode('');
      setInfo(`Đã gửi mã mới tới ${r.otp?.sentTo ?? 'email của bạn'}. Mã cũ không còn hiệu lực.`);
    } catch (e) {
      if (!(e instanceof ApiError) || (e.status !== 0 && e.status < 500)) resendKey.current = null;
      setError(e instanceof Error ? e.message : 'Không gửi lại được mã OTP');
    } finally {
      setBusy(false);
    }
  };

  const cancel = <button type="button" className="link link-bad" disabled={busy} onClick={() => void run(() => api.cancel(tx.transactionId))}>Huỷ giao dịch</button>;
  const what = <header><p>{tx.type === 'TRANSFER' ? `Chuyển tới ${tx.receiver?.name ?? ''}` : counterparty(tx)}</p><strong className="sheet-amount">{money(tx.amount)}</strong></header>;

  if (tx.status === 'PENDING_STEP_UP') {
    return (
      <form className="panel sheet auth-form" onSubmit={(e: FormEvent) => { e.preventDefault(); void run(() => api.stepUp(tx.transactionId, password)); setPassword(''); }}>
        {what}
        <h2>Xác thực thêm</h2>
        <p>Giao dịch này cần xác thực thêm. Vui lòng nhập mật khẩu đăng nhập.</p>
        <Field label="Mật khẩu">
          <input key="password" ref={field} type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" autoFocus required maxLength={72} />
        </Field>
        <Alert>{error}</Alert>
        <button className="btn btn-primary" disabled={!password || busy}>{busy ? 'Đang xác thực…' : 'Xác nhận'}</button>
        <div className="auth-links">{cancel}</div>
      </form>
    );
  }

  return (
    <form className="panel sheet auth-form" onSubmit={(e) => { e.preventDefault(); void run(() => api.verifyOtp(tx.transactionId, code)); }}>
      {what}
      <h2>Nhập mã OTP</h2>
      {meta === null ? <Alert tone="wait">Giao dịch đã được tạo nhưng chưa gửi được mã. Bấm “Gửi lại mã”.</Alert>
        : <p>{meta ? <>Mã gồm 6 số đã được gửi tới <strong>{meta.sentTo}</strong>.</> : 'Nhập mã đã gửi tới email của bạn.'}</p>}
      <input key="otp" ref={field} className="otp" inputMode="numeric" autoComplete="one-time-code" maxLength={6} value={code} autoFocus aria-label="Mã OTP"
        aria-invalid={!!error} onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))} />
      <Alert>{error}</Alert>
      <Alert tone="info">{info}</Alert>
      <button className="btn btn-primary" disabled={code.length !== 6 || busy}>{busy ? 'Đang xác thực…' : 'Xác nhận'}</button>
      <div className="auth-links">
        <button type="button" className="link" disabled={wait > 0 || busy} onClick={() => void resend()}>{wait > 0 ? `Gửi lại mã sau ${wait} giây` : 'Gửi lại mã'}</button>
        {cancel}
      </div>
      <p className="field-hint">Môi trường phát triển: mở <a href="http://localhost:8025" target="_blank" rel="noreferrer">Mailpit</a> để xem email.</p>
    </form>
  );
}
