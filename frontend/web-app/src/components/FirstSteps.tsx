import { Link } from 'react-router-dom';
import { useAsync } from '../hooks/useAsync';
import { useAuth } from '../hooks/useAuth';
import { api } from '../services/api';
import { Icon } from './Icon';
import { LoadError, Spinner } from './ui';

/** What a new wallet still lacks; only the next step has a button. */
export function FirstSteps() {
  const { account } = useAuth();
  const banks = useAsync(() => api.bankAccounts());
  const verified = !!account?.emailVerified;
  const steps = [
    { text: 'Xác thực email', hint: 'Để nhận mã OTP', done: verified, to: '/verify-email', action: 'Xác thực' },
    { text: 'Liên kết ngân hàng', hint: 'Để có nguồn nạp tiền', done: !!banks.data?.length, to: '/bank-accounts', action: 'Liên kết' },
    { text: 'Nạp tiền lần đầu', hint: 'Từ 10.000 ₫', done: false, to: '/deposit', action: 'Nạp tiền' },
  ];
  const next = steps.findIndex((s) => !s.done);
  return (
    <section className="panel first">
      <h2>Bắt đầu với ví</h2>
      <p className="muted">Làm xong ba bước này là chuyển tiền được.</p>
      {banks.error ? <LoadError onRetry={banks.reload}>Không tải được ngân hàng liên kết. {banks.error}.</LoadError> : !banks.data ? <Spinner /> : (
        <ol>
          {steps.map((s, i) => (
            <li key={s.to} className={s.done ? 'done' : i === next ? 'now' : ''}>
              <i>{s.done ? <Icon name="check" size={16} /> : i + 1}</i>
              <span><strong>{s.text}</strong><small>{s.done ? 'Đã xong' : s.hint}</small></span>
              {i === next && <Link className="btn btn-primary btn-small" to={s.to} state={s.to === '/bank-accounts' ? { next: '/deposit' } : undefined}>{s.action}</Link>}
            </li>
          ))}
        </ol>
      )}
    </section>
  );
}
