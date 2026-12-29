import { useEffect, type ReactNode } from 'react';
import { Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { Shell } from './components/Shell';
import { LoadError } from './components/ui';
import { useAuth } from './hooks/useAuth';
import { ComparisonPage } from './pages/ComparisonPage';
import { LedgerPage } from './pages/LedgerPage';
import { LoginPage } from './pages/LoginPage';
import { QueuePage } from './pages/QueuePage';
import { StuckPage } from './pages/StuckPage';

const TITLE: Record<string, string> = {
  '/': 'Gán nhãn', '/stuck': 'Chờ kiểm tra', '/comparison': 'Bộ luật và mô hình', '/ledger': 'Sổ cái', '/login': 'Đăng nhập',
};

function RequireAdmin({ children }: { children: ReactNode }) {
  const { account, loading, unchecked, check } = useAuth();
  const { pathname, search } = useLocation();
  if (loading) return null;
  if (unchecked) return <main className="page page-narrow"><LoadError what="phiên đăng nhập" message={unchecked} onRetry={check} /></main>;
  if (!account) return <Navigate to="/login" replace state={{ from: pathname + search }} />;
  return <>{children}</>;
}

export function App() {
  const { pathname } = useLocation();
  useEffect(() => { document.title = `${TITLE[pathname] ?? 'Quản trị'} · Quản trị DigitalWallet`; }, [pathname]);
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route element={<RequireAdmin><Shell /></RequireAdmin>}>
        <Route index element={<QueuePage />} />
        <Route path="stuck" element={<StuckPage />} />
        <Route path="comparison" element={<ComparisonPage />} />
        <Route path="ledger" element={<LedgerPage />} />
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}
