import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { Alert } from '../components/ui';
import { useAuth } from '../hooks/useAuth';
import { ApiError, api } from '../services/api';
import { notifyNotificationsChanged } from '../utils/events';
import { newIdempotencyKey } from '../utils/format';

/** UC11 — verify email: request an OTP (UC12) and enter it (UC13). */
export function VerifyEmailPage() {
  const { account, setAccount } = useAuth();
  const [code, setCode] = useState('');
  const [cooldown, setCooldown] = useState(0);
  const [msg, setMsg] = useState<{ tone: 'error' | 'info' | 'success'; text: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const sendKey = useRef<string | null>(null);

  // Start from the server's cooldown: an OTP may have just been sent by registration / an email change.
  useEffect(() => {
    if (!account || account.emailVerified) return;
    api.emailOtpStatus().then((s) => {
      setCooldown(s.resendAfterSeconds);
      if (s.lockedUntil) setMsg({ tone: 'error', text: 'Bạn đã nhập sai quá số lần, vui lòng thử lại sau ít phút.' });
      else if (s.exists && s.sentTo) setMsg({ tone: 'info', text: `Mã OTP đã được gửi tới ${s.sentTo}.` });
    }).catch(() => { /* the form still works */ });
  }, [account?.email, account?.emailVerified]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (cooldown <= 0) return;
    const t = setTimeout(() => setCooldown((c) => c - 1), 1000);
    return () => clearTimeout(t);
  }, [cooldown]);

  if (!account) return null;

  if (account.emailVerified) {
    return (
      <div className="stack narrow">
        <h1>Xác thực email</h1>
        <div className="card">
          <div className="result result-ok">
            <div className="result-icon" aria-hidden>✓</div>
            <h2>Email đã được xác thực</h2>
            <p className="muted">{account.email}</p>
          </div>
          <div className="actions"><Link className="btn btn-primary" to="/">Về trang chủ</Link></div>
        </div>
      </div>
    );
  }

  const send = async () => {
    setMsg(null);
    sendKey.current ??= newIdempotencyKey();
    try {
      const r = await api.requestEmailOtp(sendKey.current);
      sendKey.current = null;
      setCooldown(r.resendAfterSeconds);
      setMsg({ tone: 'info', text: `Đã gửi mã OTP mới tới ${r.sentTo}. Mã cũ không còn hiệu lực.` });
    } catch (e) {
      // keep the key after a network error / 5xx so the retry cannot send a second email
      if (!(e instanceof ApiError) || (e.status !== 0 && e.status < 500)) sendKey.current = null;
      setMsg({ tone: 'error', text: (e as Error).message });
    }
  };

  const verify = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true); setMsg(null);
    try {
      setAccount(await api.verifyEmail(code));
      notifyNotificationsChanged();
    } catch (err) {
      setMsg({ tone: 'error', text: (err as Error).message });
    } finally { setBusy(false); }
  };

  return (
    <div className="stack narrow">
      <h1>Xác thực email</h1>
      <form className="card" onSubmit={verify}>
        <p>Nhập mã OTP gồm 6 chữ số đã được gửi tới <strong>{account.email}</strong>.</p>
        <input className="otp-input" inputMode="numeric" autoComplete="one-time-code" maxLength={6} placeholder="••••••"
          value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))} aria-label="Mã OTP" autoFocus />
        {msg && <Alert tone={msg.tone}>{msg.text}</Alert>}
        <div className="actions">
          <button className="btn btn-primary" disabled={code.length !== 6 || busy}>{busy ? 'Đang xác thực…' : 'Xác thực'}</button>
          <button type="button" className="btn btn-ghost" onClick={send} disabled={cooldown > 0}>
            {cooldown > 0 ? `Gửi OTP (${cooldown}s)` : 'Gửi OTP'}
          </button>
        </div>
        <p className="hint">Không nhận được mã? Nhấn “Gửi OTP” để nhận mã mới (mã cũ sẽ bị vô hiệu hóa). Môi trường phát triển: xem email tại <a href="http://localhost:8025" target="_blank" rel="noreferrer">Mailpit</a>.</p>
      </form>
    </div>
  );
}
