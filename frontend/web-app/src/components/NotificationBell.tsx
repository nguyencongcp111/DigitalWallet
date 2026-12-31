import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api } from '../services/api';
import type { AppNotification, NotificationList } from '../types';
import { onNotificationsChanged } from '../utils/events';
import { when } from '../utils/tx';
import { Icon } from './Icon';

/** In-app notifications (UC10 / UC11). A notice that asks for the e-mail opens the OTP form. */
export function NotificationBell() {
  const [data, setData] = useState<NotificationList | null>(null);
  const [open, setOpen] = useState(false);
  const ref = useRef<HTMLDivElement>(null);
  const navigate = useNavigate();

  const load = useCallback(async () => {
    try { setData(await api.notifications(20)); } catch { /* keep the previous list */ }
  }, []);

  useEffect(() => {
    void load();
    const t = window.setInterval(load, 30000);
    const off = onNotificationsChanged(load);
    return () => { window.clearInterval(t); off(); };
  }, [load]);

  useEffect(() => {
    if (!open) return;
    const outside = (e: Event) => { if (!ref.current?.contains(e.target as Node)) setOpen(false); };
    const escape = (e: KeyboardEvent) => {
      if (e.key !== 'Escape') return;
      setOpen(false);
      ref.current?.querySelector('button')?.focus();
    };
    document.addEventListener('pointerdown', outside);
    document.addEventListener('focusin', outside);
    document.addEventListener('keydown', escape);
    return () => {
      document.removeEventListener('pointerdown', outside);
      document.removeEventListener('focusin', outside);
      document.removeEventListener('keydown', escape);
    };
  }, [open]);

  const click = async (n: AppNotification) => {
    setOpen(false);
    if (!n.read) { try { await api.readNotification(n.notificationId); } catch { /* ignore */ } void load(); }
    if (n.action === 'VERIFY_EMAIL') navigate('/verify-email');
  };
  const readAll = async () => { try { await api.readAllNotifications(); } catch { /* ignore */ } void load(); };

  const unread = data?.unreadCount ?? 0;
  return (
    <div className="bell" ref={ref}>
      <button type="button" className="icon-btn" onClick={() => setOpen(!open)} aria-expanded={open}
        aria-label={unread > 0 ? `Thông báo, ${unread} chưa đọc` : 'Thông báo'}>
        <Icon name="bell" size={22} />
        {unread > 0 && <span className="bell-dot" />}
      </button>
      {open && (
        <div className="bell-panel" role="region" aria-label="Thông báo">
          <header>
            <h2>Thông báo</h2>
            {unread > 0 && <button type="button" className="link" onClick={() => void readAll()}>Đánh dấu đã đọc</button>}
          </header>
          {!data ? <p>Chưa tải được thông báo.</p> : data.items.length === 0 ? <p>Chưa có thông báo.</p> : (
            <ul>
              {data.items.map((n) => (
                <li key={n.notificationId}>
                  <button type="button" onClick={() => void click(n)}>
                    <strong>{!n.read && <i />}{n.title}{!n.read && <span className="sr-only">, chưa đọc</span>}</strong>
                    <span>{n.message}</span>
                    <small>{when(n.createdAt)}{n.action === 'VERIFY_EMAIL' && !n.read ? ' · Nhấn để xác thực' : ''}</small>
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
