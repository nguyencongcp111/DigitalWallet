import { Link } from 'react-router-dom';
import { BalanceCard, SpentCard } from '../components/BalanceCard';
import { FirstSteps } from '../components/FirstSteps';
import { Icon, type IconName } from '../components/Icon';
import { resumeState } from '../components/TxAuthFlow';
import { TxRow } from '../components/TxRow';
import { LoadError, PageHead, Spinner } from '../components/ui';
import { useAsync } from '../hooks/useAsync';
import { useAuth } from '../hooks/useAuth';
import { useHidden } from '../hooks/useHidden';
import { api } from '../services/api';
import { money } from '../utils/format';
import { counterparty, personName, waitsForYou } from '../utils/tx';

const QUICK: { to: string; icon: IconName; text: string }[] = [
  { to: '/transfer', icon: 'send', text: 'Chuyển' },
  { to: '/deposit', icon: 'deposit', text: 'Nạp' },
  { to: '/history', icon: 'history', text: 'Lịch sử' },
  { to: '/bank-accounts', icon: 'bank', text: 'Ngân hàng' },
];

export function DashboardPage() {
  const { account } = useAuth();
  const wallet = useAsync(() => api.wallet());
  const totals = useAsync(() => api.summary(6));
  const recent = useAsync(() => api.transactions(0, 5));
  const [hidden, toggle] = useHidden();

  const items = recent.data?.items ?? [];
  const pending = items.find(waitsForYou);
  const isNew = !!recent.data && recent.data.totalItems <= items.length && !items.some((t) => t.status === 'COMPLETED');

  return (
    <>
      <PageHead title={`Chào ${personName(account?.fullName).split(' ').pop()}`} />
      {pending && (
        <div className="alert alert-wait remind">
          <Icon name="clock" />
          <div><strong>Đang chờ bạn xác nhận</strong>
            <small>{money(pending.amount)} · {pending.type === 'TRANSFER' ? `tới ${counterparty(pending)}` : counterparty(pending)}</small></div>
          <Link className="btn btn-primary btn-small" to={`/history/${pending.transactionId}`} state={resumeState(pending)}>Tiếp tục</Link>
        </div>
      )}
      {account && !account.emailVerified && !isNew && !recent.loading && (
        <div className="alert alert-wait remind">
          <Icon name="mail" />
          <div><strong>Email chưa được xác thực</strong><small>Cần xác thực để chuyển và nạp tiền.</small></div>
          <Link className="btn btn-primary btn-small" to="/verify-email">Xác thực</Link>
        </div>
      )}
      <div className="home">
        <div className="home-main">
          <div className="home-cards">
            <BalanceCard wallet={wallet.data} error={wallet.error} onRetry={wallet.reload} totals={totals.data} hidden={hidden} onToggle={toggle} />
            <SpentCard totals={totals.data} error={totals.error} onRetry={totals.reload} hidden={hidden} />
          </div>
          <nav className="panel quick" aria-label="Việc thường làm">
            {QUICK.map((q) => <Link key={q.to} to={q.to}><span className="disc"><Icon name={q.icon} /></span>{q.text}</Link>)}
          </nav>
        </div>
        {isNew ? <FirstSteps /> : (
          <section className="panel recent">
            <header className="panel-head"><h2>Gần đây</h2><Link className="link" to="/history">Xem tất cả</Link></header>
            {recent.data ? <ul>{items.map((t) => <li key={t.transactionId}><TxRow tx={t} /></li>)}</ul>
              : recent.error ? <LoadError onRetry={recent.reload}>Không tải được giao dịch gần đây. {recent.error}.</LoadError> : <Spinner />}
          </section>
        )}
      </div>
    </>
  );
}
