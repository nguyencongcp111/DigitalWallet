import { useState } from 'react';
import { Alert, Field, Spinner } from '../components/ui';
import { useAsync } from '../hooks/useAsync';
import { api } from '../services/api';
import { date } from '../utils/format';

/** UC08 (list) + UC09 (link a bank account, confirmed by BPS). */
export function BankAccountsPage() {
  const list = useAsync(() => api.bankAccounts());
  const banks = useAsync(() => api.banks());
  const [adding, setAdding] = useState(false);
  const [bankCode, setBankCode] = useState('VCB');
  const [number, setNumber] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const link = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true); setError(null); setSuccess(null);
    try {
      const r = await api.linkBankAccount(bankCode, number);
      setSuccess(`Liên kết thành công ${r.bankName} · ${r.maskedAccountNumber} (${r.accountHolderName})`);
      setNumber(''); setAdding(false); void list.reload();
    } catch (err) { setError((err as Error).message); } finally { setBusy(false); }
  };

  const act = async (fn: () => Promise<unknown>) => {
    setError(null); setSuccess(null);
    try { await fn(); void list.reload(); } catch (err) { setError((err as Error).message); }
  };

  return (
    <div className="stack narrow">
      <div className="page-head">
        <h1>Tài khoản ngân hàng liên kết</h1>
        {!adding && <button className="btn btn-primary" onClick={() => setAdding(true)}>+ Thêm tài khoản</button>}
      </div>
      <Alert tone="success">{success}</Alert>
      <Alert>{!adding ? error : null}</Alert>

      {adding && (
        <form className="card" onSubmit={link}>
          <h2>Thêm tài khoản liên kết</h2>
          <Field label="Ngân hàng">
            <select value={bankCode} onChange={(e) => setBankCode(e.target.value)}>
              {banks.data?.map((b) => <option key={b.bankCode} value={b.bankCode}>{b.bankName}</option>)}
            </select>
          </Field>
          <Field label="Số tài khoản" hint="Ngân hàng mô phỏng: số kết thúc 404 = không tồn tại, 999 = từ chối liên kết, 000 = số dư thấp">
            <input value={number} onChange={(e) => setNumber(e.target.value.replace(/\D/g, ''))} maxLength={20} inputMode="numeric" required autoFocus />
          </Field>
          <p className="muted">Ngân hàng sẽ xác nhận chủ tài khoản trùng với họ tên chủ ví.</p>
          <Alert>{error}</Alert>
          <div className="actions">
            <button className="btn btn-primary" disabled={busy || number.length < 6}>{busy ? 'Đang chờ ngân hàng xác nhận…' : 'Liên kết'}</button>
            <button type="button" className="btn btn-ghost" onClick={() => { setAdding(false); setError(null); }}>Hủy</button>
          </div>
        </form>
      )}

      <div className="card">
        {list.loading ? <Spinner /> : list.error ? <Alert>{list.error}</Alert> : list.data?.length === 0 ? (
          <p className="muted">Chưa có tài khoản ngân hàng nào được liên kết.</p>
        ) : (
          <ul className="bank-list">
            {list.data?.map((b) => (
              <li key={b.linkedBankAccountId} className="bank-item">
                <span className="bank-logo">{b.bankCode}</span>
                <span className="bank-main">
                  <strong>{b.bankName}</strong>
                  <span className="muted">{b.maskedAccountNumber} · {b.accountHolderName} · liên kết {date(b.linkedAt)}</span>
                </span>
                {b.isDefault ? <span className="badge badge-ok">Mặc định</span> : (
                  <button className="btn btn-link btn-sm" onClick={() => act(() => api.makeDefault(b.linkedBankAccountId))}>Đặt mặc định</button>
                )}
                <button className="btn btn-link btn-sm danger" onClick={() => {
                  if (confirm(`Hủy liên kết ${b.bankName} ${b.maskedAccountNumber}?`)) void act(() => api.unlinkBankAccount(b.linkedBankAccountId));
                }}>Hủy liên kết</button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  );
}
