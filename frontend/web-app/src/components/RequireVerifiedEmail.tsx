import type { ReactNode } from 'react';
import { useAuth } from '../hooks/useAuth';
import { NeedFirst } from './NeedFirst';

/** Audit BH-19: transfers and deposits need a verified email (transaction OTPs go to that address). */
export function RequireVerifiedEmail({ children }: { children: ReactNode }) {
  const { account } = useAuth();
  if (account && !account.emailVerified) {
    return (
      <NeedFirst icon="mail" title="Xác thực email trước khi chuyển hoặc nạp tiền" to="/verify-email" action="Xác thực email">
        {`Mã OTP của mỗi giao dịch được gửi tới ${account.email}.`}
      </NeedFirst>
    );
  }
  return <>{children}</>;
}
