import { useEffect, useState, type FormEvent } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { AmountInput } from '../components/AmountInput';
import { NeedFirst } from '../components/NeedFirst';
import { RequireVerifiedEmail } from '../components/RequireVerifiedEmail';
import { runningState } from '../components/TxAuthFlow';
import { Alert, Field, PageHead, Row, Spinner, StepHead, Steps } from '../components/ui';
import { useAsync } from '../hooks/useAsync';
import { api } from '../services/api';
import type { Recipient } from '../types';
import { formatAmountInput, money, newIdempotencyKey, parseAmount } from '../utils/format';
import { TRANSFER_STEPS, amountError, initial, needFirst, recentRecipients, walletLabel, type Repeat } from '../utils/tx';

/** UC01 — transfer between wallets. Once created, the transaction goes on at its own address. */
export function TransferPage() {
  const navigate = useNavigate();
  const repeat = (useLocation().state as { repeat?: Repeat } | null)?.repeat;
  const wallet = useAsync(() => api.wallet());
  const banks = useAsync(() => api.bankAccounts());
  const past = useAsync(() => api.transactions(0, 100, 'TRANSFER'));
  const [step, setStep] = useState<'recipient' | 'amount' | 'confirm'>('recipient');
  const [number, setNumber] = useState(repeat?.walletNumber ?? '');
  const [recipient, setRecipient] = useState<Recipient | null>(null);
  const [amountText, setAmountText] = useState(repeat ? formatAmountInput(String(repeat.amount)) : '');
  const [description, setDescription] = useState(repeat?.description ?? '');
  const [key, setKey] = useState(newIdempotencyKey);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const amount = parseAmount(amountText);
  const balance = wallet.data?.balance;
  const wrong = amountError('TRANSFER', amount, balance);

  const lookup = async (walletNumber: string) => {
    setBusy(true); setError(null); setNumber(walletNumber);
    try {
      const r = await api.lookupRecipient(walletNumber);
      if (r.self) throw new Error('Không thể chuyển tiền cho chính ví của mình');
      setRecipient(r);
      setStep('amount');
    } catch (err) {
      setError((err as Error).message);
    } finally { setBusy(false); }
  };
  useEffect(() => { if (repeat?.walletNumber) void lookup(repeat.walletNumber); }, []); // eslint-disable-line react-hooks/exhaustive-deps

  const toConfirm = (e: FormEvent) => {
    e.preventDefault();
    if (!amount || wrong) return;
    setError(null);
    setKey(newIdempotencyKey());
    setStep('confirm');
  };

  const confirm = async () => {
    setBusy(true); setError(null);
    try {
      const tx = await api.createTransfer(key, { receiverWalletNumber: recipient!.walletNumber, amount, description: description.trim() || undefined });
      navigate(`/history/${tx.transactionId}`, { replace: true, state: runningState(tx) });
    } catch (err) {
      setError((err as Error).message);
      setBusy(false);
    }
  };

  const back = () => {
    setError(null);
    if (step === 'recipient') navigate('/');
    else setStep(step === 'confirm' ? 'amount' : 'recipient');
  };

  const missing = needFirst('TRANSFER', banks.data?.length, balance);
  const people = recentRecipients(past.data?.items ?? []);

  return (
    <>
      <PageHead title="Chuyển tiền" back={back} />
      <RequireVerifiedEmail>
        {(wallet.loading && !wallet.data) || past.loading || (balance === 0 && banks.loading) ? <Spinner /> : missing ? (
          <NeedFirst icon={missing === 'BANK' ? 'bank' : 'wallet'} title="Ví chưa có tiền để chuyển"
            {...(missing === 'BANK' ? { to: '/bank-accounts', action: 'Liên kết ngân hàng', next: '/deposit' } : { to: '/deposit', action: 'Nạp tiền' })}>
            {missing === 'BANK' ? 'Liên kết ngân hàng rồi nạp tiền vào ví, sau đó bạn chuyển được ngay.' : 'Nạp tiền vào ví, sau đó bạn chuyển được ngay.'}
          </NeedFirst>
        ) : (
          <div className="money">
            <Steps steps={TRANSFER_STEPS} current={{ recipient: 0, amount: 1, confirm: 2 }[step]} />

            {step === 'recipient' && (
              <form className="money-main" onSubmit={(e) => { e.preventDefault(); void lookup(number); }}>
                <Field label="Số ví người nhận" hint="Số ví gồm 10 chữ số" error={error}>
                  <input value={number} onChange={(e) => { setNumber(e.target.value.replace(/\D/g, '').slice(0, 10)); setError(null); }} inputMode="numeric"
                    autoComplete="off" autoFocus required aria-invalid={!!error} />
                </Field>
                {people.length > 0 && (
                  <section className="people">
                    <h2>Đã chuyển gần đây</h2>
                    <ul>
                      {people.map((p) => (
                        <li key={p.walletNumber}>
                          <button type="button" disabled={busy} onClick={() => void lookup(p.walletNumber)}>
                            <span className="disc">{initial(p.name)}</span><span><strong>{p.name}</strong><small>{walletLabel(p.walletNumber)}</small></span>
                          </button>
                        </li>
                      ))}
                    </ul>
                  </section>
                )}
                <div className="dock">
                  <button className="btn btn-primary" disabled={number.length !== 10 || busy}>{busy ? 'Đang kiểm tra…' : 'Tiếp tục'}</button>
                </div>
              </form>
            )}

            {step === 'amount' && recipient && (
              <form className="money-main" onSubmit={toConfirm}>
                <div className="panel recipient">
                  <span className="disc">{initial(recipient.fullName)}</span>
                  <span><strong>{recipient.fullName}</strong><small>Số ví {walletLabel(recipient.walletNumber)}</small></span>
                  <button type="button" className="link" onClick={() => { setStep('recipient'); setNumber(''); setError(null); }}>Đổi</button>
                </div>
                <AmountInput label="Số tiền chuyển" text={amountText} onText={setAmountText} error={wrong}
                  hint={balance === undefined ? 'Chưa đọc được số dư' : `Số dư ${money(balance)}`} quick={[100_000, 200_000, 500_000, 1_000_000]} />
                <Field label="Lời nhắn (không bắt buộc)">
                  <input value={description} onChange={(e) => setDescription(e.target.value)} maxLength={140} />
                </Field>
                <div className="dock">
                  <p className="dock-total"><span>Tổng trừ, phí {money(0)}</span><strong>{money(amount)}</strong></p>
                  <button type="button" className="btn btn-secondary dock-back" onClick={back}>Quay lại</button>
                  <button className="btn btn-primary" disabled={!amount || !!wrong}>Tiếp tục</button>
                </div>
              </form>
            )}

            {step !== 'confirm' && (
              <aside className="panel summary" aria-label="Tóm tắt">
                <h2>Tóm tắt</h2>
                <dl className="rows">
                  <Row label="Người nhận">{recipient && step === 'amount' ? recipient.fullName : '—'}</Row>
                  <Row label="Số ví">{recipient && step === 'amount' ? walletLabel(recipient.walletNumber) : '—'}</Row>
                  <Row label="Số tiền">{amount ? money(amount) : '—'}</Row>
                  <Row label="Phí">{money(0)}</Row>
                </dl>
                <p className="total"><span>Tổng trừ</span><strong>{amount ? money(amount) : '—'}</strong></p>
              </aside>
            )}

            {step === 'confirm' && recipient && (
              <div className="money-single">
                <section className="panel sheet">
                  <StepHead><p>Chuyển tới {recipient.fullName}</p><strong className="sheet-amount">{money(amount)}</strong></StepHead>
                  <dl className="rows">
                    <Row label="Người nhận">{recipient.fullName}</Row>
                    <Row label="Số ví">{walletLabel(recipient.walletNumber)}</Row>
                    <Row label="Phí">{money(0)}</Row>
                    <Row label="Lời nhắn">{description.trim() || 'Không có'}</Row>
                  </dl>
                </section>
                <Alert>{error}</Alert>
                <div className="dock">
                  <button type="button" className="btn btn-secondary" onClick={back} disabled={busy}>Sửa</button>
                  <button type="button" className="btn btn-primary" onClick={() => void confirm()} disabled={busy}>{busy ? 'Đang gửi mã OTP…' : 'Xác nhận chuyển'}</button>
                </div>
              </div>
            )}
          </div>
        )}
      </RequireVerifiedEmail>
    </>
  );
}
