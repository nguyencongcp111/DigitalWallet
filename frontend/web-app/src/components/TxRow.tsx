import { Link } from 'react-router-dom';
import type { Transaction } from '../types';
import { money } from '../utils/format';
import { counterparty, when } from '../utils/tx';
import { Icon } from './Icon';
import { StatusBadge } from './ui';

export function TxRow({ tx, current }: { tx: Transaction; current?: boolean }) {
  const income = tx.direction === 'IN';
  const done = tx.status === 'COMPLETED';
  return (
    <Link to={`/history/${tx.transactionId}`} className="tx" aria-current={current || undefined}>
      <span className="disc"><Icon name={tx.type === 'DEPOSIT' ? 'bank' : income ? 'receive' : 'send'} size={18} /></span>
      <span className="tx-main">
        <strong>{tx.type === 'TRANSFER' && <span className="sr-only">{income ? 'Nhận từ ' : 'Chuyển tới '}</span>}{counterparty(tx)}</strong>
        <small>{when(tx.createdAt)}</small>
      </span>
      <span className="tx-side">
        <strong className={`sum${done ? (income ? ' in' : '') : ' off'}`}>{income ? '+' : '−'}{money(tx.amount)}</strong>
        {!done && <StatusBadge status={tx.status} />}
      </span>
    </Link>
  );
}
