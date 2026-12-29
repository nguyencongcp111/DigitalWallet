import { createContext, useContext } from 'react';
import { NavLink, Outlet } from 'react-router-dom';
import { useAuth } from '../hooks/useAuth';
import { usePolling } from '../hooks/usePolling';
import { api } from '../services/api';
import type { Summary } from '../types';
import { count } from '../utils/format';
import { Icon, type IconName } from './ui';

const SummaryContext = createContext<{ summary: Summary | null; reloadSummary: () => void }>({ summary: null, reloadSummary: () => {} });
export const useSummary = () => useContext(SummaryContext);

function Item({ to, icon, text, waiting }: { to: string; icon: IconName; text: string; waiting?: number }) {
  return (
    <NavLink to={to} end title={text}>
      <Icon name={icon} />
      <span className="rail-text">{text}</span>
      {waiting !== undefined && waiting > 0 && <span className="rail-count" aria-label={`${count(waiting)} việc đang chờ`}>{count(waiting)}</span>}
    </NavLink>
  );
}

export function Brand() {
  return (
    <div className="brand">
      <Icon name="wallet" size={22} />
      <div><strong>DigitalWallet</strong><span>Quản trị · Mô phỏng</span></div>
    </div>
  );
}

export function Shell() {
  const { account, signOut } = useAuth();
  const { data: summary, reload } = usePolling(api.summary, 5000);
  return (
    <SummaryContext.Provider value={{ summary, reloadSummary: reload }}>
      <div className="shell">
        <header className="rail">
          <Brand />
          <nav aria-label="Các mục quản trị">
            <Item to="/" icon="queue" text="Gán nhãn" waiting={summary?.openCases} />
            <Item to="/stuck" icon="clock" text="Chờ kiểm tra" waiting={summary?.stuck} />
            <Item to="/comparison" icon="scale" text="Bộ luật và mô hình" />
            <Item to="/ledger" icon="ledger" text="Sổ cái" />
          </nav>
          <div className="rail-foot">
            <span className="rail-text">{account?.fullName}</span>
            <button type="button" onClick={signOut} aria-label="Đăng xuất" title="Đăng xuất"><Icon name="logout" /></button>
          </div>
        </header>
        <Outlet />
      </div>
    </SummaryContext.Provider>
  );
}
