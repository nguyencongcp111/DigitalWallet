import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../hooks/useAuth';

/** Audit BH-19: transfers and deposits need a verified email (transaction OTPs go to that address). */
export function RequireVerifiedEmail({ children }: { children: ReactNode }) {
  const { account } = useAuth();
  if (account && !account.emailVerified) {
    return (
      <div className="card">
        <p><strong>Email chưa được xác thực.</strong> Vui lòng xác thực {account.email} trước khi chuyển hoặc nạp tiền —
          mã OTP giao dịch sẽ được gửi tới email này.</p>
        <div className="actions"><Link className="btn btn-primary" to="/verify-email">Xác thực email</Link></div>
      </div>
    );
  }
  return <>{children}</>;
}
