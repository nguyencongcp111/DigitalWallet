import { useState } from 'react';
import { RequireVerifiedEmail } from '../components/RequireVerifiedEmail';
import { TxAuthFlow } from '../components/TxAuthFlow';
import { Alert, Field, Row, Steps } from '../components/ui';
import { useAsync } from '../hooks/useAsync';
import { api } from '../services/api';
import type { Recipient, Transaction } from '../types';
import { formatAmountInput, money, newIdempotencyKey, parseAmount } from '../utils/format';

type Step = 'recipient' | 'amount' | 'confirm' | 'auth';

/** UC01 — transfer between wallets. */
export function TransferPage() {
  const wallet = useAsync(() => api.wallet());
  const [step, setStep] = useState<Step>('recipient');
  const [number, setNumber] = useState('');
  const [recipient, setRecipient] = useState<Recipient | null>(null);
  const [amountText, setAmountText] = useState('');
  const [description, setDescription] = useState('');
  const [key, setKey] = useState(newIdempotencyKey());
  const [tx, setTx] = useState<Transaction | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const amount = parseAmount(amountText);

  const restart = () => {
    setStep('recipient'); setNumber(''); setRecipient(null); setAmountText(''); setDescription('');
    setKey(newIdempotencyKey()); setTx(null); setError(null); void wallet.reload();
  };

  const lookup = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true); setError(null);
    try {
      const r = await api.lookupRecipient(number);
      if (r.self) throw new Error('Không thể chuyển tiền cho chính ví của mình');
      setRecipient(r);
      setStep('amount');
    } catch (err) {
      setError((err as Error).message);
    } finally { setBusy(false); }
  };

  const toConfirm = (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (wallet.data && amount > wallet.data.balance) return setError('Số dư không đủ để thực hiện giao dịch');
    setKey(newIdempotencyKey());
    setStep('confirm');
  };

  const confirm = async () => {
    setBusy(true); setError(null);
    try {
      setTx(await api.createTransfer(key, { receiverWalletNumber: recipient!.walletNumber, amount, description: description || undefined }));
      setStep('auth');
    } catch (err) {
      setError((err as Error).message);
    } finally { setBusy(false); }
  };

  const stepIndex = { recipient: 0, amount: 1, confirm: 2, auth: 3 }[step];

  return (
    <div className="stack narrow">
      <RequireVerifiedEmail>
      <h1>Chuyển tiền</h1>
      <Steps steps={['Người nhận', 'Số tiền', 'Xác nhận', 'Xác thực']} current={stepIndex} />

      {step === 'recipient' && (
        <form className="card" onSubmit={lookup}>
          <Field label="Số ví người nhận" hint="Số ví gồm 10 chữ số">
            <input value={number} onChange={(e) => setNumber(e.target.value.replace(/\D/g, ''))} maxLength={10} inputMode="numeric" autoFocus required />
          </Field>
          <Alert>{error}</Alert>
          <div className="actions"><button className="btn btn-primary" disabled={number.length !== 10 || busy}>{busy ? 'Đang kiểm tra…' : 'Tiếp tục'}</button></div>
        </form>
      )}

      {step === 'amount' && recipient && (
        <form className="card" onSubmit={toConfirm}>
          <div className="recipient">
            <span className="avatar">{recipient.fullName.charAt(0)}</span>
            <div><strong>{recipient.fullName}</strong><div className="muted">Ví {recipient.walletNumber}</div></div>
          </div>
          <Field label="Số tiền (VND)" hint={wallet.data ? `Số dư khả dụng: ${money(wallet.data.balance)}` : undefined}>
            <input value={amountText} onChange={(e) => setAmountText(formatAmountInput(e.target.value))} inputMode="numeric" autoFocus required />
          </Field>
          <Field label="Nội dung chuyển tiền">
            <input value={description} onChange={(e) => setDescription(e.target.value)} maxLength={140} placeholder="Ví dụ: Trả tiền ăn trưa" />
          </Field>
          <Alert>{error}</Alert>
          <div className="actions">
            <button className="btn btn-primary" disabled={amount <= 0}>Tiếp tục</button>
            <button type="button" className="btn btn-ghost" onClick={() => { setStep('recipient'); setError(null); }}>Quay lại</button>
          </div>
        </form>
      )}

      {step === 'confirm' && recipient && (
        <div className="card">
          <h2>Xác nhận giao dịch</h2>
          <div className="rows">
            <Row label="Người nhận">{recipient.fullName}</Row>
            <Row label="Số ví">{recipient.walletNumber}</Row>
            <Row label="Số tiền"><strong>{money(amount)}</strong></Row>
            <Row label="Phí">{money(0)}</Row>
            <Row label="Nội dung">{description || '—'}</Row>
          </div>
          <Alert>{error}</Alert>
          <div className="actions">
            <button className="btn btn-primary" onClick={confirm} disabled={busy}>{busy ? 'Đang gửi OTP…' : 'Xác nhận giao dịch'}</button>
            <button className="btn btn-ghost" onClick={() => { setStep('amount'); setError(null); }} disabled={busy}>Sửa thông tin</button>
          </div>
        </div>
      )}

      {step === 'auth' && tx && <TxAuthFlow initial={tx} onRestart={restart} />}
      </RequireVerifiedEmail>
    </div>
  );
}
