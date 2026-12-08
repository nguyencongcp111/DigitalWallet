import { useState } from 'react';
import { Link } from 'react-router-dom';
import { Alert, Spinner, StatusBadge } from '../components/ui';
import { useAsync } from '../hooks/useAsync';
import { useAuth } from '../hooks/useAuth';
import { api } from '../services/api';
import { dateTime, money } from '../utils/format';

export function DashboardPage() {
  const { account } = useAuth();
  const wallet = useAsync(() => api.wallet());
  const recent = useAsync(() => api.transactions(0, 5));
  const [hidden, setHidden] = useState(false);

  return (
    <div className="stack">
      {account && !account.emailVerified && <VerifyEmailBanner />}
      <section className="wallet-card">
        {wallet.loading ? <Spinner /> : wallet.error ? <Alert>{wallet.error}</Alert> : wallet.data && (
          <>
            <div className="wallet-top">
              <span>Số dư khả dụng</span>
              <button className="btn btn-ghost-light btn-sm" onClick={() => setHidden(!hidden)}>{hidden ? 'Hiện' : 'Ẩn'}</button>
            </div>
            <div className="wallet-balance">{hidden ? '••••••' : money(wallet.data.balance)}</div>
            <div className="wallet-meta">
              <span>Số ví <strong>{wallet.data.walletNumber}</strong></span>
              <span>{account?.fullName?.toUpperCase()}</span>
              <span className={`wallet-status ${wallet.data.status.toLowerCase()}`}>{wallet.data.status === 'ACTIVE' ? 'Đang hoạt động' : wallet.data.status}</span>
            </div>
          </>
        )}
      </section>

      <section className="quick">
        <Link to="/transfer" className="quick-item"><span className="qi">⇄</span>Chuyển tiền</Link>
        <Link to="/deposit" className="quick-item"><span className="qi">＋</span>Nạp tiền</Link>
        <Link to="/history" className="quick-item"><span className="qi">☰</span>Lịch sử</Link>
        <Link to="/bank-accounts" className="quick-item"><span className="qi">🏦</span>Liên kết ngân hàng</Link>
      </section>

      <section className="card">
        <div className="card-head"><h2>Giao dịch gần đây</h2><Link to="/history">Xem tất cả</Link></div>
        {recent.loading ? <Spinner /> : recent.error ? <Alert>{recent.error}</Alert> :
          recent.data && recent.data.items.length === 0 ? <p className="muted">Chưa có giao dịch nào.</p> :
            <ul className="tx-list">
              {recent.data?.items.map((t) => (
                <li key={t.transactionId}>
                  <Link to={`/history/${t.transactionId}`} className="tx-item">
                    <span className={`tx-icon ${t.direction === 'IN' ? 'in' : 'out'}`}>{t.direction === 'IN' ? '↓' : '↑'}</span>
                    <span className="tx-main">
                      <span className="tx-title">
                        {t.type === 'DEPOSIT' ? `Nạp tiền từ ${t.bankAccount?.bankCode ?? 'ngân hàng'}` :
                          t.direction === 'OUT' ? `Chuyển tới ${t.receiver?.name}` : `Nhận từ ${t.sender?.name}`}
                      </span>
                      <span className="tx-sub">{dateTime(t.createdAt)} · <StatusBadge status={t.status} /></span>
                    </span>
                    <span className={`tx-amount ${t.direction === 'IN' ? 'amount-in' : 'amount-out'}`}>
                      {t.direction === 'IN' ? '+' : '−'}{money(t.amount)}
                    </span>
                  </Link>
                </li>
              ))}
            </ul>}
      </section>
    </div>
  );
}

function VerifyEmailBanner() {
  const { setAccount } = useAuth();
  const [code, setCode] = useState('');
  const [msg, setMsg] = useState<{ tone: 'error' | 'info'; text: string } | null>(null);
  return (
    <div className="card banner">
      <div>
        <strong>Email chưa được xác minh.</strong>
        <span className="muted"> Nhập mã 6 số đã gửi tới email của bạn.</span>
      </div>
      <form className="inline-form" onSubmit={async (e) => {
        e.preventDefault();
        try { setAccount(await api.verifyEmail(code)); } catch (err) { setMsg({ tone: 'error', text: (err as Error).message }); }
      }}>
        <input value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))} maxLength={6} placeholder="Mã xác minh" inputMode="numeric" />
        <button className="btn btn-primary btn-sm" disabled={code.length !== 6}>Xác minh</button>
        <button type="button" className="btn btn-link btn-sm" onClick={async () => {
          try { setMsg({ tone: 'info', text: (await api.resendVerification()).message }); }
          catch (err) { setMsg({ tone: 'error', text: (err as Error).message }); }
        }}>Gửi lại mã</button>
      </form>
      {msg && <Alert tone={msg.tone}>{msg.text}</Alert>}
    </div>
  );
}
