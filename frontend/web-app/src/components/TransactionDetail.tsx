import { useEffect, useRef } from 'react';
import { useNavigate } from 'react-router-dom';
import { useTransaction } from '../hooks/useTransaction';
import type { Transaction } from '../types';
import { DEPOSIT_STEPS, TRANSFER_STEPS, waitsForYou } from '../utils/tx';
import { Result } from './Result';
import { TxAuthFlow, type Running } from './TxAuthFlow';
import { LoadError, PageHead, Spinner, Steps } from './ui';

/**
 * UC05 — one transaction at its own address: OTP, password and result all happen here, so a reload or a second tab
 * finds the step that is due. `beside` puts it next to the history list, without a title of its own.
 */
export function TransactionDetail({ id, initial, running, beside, onChange }: {
  id: string; initial?: Transaction; running?: Running; beside?: boolean; onChange?: (t: Transaction) => void;
}) {
  const { tx, error, put, reload } = useTransaction(id, initial);
  const navigate = useNavigate();
  const wasOpen = useRef(false);
  const asked = useRef(false);   // a form of this page has gone, and the focus with it
  if (tx && tx.status !== 'COMPLETED') wasOpen.current = true;
  if (tx && waitsForYou(tx)) asked.current = true;
  useEffect(() => { if (tx) onChange?.(tx); }, [tx, onChange]);

  const body = tx ? (waitsForYou(tx)
    ? <TxAuthFlow tx={tx} otp={running?.otp} onChange={put} onStale={() => void reload()} />
    : <Result tx={tx} flow={!!running} justDone={tx.status === 'COMPLETED' && wasOpen.current} takeFocus={asked.current} />
  ) : error ? <LoadError onRetry={() => void reload()}>Không tải được giao dịch. {error}.</LoadError> : <Spinner />;

  if (beside) return <div className="detail">{body}</div>;
  const steps = tx?.type === 'DEPOSIT' ? DEPOSIT_STEPS : TRANSFER_STEPS;
  return (
    <>
      <PageHead title={running && tx ? (tx.type === 'DEPOSIT' ? 'Nạp tiền' : 'Chuyển tiền') : 'Chi tiết giao dịch'} back={() => navigate(running ? '/' : '/history')} />
      <div className="money">
        {running && tx && <Steps steps={steps} current={steps.length - (waitsForYou(tx) ? 2 : 1)} />}
        <div className="money-single">{body}</div>
      </div>
    </>
  );
}
