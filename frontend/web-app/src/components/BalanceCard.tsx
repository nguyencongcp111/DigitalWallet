import type { MonthTotal, Wallet } from '../types';
import { money } from '../utils/format';
import { amountSize, walletLabel } from '../utils/tx';
import { Icon } from './Icon';
import { Copy, LoadError } from './ui';

/** Value and mask share one box, so covering an amount never moves anything. */
export function Secret({ hidden, text }: { hidden: boolean; text: string }) {
  return (
    <span className="secret" data-hidden={hidden}>
      <span aria-hidden={hidden}>{text}</span>
      <span aria-hidden="true">••••••</span>
      {hidden && <span className="sr-only">đã ẩn</span>}
    </span>
  );
}

const monthNumber = (month: string) => Number(month.slice(5));

/** Spending of the last six months; nothing is drawn when there is nothing to compare. */
function Bars({ totals, hidden }: { totals: MonthTotal[]; hidden: boolean }) {
  const months = [...totals].reverse();
  const top = Math.max(...months.map((m) => m.out));
  if (!(top > 0)) return null;
  return (
    <figure className="bars" data-hidden={hidden}>
      <figcaption aria-hidden="true">Đã chi 6 tháng</figcaption>
      <ol aria-hidden="true">
        {months.map((m, i) => (
          <li key={m.month} className={i === months.length - 1 ? 'now' : ''}>
            <i style={{ height: `${m.out ? Math.max(4, Math.round((m.out / top) * 100)) : 0}%` }} /><span>T{monthNumber(m.month)}</span>
          </li>
        ))}
      </ol>
      {!hidden && <p className="sr-only">Đã chi 6 tháng gần nhất: {months.map((m) => `tháng ${monthNumber(m.month)} ${money(m.out)}`).join(', ')}.</p>}
    </figure>
  );
}

export function BalanceCard({ wallet, error, onRetry, totals, hidden, onToggle }: {
  wallet: Wallet | null; error: string | null; onRetry: () => void; totals: MonthTotal[] | null; hidden: boolean; onToggle: () => void;
}) {
  const text = wallet ? money(wallet.balance) : '';
  return (
    <section className="balance" aria-label="Số dư">
      <span className="balance-label">Số dư{wallet && wallet.status !== 'ACTIVE' && ' · Ví đang bị khoá'}</span>
      <button type="button" className="icon-btn" onClick={onToggle} aria-pressed={hidden} aria-label="Ẩn số tiền" title={hidden ? 'Hiện số tiền' : 'Ẩn số tiền'}>
        <Icon name={hidden ? 'hidden' : 'eye'} />
      </button>
      {error && !wallet ? <LoadError onRetry={onRetry}>Không tải được số dư. {error}.</LoadError> : (
        <strong className="balance-amount" data-size={amountSize(text)}>{wallet ? <Secret hidden={hidden} text={text} /> : '\u00a0'}</strong>
      )}
      {wallet && <p className="balance-number"><span>Số ví</span> <Copy value={wallet.walletNumber} label="số ví" shown={walletLabel(wallet.walletNumber)} /></p>}
      {totals && <Bars totals={totals} hidden={hidden} />}
    </section>
  );
}

/** Amber belongs to this card and to this month's bar only. */
export function SpentCard({ totals, error, onRetry, hidden }: { totals: MonthTotal[] | null; error: string | null; onRetry: () => void; hidden: boolean }) {
  const now = totals?.[0];
  const text = now ? money(now.out) : '';
  return (
    <section className="spent" aria-label="Chi tiêu tháng này">
      {error && !now ? <LoadError onRetry={onRetry}>Không tải được tổng tháng này. {error}.</LoadError> : (
        <>
          <p><span>Đã chi{now ? ` tháng ${monthNumber(now.month)}` : ''}</span>
            <strong className="spent-amount" data-size={amountSize(text)}>{now ? <Secret hidden={hidden} text={text} /> : '\u00a0'}</strong></p>
          <p><span>Thu</span><strong>{now ? <Secret hidden={hidden} text={money(now.in)} /> : '\u00a0'}</strong></p>
        </>
      )}
    </section>
  );
}
