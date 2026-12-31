import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Icon } from '../components/Icon';
import { Alert, PageHead } from '../components/ui';
import { useAuth } from '../hooks/useAuth';
import { ApiError, api } from '../services/api';
import { notifyNotificationsChanged } from '../utils/events';
import { newIdempotencyKey } from '../utils/format';

/** UC11 — verify email: request an OTP (UC12) and enter it (UC13). */
export function VerifyEmailPage() {
  const { account, setAccount } = useAuth();
  const navigate = useNavigate();
  const [code, setCode] = useState('');
  const [cooldown, setCooldown] = useState(0);
  const [msg, setMsg] = useState<{ tone: 'bad' | 'info'; text: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [sent, setSent] = useState(true);
  const field = useRef<HTMLInputElement>(null);
  const sendKey = useRef<string | null>(null);

  // Start from the server's cooldown: an OTP may have just been sent by registration / an email change.
  useEffect(() => {
    if (!account || account.emailVerified) return;
    api.emailOtpStatus().then((s) => {
      setCooldown(s.resendAfterSeconds);
      if (s.lockedUntil) setMsg({ tone: 'bad', text: 'Bạn đã nhập sai quá số lần, vui lòng thử lại sau ít phút.' });
      setSent(s.exists);
    }).catch(() => { /* the form still works */ });
  }, [account?.email, account?.emailVerified]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (cooldown <= 0) return;
    const t = setTimeout(() => setCooldown((c) => c - 1), 1000);
    return () => clearTimeout(t);
  }, [cooldown]);

  // The button was disabled while waiting, which drops the focus.
  useEffect(() => { if (msg?.tone === 'bad') { field.current?.focus(); field.current?.select(); } }, [msg]);

  if (!account) return null;

  if (account.emailVerified) {
    return (
      <>
        <PageHead title="Xác thực email" back={() => navigate('/')} />
        <section className="panel sheet result result-ok money-single">
          <header>
            <span className="result-mark"><Icon name="check" size={26} /></span>
            <h2>Email đã được xác thực</h2>
            <p>{account.email}</p>
            <Link className="btn btn-primary" to="/">Về trang chủ</Link>
          </header>
        </section>
      </>
    );
  }

  const send = async () => {
    setMsg(null);
    sendKey.current ??= newIdempotencyKey();
    try {
      const r = await api.requestEmailOtp(sendKey.current);
      sendKey.current = null;
      setCooldown(r.resendAfterSeconds);
      setSent(true);
      setMsg({ tone: 'info', text: `Đã gửi mã OTP mới tới ${r.sentTo}. Mã cũ không còn hiệu lực.` });
    } catch (e) {
      // keep the key after a network error / 5xx so the retry cannot send a second email
      if (!(e instanceof ApiError) || (e.status !== 0 && e.status < 500)) sendKey.current = null;
      setMsg({ tone: 'bad', text: (e as Error).message });
    }
  };

  const verify = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true); setMsg(null);
    try {
      setAccount(await api.verifyEmail(code));
      notifyNotificationsChanged();
    } catch (err) {
      setMsg({ tone: 'bad', text: (err as Error).message });
    } finally { setBusy(false); }
  };

  return (
    <>
      <PageHead title="Xác thực email" back={() => navigate('/')} />
      <form className="panel sheet auth-form money-single" onSubmit={verify}>
        <h2>Nhập mã OTP</h2>
        <p>{sent ? 'Mã gồm 6 số đã được gửi tới' : 'Bấm “Gửi mã mới” để nhận mã 6 số tại'} <strong>{account.email}</strong>.</p>
        <input ref={field} className="otp" inputMode="numeric" autoComplete="one-time-code" maxLength={6} value={code}
          onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))} aria-label="Mã OTP" autoFocus />
        {msg && <Alert tone={msg.tone}>{msg.text}</Alert>}
        <button className="btn btn-primary" disabled={code.length !== 6 || busy}>{busy ? 'Đang xác thực…' : 'Xác thực'}</button>
        <div className="auth-links">
          <button type="button" className="link" onClick={send} disabled={cooldown > 0}>{cooldown > 0 ? `Gửi mã mới sau ${cooldown} giây` : 'Gửi mã mới'}</button>
        </div>
        <p className="field-hint">Mã mới làm mã cũ hết hiệu lực. Môi trường phát triển: mở <a href="http://localhost:8025" target="_blank" rel="noreferrer">Mailpit</a> để xem email.</p>
      </form>
    </>
  );
}
