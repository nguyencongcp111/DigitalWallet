import { Link, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../hooks/useAuth';
import { Icon, type IconName } from './Icon';

type Item = { to: string; icon: IconName; text: string };
const HOME: Item = { to: '/', icon: 'home', text: 'Trang chủ' };
const HISTORY: Item = { to: '/history', icon: 'history', text: 'Lịch sử' };
const BANKS: Item = { to: '/bank-accounts', icon: 'bank', text: 'Ngân hàng' };
const ACCOUNT: Item = { to: '/profile', icon: 'user', text: 'Tài khoản' };
const RAIL: Item[] = [
  HOME, { to: '/transfer', icon: 'send', text: 'Chuyển tiền' }, { to: '/deposit', icon: 'deposit', text: 'Nạp tiền' }, HISTORY, BANKS, ACCOUNT,
];
const TABS = [HOME, HISTORY, BANKS, ACCOUNT];

/** These pages end in their own button, which takes the place of the bar on a phone. */
const OWN_FOOT = /^\/(transfer|deposit|history\/.+)$/;

export function Brand() {
  return (
    <div className="brand">
      <Icon name="wallet" size={24} />
      <div className="rail-text"><strong>DigitalWallet</strong><span>Mô phỏng</span></div>
    </div>
  );
}

export function useSignOut() {
  const { signOut } = useAuth();
  const navigate = useNavigate();
  return () => { signOut(); navigate('/login'); };
}

export function Shell() {
  const { pathname, state } = useLocation();
  // A transfer that is still running lives under /history but belongs to "Chuyển tiền".
  const at = (state as { at?: string } | null)?.at ?? pathname;
  const active = (to: string) => (to === '/' ? at === '/' : at === to || at.startsWith(`${to}/`));
  const leave = useSignOut();
  return (
    <div className="shell">
      <header className="rail">
        <Brand />
        <nav aria-label="Các mục của ví">
          {RAIL.map((x) => (
            <Link key={x.to} to={x.to} title={x.text} className="rail-item" aria-current={active(x.to) ? 'page' : undefined}>
              <Icon name={x.icon} /><span className="rail-text">{x.text}</span>
            </Link>
          ))}
        </nav>
        <button type="button" className="rail-item" title="Đăng xuất" onClick={leave}><Icon name="logout" /><span className="rail-text">Đăng xuất</span></button>
      </header>
      <main className="page"><Outlet /></main>
      {!OWN_FOOT.test(pathname) && (
        <nav className="tabs" aria-label="Các mục của ví">
          {TABS.map((x) => <Link key={x.to} to={x.to} aria-current={active(x.to) ? 'page' : undefined}><Icon name={x.icon} size={22} />{x.text}</Link>)}
        </nav>
      )}
    </div>
  );
}
