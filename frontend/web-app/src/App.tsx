import { Navigate, Route, Routes, useLocation } from 'react-router-dom';
import type { ComponentType, ReactNode } from 'react';
import { Shell } from './components/Shell';
import { Spinner } from './components/ui';
import { useAuth } from './hooks/useAuth';
import { BankAccountsPage } from './pages/BankAccountsPage';
import { DashboardPage } from './pages/DashboardPage';
import { DepositPage } from './pages/DepositPage';
import { HistoryPage } from './pages/HistoryPage';
import { LoginPage } from './pages/LoginPage';
import { ProfilePage } from './pages/ProfilePage';
import { RegisterPage } from './pages/RegisterPage';
import { TransferPage } from './pages/TransferPage';
import { VerifyEmailPage } from './pages/VerifyEmailPage';

function RequireAuth({ children }: { children: ReactNode }) {
  const { account, loading } = useAuth();
  const location = useLocation();
  if (loading) return <Spinner />;
  if (!account) return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  return <>{children}</>;
}

/** Choosing "Chuyển tiền" again, or "Chuyển lại", starts the form over. */
function Fresh({ page: Page }: { page: ComponentType }) {
  return <Page key={useLocation().key} />;
}

export function App() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route path="/register" element={<RegisterPage />} />
      <Route element={<RequireAuth><Shell /></RequireAuth>}>
        <Route index element={<DashboardPage />} />
        <Route path="transfer" element={<Fresh page={TransferPage} />} />
        <Route path="deposit" element={<Fresh page={DepositPage} />} />
        <Route path="history/:id?" element={<HistoryPage />} />
        <Route path="bank-accounts" element={<BankAccountsPage />} />
        <Route path="profile" element={<ProfilePage />} />
        <Route path="verify-email" element={<VerifyEmailPage />} />
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}
