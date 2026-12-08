import { useState } from 'react';
import { Alert, Field, Row } from '../components/ui';
import { useAuth } from '../hooks/useAuth';
import { api } from '../services/api';
import { date, dateTime } from '../utils/format';

/** UC06 — account information (+ profile edit, password change). */
export function ProfilePage() {
  const { account, setAccount } = useAuth();
  const [editing, setEditing] = useState(false);
  const [f, setF] = useState({ fullName: account?.fullName ?? '', dob: account?.dob ?? '', phoneNumber: account?.phoneNumber ?? '' });
  const [pw, setPw] = useState({ current: '', next: '' });
  const [msg, setMsg] = useState<{ tone: 'error' | 'success'; text: string } | null>(null);
  if (!account) return null;

  const save = async (e: React.FormEvent) => {
    e.preventDefault();
    try {
      setAccount(await api.updateMe({ fullName: f.fullName, dob: f.dob || undefined, phoneNumber: f.phoneNumber || undefined }));
      setEditing(false); setMsg({ tone: 'success', text: 'Đã cập nhật thông tin' });
    } catch (err) { setMsg({ tone: 'error', text: (err as Error).message }); }
  };

  const changePw = async (e: React.FormEvent) => {
    e.preventDefault();
    try {
      setMsg({ tone: 'success', text: (await api.changePassword(pw.current, pw.next)).message });
      setPw({ current: '', next: '' });
    } catch (err) { setMsg({ tone: 'error', text: (err as Error).message }); }
  };

  return (
    <div className="stack narrow">
      <h1>Thông tin tài khoản</h1>
      {msg && <Alert tone={msg.tone}>{msg.text}</Alert>}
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
                  {account.emailVerified ? 'Đã xác minh' : 'Chưa xác minh'}</span>
              </Row>
              <Row label="Ngày tạo">{dateTime(account.createdAt)}</Row>
            </div>
            <div className="actions"><button className="btn btn-ghost" onClick={() => setEditing(true)}>Chỉnh sửa</button></div>
          </>
        ) : (
          <form onSubmit={save}>
            <Field label="Họ và tên"><input value={f.fullName} onChange={(e) => setF({ ...f, fullName: e.target.value })} required /></Field>
            <div className="grid-2">
              <Field label="Ngày sinh"><input type="date" value={f.dob} onChange={(e) => setF({ ...f, dob: e.target.value })} /></Field>
              <Field label="Số điện thoại"><input value={f.phoneNumber} onChange={(e) => setF({ ...f, phoneNumber: e.target.value })} pattern="[0-9+]{9,15}" /></Field>
            </div>
            <div className="actions">
              <button className="btn btn-primary">Lưu</button>
              <button type="button" className="btn btn-ghost" onClick={() => setEditing(false)}>Hủy</button>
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
