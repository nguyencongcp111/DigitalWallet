import { Link } from 'react-router-dom';
import type { Transaction } from '../types';
import { dateTime, money } from '../utils/format';
import { accountLabel, bankLabel, canRepeat, clock, isMoving, repeatOf, stages, walletLabel } from '../utils/tx';
import { Icon } from './Icon';
import { Copy, Row, StepHead } from './ui';

const VERB = (t: Transaction) => (t.type === 'DEPOSIT' ? 'Nạp tiền' : t.direction === 'IN' ? 'Nhận tiền' : 'Chuyển tiền');

function headline(t: Transaction): { tone: 'ok' | 'bad' | 'wait'; text: string; more?: string } {
  if (t.status === 'COMPLETED') return { tone: 'ok', text: `${VERB(t)} thành công` };
  if (isMoving(t)) return { tone: 'wait', text: 'Đang xử lý', more: 'Trang này tự cập nhật.' };
  if (t.status === 'NEEDS_REVIEW') return { tone: 'wait', text: 'Đang kiểm tra', more: 'Vui lòng không tạo lại giao dịch này.' };
  if (t.status === 'EXPIRED') return { tone: 'bad', text: 'Giao dịch đã hết hạn', more: t.failureReason };
  if (t.status === 'CANCELLED') return { tone: 'bad', text: 'Giao dịch đã huỷ', more: t.failureReason };
  return { tone: 'bad', text: `${VERB(t)} không thành công`, more: t.failureReason };
}

/** Outcome and detail of one transaction; `flow` when the person has just been through it. */
export function Result({ tx, flow, justDone, takeFocus }: { tx: Transaction; flow: boolean; justDone: boolean; takeFocus: boolean }) {
  const income = tx.direction === 'IN';
  const { tone, text, more } = headline(tx);
  const other = income ? tx.sender : tx.receiver;
  const path = stages(tx);
  const short = `${tx.transactionId.slice(0, 4)}…${tx.transactionId.slice(-4)}`;
  return (
    <>
      <section className={`panel sheet result result-${tone}${justDone ? ' just-done' : ''}`}>
        <StepHead take={takeFocus} role={flow ? 'status' : undefined}>
          <span className="result-mark"><Icon name={tone === 'ok' ? 'check' : tone === 'bad' ? 'cross' : 'clock'} size={26} /></span>
          <h2>{text}</h2>
          <strong className="sheet-amount">{income ? '+' : '−'}{money(tx.amount)}</strong>
          <p>{tx.type === 'DEPOSIT' ? `Từ ${bankLabel(tx.bankAccount?.bankName)} ${accountLabel(tx.bankAccount?.maskedAccountNumber)}` : `${income ? 'Từ' : 'Tới'} ${other?.name ?? 'Không rõ tên'}`}</p>
          {more && <p className="result-more">{more}</p>}
        </StepHead>
        {path.length > 0 && (
          <ol className="stages">
            {path.map((s, i) => (
              <li key={s.text} className={s.state}>
                <i><Icon name={s.state === 'done' ? 'check' : 'clock'} size={16} /></i><strong>{s.text}</strong>
                {i === path.length - 1 && tx.completedAt && <small>{clock(tx.completedAt)}</small>}
              </li>
            ))}
          </ol>
        )}
        <dl className="rows">
          <Row label="Thời gian">{dateTime(tx.createdAt)}</Row>
          {tx.type === 'TRANSFER' && other?.walletNumber && <Row label={income ? 'Số ví gửi' : 'Số ví nhận'}>{walletLabel(other.walletNumber)}</Row>}
          <Row label="Phí">{money(tx.fee)}</Row>
          {tx.description && <Row label="Lời nhắn">{tx.description}</Row>}
          {tx.stepUpMethod && <Row label="Bảo mật">Đã xác thực thêm bằng mật khẩu</Row>}
        </dl>
        <dl className="rows">
          <Row label="Mã giao dịch"><Copy value={tx.transactionId} label="mã giao dịch" shown={short} /></Row>
          {tx.bankReference && <Row label="Mã ngân hàng"><Copy value={tx.bankReference} label="mã ngân hàng" /></Row>}
        </dl>
      </section>
      <Actions tx={tx} flow={flow || justDone} />
    </>
  );
}

function Actions({ tx, flow }: { tx: Transaction; flow: boolean }) {
  const again = canRepeat(tx) && (!flow || tx.status !== 'COMPLETED');
  const home = <Link className={`btn ${again ? 'btn-secondary' : 'btn-primary'}`} to="/">Về trang chủ</Link>;
  if (tx.type === 'TRANSFER' && tx.direction === 'IN') return null;
  if (isMoving(tx) || tx.status === 'NEEDS_REVIEW') return flow ? <div className="dock">{home}</div> : null;
  if (tx.type === 'DEPOSIT') {
    return <div className="dock"><Link className="btn btn-secondary" to="/deposit">Nạp tiếp</Link>{flow && home}</div>;
  }
  if (!again) return <div className="dock"><Link className="btn btn-secondary" to="/transfer">Chuyển tiếp</Link>{home}</div>;
  return (
    <div className="dock dock-again">
      <Link className="btn btn-primary" to="/transfer" state={repeatOf(tx)}>Chuyển lại</Link>
      {flow ? home : <Link className="btn btn-secondary" to="/transfer">Chuyển tiếp</Link>}
      <p className="field-hint">Chuyển lại điền sẵn người nhận, số tiền và lời nhắn.{!flow && ' Chuyển tiếp bắt đầu với người nhận khác.'}</p>
    </div>
  );
}
