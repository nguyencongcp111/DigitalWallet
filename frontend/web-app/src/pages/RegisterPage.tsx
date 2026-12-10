import { useState } from 'react';
import { Link, Navigate, useNavigate } from 'react-router-dom';
import { Alert, Field } from '../components/ui';
import { useAuth } from '../hooks/useAuth';
import { api } from '../services/api';
import { DOB_MIN, dobError, dobMax } from '../utils/format';

export function RegisterPage() {
  const { account, signIn } = useAuth();
  const navigate = useNavigate();
  const [f, setF] = useState({ fullName: '', dob: '', email: '', phoneNumber: '', password: '', confirm: '' });
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  if (account) return <Navigate to="/" replace />;

  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value });

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (f.password !== f.confirm) return setError('Mật khẩu nhập lại không khớp');
    const dobMsg = dobError(f.dob);
    if (dobMsg) return setError(dobMsg);
    setBusy(true);
    setError(null);
    try {
      signIn(await api.register({
        fullName: f.fullName, dob: f.dob || undefined, email: f.email,
        phoneNumber: f.phoneNumber || undefined, password: f.password,
      }));
      navigate('/', { replace: true });
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Đăng ký thất bại');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="auth-page">
      <form className="card auth-card" onSubmit={submit}>
        <div className="brand brand-lg"><img src="/favicon.svg" alt="" width={36} height={36} /> Ví điện tử</div>
        <h1>Đăng ký</h1>
        <Field label="Họ và tên"><input value={f.fullName} onChange={set('fullName')} required maxLength={150} /></Field>
        <div className="grid-2">
          <Field label="Ngày sinh"><input type="date" value={f.dob} onChange={set('dob')} min={DOB_MIN} max={dobMax()} /></Field>
          <Field label="Số điện thoại"><input value={f.phoneNumber} onChange={set('phoneNumber')} inputMode="tel" pattern="[0-9+]{9,15}" /></Field>
        </div>
        <Field label="Email" hint="Dùng để đăng nhập và nhận OTP"><input type="email" value={f.email} onChange={set('email')} required /></Field>
        <div className="grid-2">
          <Field label="Mật khẩu" hint="Tối thiểu 8 ký tự"><input type="password" value={f.password} onChange={set('password')} required minLength={8} autoComplete="new-password" /></Field>
          <Field label="Nhập lại mật khẩu"><input type="password" value={f.confirm} onChange={set('confirm')} required autoComplete="new-password" /></Field>
        </div>
        <Alert>{error}</Alert>
        <button className="btn btn-primary btn-block" disabled={busy}>{busy ? 'Đang tạo tài khoản…' : 'Tạo tài khoản và ví'}</button>
        <p className="muted center">Đã có tài khoản? <Link to="/login">Đăng nhập</Link></p>
      </form>
    </div>
  );
}
