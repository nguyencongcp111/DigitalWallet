import { useEffect, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { AmountInput } from '../components/AmountInput';
import { BankChoice } from '../components/BankChoice';
import { NeedFirst } from '../components/NeedFirst';
import { RequireVerifiedEmail } from '../components/RequireVerifiedEmail';
import { runningState } from '../components/TxAuthFlow';
import { Alert, LoadError, PageHead, Row, Spinner, StepHead, Steps } from '../components/ui';
import { useAsync } from '../hooks/useAsync';
import { api } from '../services/api';
import { money, newIdempotencyKey, parseAmount } from '../utils/format';
import { DEPOSIT_STEPS, accountLabel, amountError, bankLabel, needFirst, walletLabel } from '../utils/tx';

/** UC07 — deposit from a linked (simulated) bank account through BPS. */
export function DepositPage() {
  const navigate = useNavigate();
  const wallet = useAsync(() => api.wallet());
  const accounts = useAsync(() => api.bankAccounts());
  const [step, setStep] = useState<'form' | 'confirm'>('form');
  const [bankId, setBankId] = useState('');
  const [amountText, setAmountText] = useState('');
  const [key, setKey] = useState(newIdempotencyKey);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const amount = parseAmount(amountText);
  const wrong = amountError('DEPOSIT', amount);

  useEffect(() => {
    if (!bankId && accounts.data?.length) {
      setBankId((accounts.data.find((a) => a.isDefault) ?? accounts.data[0]).linkedBankAccountId);
    }
  }, [accounts.data, bankId]);
  const bank = accounts.data?.find((a) => a.linkedBankAccountId === bankId);

  const toConfirm = (e: FormEvent) => {
    e.preventDefault();
    if (!amount || wrong || !bank) return;
    setError(null);
    setKey(newIdempotencyKey());
    setStep('confirm');
  };

  const confirm = async () => {
    setBusy(true); setError(null);
    try {
      const tx = await api.createDeposit(key, { linkedBankAccountId: bankId, amount });
      navigate(`/history/${tx.transactionId}`, { replace: true, state: runningState(tx) });
    } catch (err) {
      setError((err as Error).message);
      setBusy(false);
    }
  };

  const back = () => { setError(null); if (step === 'form') navigate('/'); else setStep('form'); };

  return (
    <>
      <PageHead title="Nạp tiền" back={back} />
      <RequireVerifiedEmail>
        {!accounts.data ? (accounts.error
          ? <LoadError onRetry={accounts.reload}>Không tải được ngân hàng liên kết. {accounts.error}.</LoadError> : <Spinner />
        ) : needFirst('DEPOSIT', accounts.data.length) ? (
          <NeedFirst icon="bank" title="Liên kết ngân hàng trước khi nạp tiền" to="/bank-accounts" action="Liên kết ngân hàng" next="/deposit">
            Tiền nạp vào ví lấy từ tài khoản ngân hàng của bạn. Liên kết xong, bạn quay lại đúng màn này.
          </NeedFirst>
        ) : (
          <div className="money">
            <Steps steps={DEPOSIT_STEPS} current={step === 'form' ? 0 : 1} />

            {step === 'form' ? (
              <>
                <form className="money-main" onSubmit={toConfirm}>
                  <AmountInput label="Số tiền nạp" text={amountText} onText={setAmountText} error={wrong}
                    hint={`Từ ${money(10_000)} đến ${money(100_000_000)}`} quick={[100_000, 500_000, 1_000_000, 5_000_000]} />
                  <BankChoice accounts={accounts.data} value={bankId} onChange={setBankId} />
                  <div className="dock">
                    <p className="dock-total"><span>Cộng vào ví</span><strong>{money(amount)}</strong></p>
                    <button className="btn btn-primary" disabled={!amount || !!wrong || !bank}>Tiếp tục</button>
                  </div>
                </form>
                <aside className="panel summary" aria-label="Tóm tắt">
                  <h2>Tóm tắt</h2>
                  <dl className="rows">
                    <Row label="Từ">{bank ? bankLabel(bank.bankName) : '—'}</Row>
                    <Row label="Tài khoản">{bank ? accountLabel(bank.maskedAccountNumber) : '—'}</Row>
                    <Row label="Số dư ví hiện tại">{wallet.data ? money(wallet.data.balance) : '—'}</Row>
                    <Row label="Phí">{money(0)}</Row>
                  </dl>
                  <p className="total"><span>Cộng vào ví</span><strong>{amount ? money(amount) : '—'}</strong></p>
                </aside>
              </>
            ) : bank && (
              <div className="money-single">
                <section className="panel sheet">
                  <StepHead><p>Nạp từ {bankLabel(bank.bankName)}</p><strong className="sheet-amount">{money(amount)}</strong></StepHead>
                  <dl className="rows">
                    <Row label="Tài khoản">{accountLabel(bank.maskedAccountNumber)}</Row>
                    <Row label="Chủ tài khoản">{bank.accountHolderName}</Row>
                    <Row label="Vào ví">{walletLabel(wallet.data?.walletNumber) || '—'}</Row>
                    <Row label="Phí">{money(0)}</Row>
                  </dl>
                </section>
                <Alert>{error}</Alert>
                <div className="dock">
                  <button type="button" className="btn btn-secondary" onClick={back} disabled={busy}>Sửa</button>
                  <button type="button" className="btn btn-primary" onClick={() => void confirm()} disabled={busy}>{busy ? 'Đang gửi mã OTP…' : 'Xác nhận nạp'}</button>
                </div>
              </div>
            )}
          </div>
        )}
      </RequireVerifiedEmail>
    </>
  );
}
