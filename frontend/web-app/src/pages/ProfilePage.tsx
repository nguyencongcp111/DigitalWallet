import { useState } from 'react';
import { Link } from 'react-router-dom';
import { Alert, Field, Row } from '../components/ui';
import { useAuth } from '../hooks/useAuth';
import { api, tokenStore } from '../services/api';
import { notifyNotificationsChanged } from '../utils/events';
import { DOB_MIN, date, dateTime, dobError, dobMax } from '../utils/format';

type Msg = { tone: 'error' | 'success' | 'info'; text: string; verifyLink?: boolean };

/** UC06 — account information; UC10 — edit it (including the email). */
export function ProfilePage() {
  const { account, setAccount } = useAuth();
  const [editing, setEditing] = useState(false);
  const [f, setF] = useState({ fullName: '', dob: '', phoneNumber: '', email: '' });
  const [fieldErr, setFieldErr] = useState<Partial<Record<keyof typeof f, string>>>({});
  const [pw, setPw] = useState({ current: '', next: '' });
  const [msg, setMsg] = useState<Msg | null>(null);
  const [busy, setBusy] = useState(false);
  if (!account) return null;

  const startEdit = () => {
    setF({ fullName: account.fullName, dob: account.dob ?? '', phoneNumber: account.phoneNumber ?? '', email: account.email });
    setFieldErr({}); setMsg(null); setEditing(true);
  };

  const validate = () => {
    const e: typeof fieldErr = {};
    if (!f.fullName.trim()) e.fullName = 'Họ và tên không được để trống';
    if (f.phoneNumber && !/^[0-9+]{9,15}$/.test(f.phoneNumber)) e.phoneNumber = 'Số điện thoại gồm 9–15 chữ số';
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(f.email.trim())) e.email = 'Email không hợp lệ';
    const dobMsg = dobError(f.dob);
    if (dobMsg) e.dob = dobMsg;
    setFieldErr(e);
    return Object.keys(e).length === 0;
  };

  const save = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!validate()) return;
    setBusy(true); setMsg(null);
    try {
      const r = await api.updateMe({
        fullName: f.fullName, dob: f.dob || undefined, phoneNumber: f.phoneNumber || undefined, email: f.email.trim(),
      });
      if (r.accessToken) tokenStore.set(r.accessToken);   // older tokens were revoked (BH-11)
      setAccount(r.account);
      setEditing(false);
      notifyNotificationsChanged();
      setMsg(r.emailChanged
        ? { tone: 'info', verifyLink: true, text: r.emailOtp
            ? `Đã cập nhật thông tin. Mã OTP xác thực đã được gửi tới ${r.emailOtp.sentTo}.`
            : 'Đã cập nhật thông tin. Email mới cần được xác thực.' }
        : { tone: 'success', text: 'Thay đổi thông tin thành công' });
    } catch (err) {
      setMsg({ tone: 'error', text: (err as Error).message });
    } finally { setBusy(false); }
  };

  const changePw = async (e: React.FormEvent) => {
    e.preventDefault();
    try {
      const r = await api.changePassword(pw.current, pw.next);
      tokenStore.set(r.accessToken);   // older tokens were revoked (BH-11)
      setMsg({ tone: 'success', text: r.message });
      setPw({ current: '', next: '' });
    } catch (err) { setMsg({ tone: 'error', text: (err as Error).message }); }
  };

  const emailChanging = editing && f.email.trim().toLowerCase() !== account.email;

  return (
    <div className="stack narrow">
      <h1>Thông tin tài khoản</h1>
      {msg && (
        <Alert tone={msg.tone}>
          {msg.text} {msg.verifyLink && <Link to="/verify-email">Xác thực email ngay</Link>}
        </Alert>
      )}
      <div className="card">
        {!editing ? (
          <>
            <div className="rows">
              <Row label="Tên đăng nhập">{account.username}</Row>
              <Row label="Họ và tên">{account.fullName}</Row>
              <Row label="Ngày sinh">{date(account.dob)}</Row>
              <Row label="Email">{account.email}</Row>
              <Row label="Số điện thoại">{account.phoneNumber ?? '—'}</Row>
              <Row label="Trạng thái tài khoản">
                <span className={`badge ${account.accountStatus === 'ACTIVE' ? 'badge-ok' : 'badge-bad'}`}>
                  {account.accountStatus === 'ACTIVE' ? 'Active' : 'Inactive'}</span>
              </Row>
              <Row label="Xác thực email">
                <span className={`badge ${account.emailVerified ? 'badge-ok' : 'badge-wait'}`}>
                  {account.emailVerified ? 'Đã xác thực' : 'Chưa xác thực'}</span>
                {!account.emailVerified && <Link to="/verify-email" className="reasons">Xác thực ngay</Link>}
              </Row>
              <Row label="Ngày tạo">{dateTime(account.createdAt)}</Row>
            </div>
            <div className="actions"><button className="btn btn-ghost" onClick={startEdit}>Chỉnh sửa</button></div>
          </>
        ) : (
          <form onSubmit={save} noValidate>
            <h2>Chỉnh sửa thông tin</h2>
            <Field label="Họ và tên" hint={fieldErr.fullName && <span className="field-error">{fieldErr.fullName}</span>}>
              <input value={f.fullName} onChange={(e) => setF({ ...f, fullName: e.target.value })} aria-invalid={!!fieldErr.fullName} />
            </Field>
            <Field label="Email" hint={fieldErr.email ? <span className="field-error">{fieldErr.email}</span>
              : emailChanging ? 'Đổi email: email mới sẽ ở trạng thái "Chưa xác thực" và nhận mã OTP để xác thực.' : undefined}>
              <input type="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} aria-invalid={!!fieldErr.email} />
            </Field>
            <div className="grid-2">
              <Field label="Ngày sinh" hint={fieldErr.dob && <span className="field-error">{fieldErr.dob}</span>}>
                <input type="date" value={f.dob} min={DOB_MIN} max={dobMax()} onChange={(e) => setF({ ...f, dob: e.target.value })} aria-invalid={!!fieldErr.dob} />
              </Field>
              <Field label="Số điện thoại" hint={fieldErr.phoneNumber && <span className="field-error">{fieldErr.phoneNumber}</span>}>
                <input value={f.phoneNumber} onChange={(e) => setF({ ...f, phoneNumber: e.target.value })} aria-invalid={!!fieldErr.phoneNumber} />
              </Field>
            </div>
            <div className="actions">
              <button className="btn btn-primary" disabled={busy}>{busy ? 'Đang lưu…' : 'Lưu thay đổi'}</button>
              <button type="button" className="btn btn-ghost" onClick={() => setEditing(false)} disabled={busy}>Hủy</button>
            </div>
          </form>
        )}
      </div>
      <form className="card" onSubmit={changePw}>
        <h2>Đổi mật khẩu</h2>
        <div className="grid-2">
          <Field label="Mật khẩu hiện tại"><input type="password" value={pw.current} onChange={(e) => setPw({ ...pw, current: e.target.value })} required autoComplete="current-password" /></Field>
          <Field label="Mật khẩu mới"><input type="password" value={pw.next} onChange={(e) => setPw({ ...pw, next: e.target.value })} required minLength={8} autoComplete="new-password" /></Field>
        </div>
        <div className="actions"><button className="btn btn-ghost">Đổi mật khẩu</button></div>
      </form>
    </div>
  );
}
