import { useState, type FormEvent } from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { Brand } from '../components/Shell';
import { Notice } from '../components/ui';
import { useAuth } from '../hooks/useAuth';
import { messageOf } from '../services/api';

export function LoginPage() {
  const { account, loading, notice, signIn } = useAuth();
  const from = (useLocation().state as { from?: string } | null)?.from ?? '/';
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  if (loading) return null;
  if (account) return <Navigate to={from} replace />;

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setError(null);
    try {
      await signIn(email, password);
    } catch (err) {
      setError(messageOf(err));
      setBusy(false);
    }
  };

  const problem = error ?? notice;
  return (
    <main className="login">
      <Brand />
      <form className="panel" onSubmit={submit}>
        <h1>Đăng nhập quản trị</h1>
        {problem && !busy && <Notice key={problem} tone="bad">{problem}</Notice>}
        <label>Email<input type="email" value={email} onChange={(e) => setEmail(e.target.value)} required autoFocus autoComplete="username" /></label>
        <label>Mật khẩu<input type="password" value={password} onChange={(e) => setPassword(e.target.value)} required autoComplete="current-password" /></label>
        <button className="btn btn-primary" aria-disabled={busy}>{busy ? 'Đang đăng nhập…' : 'Đăng nhập'}</button>
      </form>
    </main>
  );
}
