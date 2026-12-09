import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useAuth } from '../hooks/useAuth';
import { NotificationBell } from './NotificationBell';

const links = [
  { to: '/', label: 'Tổng quan', end: true },
  { to: '/transfer', label: 'Chuyển tiền' },
  { to: '/deposit', label: 'Nạp tiền' },
  { to: '/history', label: 'Lịch sử' },
  { to: '/bank-accounts', label: 'Tài khoản liên kết' },
  { to: '/profile', label: 'Tài khoản' },
];

export function Layout() {
  const { account, signOut } = useAuth();
  const navigate = useNavigate();
  return (
    <div className="shell">
      <header className="topbar">
        <div className="brand">
          <img src="/favicon.svg" alt="" width={28} height={28} />
          <span>Ví điện tử</span>
          <span className="sim-tag">Mô phỏng</span>
        </div>
        <nav className="nav">
          {links.map((l) => (
            <NavLink key={l.to} to={l.to} end={l.end} className={({ isActive }) => (isActive ? 'active' : '')}>
              {l.label}
            </NavLink>
          ))}
        </nav>
        <div className="user">
          <NotificationBell />
          <span className="user-name">{account?.fullName}</span>
          <button className="btn btn-ghost btn-sm" onClick={() => { signOut(); navigate('/login'); }}>Đăng xuất</button>
        </div>
      </header>
      <main className="content">
        <Outlet />
      </main>
      <footer className="footer">Hệ thống mô phỏng — không xử lý tiền thật. OTP được gửi tới Mailpit (http://localhost:8025).</footer>
    </div>
  );
}
