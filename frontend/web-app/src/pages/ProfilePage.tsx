import { useState } from 'react';
import { Link } from 'react-router-dom';
import { Icon } from '../components/Icon';
import { useSignOut } from '../components/Shell';
import { Alert, Field, PageHead, Row } from '../components/ui';
import { useAuth } from '../hooks/useAuth';
import { api, tokenStore } from '../services/api';
import { notifyNotificationsChanged } from '../utils/events';
import { DOB_MIN, date, dobError, dobMax } from '../utils/format';

type Msg = { tone: 'bad' | 'ok' | 'info'; text: string; verifyLink?: boolean };

/** UC06 — account information; UC10 — edit it (including the email). */
export function ProfilePage() {
  const { account, setAccount } = useAuth();
  const [editing, setEditing] = useState(false);
  const [f, setF] = useState({ fullName: '', dob: '', phoneNumber: '', email: '' });
  const [fieldErr, setFieldErr] = useState<Partial<Record<keyof typeof f, string>>>({});
  const [pw, setPw] = useState({ current: '', next: '' });
  const [msg, setMsg] = useState<Msg | null>(null);
  const [busy, setBusy] = useState(false);
  const [changing, setChanging] = useState(false);
  const leave = useSignOut();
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
        : { tone: 'ok', text: 'Thay đổi thông tin thành công' });
    } catch (err) {
      setMsg({ tone: 'bad', text: (err as Error).message });
    } finally { setBusy(false); }
  };

  const changePw = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true); setMsg(null);
    try {
      const r = await api.changePassword(pw.current, pw.next);
      tokenStore.set(r.accessToken);   // older tokens were revoked (BH-11)
      setMsg({ tone: 'ok', text: r.message });
      setPw({ current: '', next: '' });
      setChanging(false);
    } catch (err) { setMsg({ tone: 'bad', text: (err as Error).message }); } finally { setBusy(false); }
  };

  const emailChanging = editing && f.email.trim().toLowerCase() !== account.email;

  return (
    <>
      <PageHead title="Tài khoản" />
      {msg && <Alert tone={msg.tone}>{msg.text} {msg.verifyLink && <Link to="/verify-email">Xác thực email</Link>}</Alert>}
      <div className="account">
        <section className="panel">
          {!editing ? (
            <>
              <header className="panel-head"><h2>Thông tin cá nhân</h2><button type="button" className="link" onClick={startEdit}>Chỉnh sửa</button></header>
              <dl className="rows">
                <Row label="Họ và tên">{account.fullName}</Row>
                <Row label="Ngày sinh">{date(account.dob)}</Row>
                <Row label="Số điện thoại">{account.phoneNumber ?? '—'}</Row>
                <Row label="Email">{account.email}</Row>
                <Row label="Tên đăng nhập">{account.username}</Row>
                <Row label="Trạng thái">{account.accountStatus === 'ACTIVE' ? 'Đang hoạt động' : 'Đang bị khoá'}</Row>
                <Row label="Ngày tạo">{date(account.createdAt)}</Row>
              </dl>
            </>
          ) : (
            <form className="stack" onSubmit={save} noValidate>
              <h2>Chỉnh sửa thông tin</h2>
              <Field label="Họ và tên" error={fieldErr.fullName}>
                <input value={f.fullName} onChange={(e) => setF({ ...f, fullName: e.target.value })} autoComplete="name" aria-invalid={!!fieldErr.fullName} autoFocus />
              </Field>
              <Field label="Email" error={fieldErr.email} hint={emailChanging ? 'Email mới cần được xác thực bằng mã OTP trước khi giao dịch.' : undefined}>
                <input type="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} autoComplete="email" aria-invalid={!!fieldErr.email} />
              </Field>
              <div className="pair">
                <Field label="Ngày sinh" error={fieldErr.dob}>
                  <input type="date" value={f.dob} min={DOB_MIN} max={dobMax()} onChange={(e) => setF({ ...f, dob: e.target.value })} aria-invalid={!!fieldErr.dob} />
                </Field>
                <Field label="Số điện thoại" error={fieldErr.phoneNumber}>
                  <input value={f.phoneNumber} onChange={(e) => setF({ ...f, phoneNumber: e.target.value })} inputMode="tel" autoComplete="tel" aria-invalid={!!fieldErr.phoneNumber} />
                </Field>
              </div>
              <div className="actions">
                <button type="button" className="btn btn-secondary" onClick={() => setEditing(false)} disabled={busy}>Bỏ thay đổi</button>
                <button className="btn btn-primary" disabled={busy}>{busy ? 'Đang lưu…' : 'Lưu'}</button>
              </div>
            </form>
          )}
        </section>
        <div className="stack">
          <section className="panel stack">
            <h2>Bảo mật</h2>
            <div className="line">
              <span><strong>Xác thực email</strong><small>{account.emailVerified ? 'Đã xác thực' : 'Cần xác thực để chuyển và nạp tiền'}</small></span>
              {account.emailVerified ? <span className="status status-ok"><Icon name="check" /></span> : <Link className="btn btn-primary btn-small" to="/verify-email">Xác thực</Link>}
            </div>
            {!changing ? (
              <div className="line">
                <span><strong>Mật khẩu</strong><small>Đổi mật khẩu sẽ đăng xuất các thiết bị khác</small></span>
                <button type="button" className="link" onClick={() => { setChanging(true); setMsg(null); }}>Đổi mật khẩu</button>
              </div>
            ) : (
              <form className="stack" onSubmit={changePw}>
                <Field label="Mật khẩu hiện tại"><input type="password" value={pw.current} onChange={(e) => setPw({ ...pw, current: e.target.value })} required autoComplete="current-password" autoFocus /></Field>
                <Field label="Mật khẩu mới" hint="Tối thiểu 8 ký tự"><input type="password" value={pw.next} onChange={(e) => setPw({ ...pw, next: e.target.value })} required minLength={8} autoComplete="new-password" /></Field>
                <div className="actions">
                  <button type="button" className="btn btn-secondary" onClick={() => { setChanging(false); setPw({ current: '', next: '' }); }}>Đóng</button>
                  <button className="btn btn-primary" disabled={busy}>{busy ? 'Đang lưu…' : 'Đổi mật khẩu'}</button>
                </div>
              </form>
            )}
          </section>
          <section className="panel line">
            <span><strong>Ngân hàng liên kết</strong><small>Thêm, đổi mặc định hoặc huỷ liên kết</small></span>
            <Link className="link" to="/bank-accounts">Mở</Link>
          </section>
          <section className="panel line phone-only">
            <span><strong>DigitalWallet</strong><small>Mô phỏng, không dùng tiền thật</small></span>
            <button type="button" className="link link-bad" onClick={leave}>Đăng xuất</button>
          </section>
        </div>
      </div>
    </>
  );
}
