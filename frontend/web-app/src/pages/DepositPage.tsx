import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { RequireVerifiedEmail } from '../components/RequireVerifiedEmail';
import { TxAuthFlow } from '../components/TxAuthFlow';
import { Alert, Field, Row, Spinner, Steps } from '../components/ui';
import { useAsync } from '../hooks/useAsync';
import { api } from '../services/api';
import type { Transaction } from '../types';
import { formatAmountInput, money, newIdempotencyKey, parseAmount } from '../utils/format';

/** UC07 — deposit from a linked (simulated) bank account through BPS. */
export function DepositPage() {
  const wallet = useAsync(() => api.wallet());
  const accounts = useAsync(() => api.bankAccounts());
  const [step, setStep] = useState<'form' | 'confirm' | 'auth'>('form');
  const [bankId, setBankId] = useState('');
  const [amountText, setAmountText] = useState('');
  const [key, setKey] = useState(newIdempotencyKey());
  const [tx, setTx] = useState<Transaction | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const amount = parseAmount(amountText);

  useEffect(() => {
    if (!bankId && accounts.data?.length) {
      setBankId((accounts.data.find((a) => a.isDefault) ?? accounts.data[0]).linkedBankAccountId);
    }
  }, [accounts.data, bankId]);

  const bank = accounts.data?.find((a) => a.linkedBankAccountId === bankId);

  const restart = () => { setStep('form'); setAmountText(''); setTx(null); setError(null); setKey(newIdempotencyKey()); void wallet.reload(); };

  const confirm = async () => {
    setBusy(true); setError(null);
    try {
      setTx(await api.createDeposit(key, { linkedBankAccountId: bankId, amount }));
      setStep('auth');
    } catch (err) { setError((err as Error).message); } finally { setBusy(false); }
  };

  return (
    <div className="stack narrow">
      <RequireVerifiedEmail>
      <h1>Nạp tiền</h1>
      <Steps steps={['Thông tin', 'Xác nhận', 'Xác thực']} current={{ form: 0, confirm: 1, auth: 2 }[step]} />

      {step === 'form' && (
        accounts.loading ? <Spinner /> : accounts.data && accounts.data.length === 0 ? (
          <div className="card">
            <p>Bạn chưa liên kết tài khoản ngân hàng nào.</p>
            <Link className="btn btn-primary" to="/bank-accounts">Liên kết tài khoản ngân hàng</Link>
          </div>
        ) : (
          <form className="card" onSubmit={(e) => { e.preventDefault(); setKey(newIdempotencyKey()); setStep('confirm'); }}>
            <Row label="Ví nhận">{wallet.data ? `${wallet.data.walletNumber} · số dư ${money(wallet.data.balance)}` : '…'}</Row>
            <Field label="Nguồn tiền (tài khoản liên kết)">
              <select value={bankId} onChange={(e) => setBankId(e.target.value)} required>
                {accounts.data?.map((a) => (
                  <option key={a.linkedBankAccountId} value={a.linkedBankAccountId}>
                    {a.bankName} · {a.maskedAccountNumber}{a.isDefault ? ' (mặc định)' : ''}
                  </option>
                ))}
              </select>
            </Field>
            <Field label="Số tiền nạp (VND)" hint="Tối thiểu 10.000 ₫, tối đa 100.000.000 ₫">
              <input value={amountText} onChange={(e) => setAmountText(formatAmountInput(e.target.value))} inputMode="numeric" required autoFocus />
            </Field>
            <div className="chips">
              {[100000, 500000, 1000000, 5000000].map((v) => (
                <button type="button" key={v} className="chip" onClick={() => setAmountText(formatAmountInput(String(v)))}>{money(v)}</button>
              ))}
            </div>
            <Alert>{accounts.error}</Alert>
            <div className="actions"><button className="btn btn-primary" disabled={amount <= 0 || !bankId}>Tiếp tục</button></div>
          </form>
        )
      )}

      {step === 'confirm' && bank && (
        <div className="card">
          <h2>Xác nhận nạp tiền</h2>
          <div className="rows">
            <Row label="Từ tài khoản">{bank.bankName} · {bank.maskedAccountNumber}</Row>
            <Row label="Chủ tài khoản">{bank.accountHolderName}</Row>
            <Row label="Vào ví">{wallet.data?.walletNumber}</Row>
            <Row label="Số tiền"><strong>{money(amount)}</strong></Row>
          </div>
          <Alert>{error}</Alert>
          <div className="actions">
            <button className="btn btn-primary" onClick={confirm} disabled={busy}>{busy ? 'Đang gửi OTP…' : 'Xác nhận'}</button>
            <button className="btn btn-ghost" onClick={() => setStep('form')} disabled={busy}>Sửa thông tin</button>
          </div>
        </div>
      )}

      {step === 'auth' && tx && <TxAuthFlow initial={tx} onRestart={restart} />}
      </RequireVerifiedEmail>
    </div>
  );
}
