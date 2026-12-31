import { useState, type FormEvent } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { Choice } from '../components/BankChoice';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { Icon } from '../components/Icon';
import { Alert, Field, LoadError, PageHead, Spinner } from '../components/ui';
import { useAsync } from '../hooks/useAsync';
import { api } from '../services/api';
import type { LinkedBankAccount } from '../types';
import { date } from '../utils/format';
import { accountLabel, bankLabel } from '../utils/tx';

/** UC08 (list) + UC09 (link a bank account, confirmed by BPS). `next` is the page that sent the person here for a bank. */
export function BankAccountsPage() {
  const navigate = useNavigate();
  const next = (useLocation().state as { next?: string } | null)?.next;
  const list = useAsync(() => api.bankAccounts());
  const banks = useAsync(() => api.banks());
  const [adding, setAdding] = useState(!!next);
  const [bankCode, setBankCode] = useState('VCB');
  const [number, setNumber] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [leaving, setLeaving] = useState<LinkedBankAccount | null>(null);

  const open = (yes: boolean) => { setAdding(yes); setError(null); setSuccess(null); };

  const link = async (e: FormEvent) => {
    e.preventDefault();
    setBusy(true); setError(null); setSuccess(null);
    try {
      const r = await api.linkBankAccount(bankCode, number);
      if (next) { navigate(next, { replace: true }); return; }
      await list.reload();
      setSuccess(`Đã liên kết ${bankLabel(r.bankName)} ${accountLabel(r.maskedAccountNumber)}.`);
      setNumber(''); setAdding(false);
    } catch (err) { setError((err as Error).message); } finally { setBusy(false); }
  };

  const act = async (fn: () => Promise<unknown>, done: string) => {
    setBusy(true); setError(null); setSuccess(null);
    try { await fn(); await list.reload(); setSuccess(done); } catch (err) { setError((err as Error).message); } finally { setBusy(false); }
  };

  return (
    <>
      <PageHead title="Ngân hàng" />
      <div className="banks">
        <Alert tone="ok">{success}</Alert>
        {!adding && <Alert>{error}</Alert>}

        {adding && (
          <form className="panel stack" onSubmit={link}>
            <h2>Liên kết ngân hàng</h2>
            {banks.error ? <LoadError onRetry={banks.reload}>Không tải được danh sách ngân hàng. {banks.error}.</LoadError> : (
              <fieldset className="choices">
                <legend className="field-label">Ngân hàng</legend>
                {banks.data?.map((b) => <Choice key={b.bankCode} name="new-bank" checked={bankCode === b.bankCode} onChange={() => setBankCode(b.bankCode)} title={bankLabel(b.bankName)} />)}
              </fieldset>
            )}
            <Field label="Số tài khoản" hint="Ngân hàng xác nhận tên chủ tài khoản trùng với họ tên của bạn." error={error}>
              <input value={number} onChange={(e) => setNumber(e.target.value.replace(/\D/g, ''))} maxLength={20} inputMode="numeric" autoComplete="off" required autoFocus aria-invalid={!!error} />
            </Field>
            <details>
              <summary>Số để thử</summary>
              <p className="muted">Ngân hàng ở đây là mô phỏng. Số kết thúc bằng 404: tài khoản không tồn tại; 999: ngân hàng từ chối; 000: số dư thấp.</p>
            </details>
            <div className="actions">
              <button type="button" className="btn btn-secondary" onClick={() => open(false)}>Đóng</button>
              <button className="btn btn-primary" disabled={busy || number.length < 6}>{busy ? 'Đang chờ ngân hàng…' : 'Liên kết'}</button>
            </div>
          </form>
        )}

        {!list.data ? (list.error ? <div className="panel"><LoadError onRetry={list.reload}>Không tải được ngân hàng liên kết. {list.error}.</LoadError></div> : <Spinner />) : (
          <ul className="stack">
            {list.data.map((b) => (
              <li key={b.linkedBankAccountId} className="panel bank">
                <span className="disc disc-square"><Icon name="bank" size={22} /></span>
                <div>
                  <h2>{bankLabel(b.bankName)}{b.isDefault && <span className="badge">Mặc định</span>}</h2>
                  <p>{accountLabel(b.maskedAccountNumber)} · {b.accountHolderName}</p>
                  <small>Liên kết {date(b.linkedAt)}</small>
                </div>
                <div className="bank-actions">
                  {!b.isDefault && <button type="button" className="link" disabled={busy} onClick={() => void act(() => api.makeDefault(b.linkedBankAccountId), `${bankLabel(b.bankName)} là ngân hàng mặc định.`)}>Đặt mặc định</button>}
                  <button type="button" className="link link-bad" disabled={busy} onClick={() => setLeaving(b)}>Huỷ liên kết</button>
                </div>
              </li>
            ))}
            {!adding && (
              <li>
                {list.data.length === 0 && <p className="empty">Chưa có ngân hàng nào. Liên kết một tài khoản để nạp tiền vào ví.</p>}
                <button type="button" className="add" onClick={() => open(true)}><Icon name="plus" />Liên kết ngân hàng</button>
              </li>
            )}
          </ul>
        )}
      </div>
      {leaving && (
        <ConfirmDialog title={`Huỷ liên kết ${bankLabel(leaving.bankName)}?`} yes="Huỷ liên kết" no="Giữ lại" onClose={() => setLeaving(null)}
          onYes={() => void act(() => api.unlinkBankAccount(leaving.linkedBankAccountId), `Đã huỷ liên kết ${bankLabel(leaving.bankName)}.`)}>
          Bạn sẽ không nạp tiền được từ tài khoản {accountLabel(leaving.maskedAccountNumber)} cho tới khi liên kết lại. Số dư ví không đổi.
        </ConfirmDialog>
      )}
    </>
  );
}
