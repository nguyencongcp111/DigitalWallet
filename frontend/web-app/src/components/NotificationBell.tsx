import { useCallback, useEffect, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { api } from '../services/api';
import type { AppNotification, NotificationList } from '../types';
import { onNotificationsChanged } from '../utils/events';
import { dateTime } from '../utils/format';

/** In-app notifications (UC10 / UC11). Clicking "xác thực email" opens the OTP form. */
export function NotificationBell() {
  const [data, setData] = useState<NotificationList | null>(null);
  const [open, setOpen] = useState(false);
  const ref = useRef<HTMLDivElement>(null);
  const navigate = useNavigate();
  const location = useLocation();

  const load = useCallback(async () => {
    try { setData(await api.notifications(20)); } catch { /* keep the previous list */ }
  }, []);

  useEffect(() => { void load(); }, [load, location.pathname]);
  useEffect(() => {
    const t = window.setInterval(load, 30000);
    const off = onNotificationsChanged(load);
    return () => { window.clearInterval(t); off(); };
  }, [load]);
  useEffect(() => {
    const close = (e: MouseEvent) => { if (ref.current && !ref.current.contains(e.target as Node)) setOpen(false); };
    document.addEventListener('mousedown', close);
    return () => document.removeEventListener('mousedown', close);
  }, []);

  const click = async (n: AppNotification) => {
    setOpen(false);
    if (!n.read) { try { await api.readNotification(n.notificationId); } catch { /* ignore */ } void load(); }
    if (n.action === 'VERIFY_EMAIL') navigate('/verify-email');
  };

  const unread = data?.unreadCount ?? 0;
  return (
    <div className="bell" ref={ref}>
      <button className="bell-btn" onClick={() => setOpen(!open)} aria-label={`Thông báo (${unread} chưa đọc)`} aria-expanded={open}>
        <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden>
          <path d="M6 8a6 6 0 1 1 12 0c0 7 3 9 3 9H3s3-2 3-9" /><path d="M10.3 21a1.94 1.94 0 0 0 3.4 0" />
        </svg>
        {unread > 0 && <span className="bell-count">{unread > 9 ? '9+' : unread}</span>}
      </button>
      {open && (
        <div className="bell-panel" role="menu">
          <div className="bell-head">
            <strong>Thông báo</strong>
            {unread > 0 && (
              <button className="btn btn-link btn-sm" onClick={async () => { await api.readAllNotifications(); void load(); }}>
                Đánh dấu đã đọc
              </button>
            )}
          </div>
          {!data || data.items.length === 0 ? <p className="muted bell-empty">Chưa có thông báo.</p> : (
            <ul className="bell-list">
              {data.items.map((n) => (
                <li key={n.notificationId}>
                  <button className={`bell-item ${n.read ? '' : 'unread'}`} onClick={() => void click(n)}>
                    <span className="bell-title">{n.title}</span>
                    <span className="bell-msg">{n.message}</span>
                    <span className="bell-time">{dateTime(n.createdAt)}{n.action === 'VERIFY_EMAIL' && !n.read ? ' · Nhấn để xác thực' : ''}</span>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </div>
  );
}
