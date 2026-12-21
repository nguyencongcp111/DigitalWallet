import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { ApiError, api } from '../services/api';
import type { Transaction } from '../types';
import { money, newIdempotencyKey } from '../utils/format';
import { TxSummary } from './TxSummary';
import { Alert } from './ui';

/**
 * Drives a created transaction through OTP (UC02) -> optional step-up (simulated face check)
 * -> result. Polls while the transaction is PROCESSING.
 */
export function TxAuthFlow({ initial, onRestart }: { initial: Transaction; onRestart: () => void }) {
  const [tx, setTx] = useState(initial);
  const [otp, setOtp] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [info, setInfo] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  // No OTP yet (Auth was unreachable): resend is available at once.
  const [cooldown, setCooldown] = useState(initial.otp ? initial.otp.resendAfterSeconds : 0);
  const [otpMeta, setOtpMeta] = useState(initial.otp);
  // A retried click after a network error / 5xx reuses the same key, so no second email is sent.
  const resendKey = useRef<string | null>(null);

  useEffect(() => {
    if (cooldown <= 0) return;
    const t = setTimeout(() => setCooldown((c) => c - 1), 1000);
    return () => clearTimeout(t);
  }, [cooldown]);

  // Poll while the outcome is not final yet.
  useEffect(() => {
    if (tx.status !== 'PROCESSING' && tx.status !== 'OTP_VERIFIED') return;
    const t = setTimeout(async () => {
      try { setTx(await api.transaction(tx.transactionId)); } catch { /* keep polling */ }
    }, 2000);
    return () => clearTimeout(t);
  }, [tx]);

  const run = async (fn: () => Promise<Transaction>) => {
    setBusy(true);
    setError(null);
    setInfo(null);
    try {
      setTx(await fn());
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Đã có lỗi xảy ra');
      if (e instanceof ApiError && ['OTP_ATTEMPTS_EXCEEDED', 'TRANSACTION_EXPIRED', 'INVALID_STATE'].includes(e.code)) {
        try { setTx(await api.transaction(tx.transactionId)); } catch { /* ignore */ }
      }
    } finally {
      setBusy(false);
    }
  };

  if (tx.status === 'PENDING_OTP') {
    return (
      <div className="card">
        <h2>Xác thực OTP</h2>
        {otpMeta ? (
          <p className="muted">
            Mã OTP đã được gửi tới email <strong>{otpMeta.sentTo}</strong>. Mã chỉ dùng cho giao dịch{' '}
            {tx.type === 'TRANSFER' ? `chuyển ${money(tx.amount)} tới ${tx.receiver?.name}` : `nạp ${money(tx.amount)}`}.
          </p>
        ) : (
          <Alert tone="info">Giao dịch đã được tạo nhưng chưa gửi được mã OTP. Vui lòng bấm “Gửi lại mã”.</Alert>
        )}
        <form onSubmit={(e) => { e.preventDefault(); void run(() => api.verifyOtp(tx.transactionId, otp)); }}>
          <input
            className="otp-input"
            inputMode="numeric"
            autoComplete="one-time-code"
            maxLength={6}
            placeholder="••••••"
            value={otp}
            onChange={(e) => setOtp(e.target.value.replace(/\D/g, ''))}
            autoFocus
            aria-label="Mã OTP"
          />
          <Alert>{error}</Alert>
          <Alert tone="info">{info}</Alert>
          <div className="actions">
            <button className="btn btn-primary" disabled={otp.length !== 6 || busy}>{busy ? 'Đang xác thực…' : 'Xác nhận'}</button>
            <button
              type="button"
              className="btn btn-ghost"
              disabled={cooldown > 0 || busy}
              onClick={async () => {
                setError(null);
                resendKey.current ??= newIdempotencyKey();
                try {
                  const r = await api.resendOtp(tx.transactionId, resendKey.current);
                  resendKey.current = null;
                  setOtpMeta(r.otp);
                  setCooldown(r.otp?.resendAfterSeconds ?? 60);
                  setInfo(`Đã gửi mã OTP mới tới ${r.otp?.sentTo ?? 'email của bạn'}. Mã cũ không còn hiệu lực.`);
                } catch (e) {
                  if (!(e instanceof ApiError) || (e.status !== 0 && e.status < 500)) resendKey.current = null;
                  setError(e instanceof Error ? e.message : 'Không gửi lại được OTP');
                }
              }}
            >
              {cooldown > 0 ? `Gửi lại mã (${cooldown}s)` : 'Gửi lại mã'}
            </button>
            <button type="button" className="btn btn-link" disabled={busy}
              onClick={() => void run(() => api.cancel(tx.transactionId))}>Hủy giao dịch</button>
          </div>
        </form>
        <p className="hint">Môi trường phát triển: mở <a href="http://localhost:8025" target="_blank" rel="noreferrer">Mailpit</a> để xem email OTP.</p>
      </div>
    );
  }

  if (tx.status === 'PENDING_STEP_UP') {
    return <FaceStepUp tx={tx} busy={busy} error={error}
      onConfirm={() => run(() => api.stepUp(tx.transactionId, true))}
      onCancel={() => run(() => api.cancel(tx.transactionId))} />;
  }

  const ok = tx.status === 'COMPLETED';
  const pending = tx.status === 'PROCESSING' || tx.status === 'OTP_VERIFIED';
  const review = tx.status === 'NEEDS_REVIEW';
  return (
    <div className="card">
      <div className={`result ${ok ? 'result-ok' : pending || review ? 'result-wait' : 'result-bad'}`}>
        <div className="result-icon" aria-hidden>{ok ? '✓' : pending || review ? '…' : '!'}</div>
        <h2>{ok ? 'Giao dịch hoàn tất' : pending || review ? 'Giao dịch đang được xử lý' : 'Giao dịch không thành công'}</h2>
        {review && <p>Giao dịch đang chờ bộ phận vận hành kiểm tra. Vui lòng không tạo lại giao dịch này.</p>}
        {!ok && !pending && !review && tx.failureReason && <p>{tx.failureReason}</p>}
        {pending && <p className="muted">Hệ thống đang chờ kết quả, trang sẽ tự cập nhật.</p>}
      </div>
      <TxSummary tx={tx} />
      <div className="actions">
        <button className="btn btn-primary" onClick={onRestart}>Tạo giao dịch mới</button>
        <Link className="btn btn-ghost" to={`/history/${tx.transactionId}`}>Xem chi tiết</Link>
        <Link className="btn btn-link" to="/">Về trang chủ</Link>
      </div>
    </div>
  );
}

/** Step-up option A: simulated face verification (no real camera / biometric matching). */
function FaceStepUp({ tx, busy, error, onConfirm, onCancel }: {
  tx: Transaction; busy: boolean; error: string | null; onConfirm: () => void; onCancel: () => void;
}) {
  const [phase, setPhase] = useState<'idle' | 'scanning' | 'done'>('idle');
  const timer = useRef<number>();
  useEffect(() => () => window.clearTimeout(timer.current), []);

  const start = () => {
    setPhase('scanning');
    timer.current = window.setTimeout(() => {
      setPhase('done');
      onConfirm();
    }, 2500);
  };

  return (
    <div className="card">
      <h2>Xác thực bổ sung</h2>
      <Alert tone="warn">
        Giao dịch {money(tx.amount)} được đánh giá có rủi ro{' '}
        {tx.risk?.evaluationStatus === 'NOT_EVALUATED' ? '(theo quy tắc dự phòng)' : <strong>{tx.risk?.riskLevel}</strong>}.
        Vui lòng xác thực khuôn mặt để tiếp tục.
      </Alert>
      <div className={`face ${phase}`}>
        <div className="face-ring"><div className="face-icon" aria-hidden>☺</div><div className="scanline" /></div>
        <p className="muted">
          {phase === 'idle' && 'Đưa khuôn mặt vào khung hình (mô phỏng — không sử dụng camera).'}
          {phase === 'scanning' && 'Đang xác thực khuôn mặt…'}
          {phase === 'done' && 'Xác thực thành công, đang thực hiện giao dịch…'}
        </p>
      </div>
      <Alert>{error}</Alert>
      <div className="actions">
        <button className="btn btn-primary" onClick={start} disabled={phase !== 'idle' || busy}>Bắt đầu xác thực</button>
        <button className="btn btn-link" onClick={onCancel} disabled={phase === 'scanning' || busy}>Hủy giao dịch</button>
      </div>
    </div>
  );
}
