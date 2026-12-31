import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { useLocation, useParams } from 'react-router-dom';
import { TransactionDetail } from '../components/TransactionDetail';
import type { Running } from '../components/TxAuthFlow';
import { TxRow } from '../components/TxRow';
import { LoadError, PageHead, Spinner } from '../components/ui';
import { useAsync } from '../hooks/useAsync';
import { useMedia } from '../hooks/useMedia';
import { api } from '../services/api';
import type { Transaction } from '../types';
import { money } from '../utils/format';
import { groupByMonth, mergePages } from '../utils/tx';

const FILTERS = [['', 'Tất cả'], ['TRANSFER', 'Chuyển và nhận'], ['DEPOSIT', 'Nạp tiền']] as const;
type Filter = (typeof FILTERS)[number][0];
const SIZE = 20;

/** UC04 and UC05. From 1024 px the list and one transaction side by side; below that one or the other. */
export function HistoryPage() {
  const { id } = useParams();
  const wide = useMedia('(min-width: 1024px)');
  const running = useLocation().state as Running | null;
  const alone = !!id && (!!running?.flow || !wide);
  const listNeeded = useRef(false);
  const [latest, setLatest] = useState<Transaction>();   // what the detail knows, for the row in the list
  if (!alone) listNeeded.current = true;
  return (
    <>
      {id && alone && <TransactionDetail key={id} id={id} running={running?.flow ? running : undefined} onChange={setLatest} />}
      {listNeeded.current && <History id={id} wide={wide} away={alone} latest={latest} onDetail={setLatest} />}
    </>
  );
}

/** Stays mounted behind a detail page on a phone, so going back finds the same rows at the same place. */
function History({ id, wide, away, latest, onDetail }: {
  id?: string; wide: boolean; away: boolean; latest?: Transaction; onDetail: (t: Transaction) => void;
}) {
  const [filter, setFilter] = useState<Filter>('');
  const [items, setItems] = useState<Transaction[] | null>(null);
  const [next, setNext] = useState<number | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const totals = useAsync(() => api.summary(24));
  const request = useRef(0);
  const scroll = useRef(0);

  const load = useCallback(async (type: Filter, page: number) => {
    const asked = ++request.current;
    setBusy(true); setError(null);
    try {
      const r = await api.transactions(page, SIZE, type || undefined);
      if (asked !== request.current) return;
      setItems((shown) => (page === 0 || !shown ? r.items : mergePages(shown, r.items)));
      setNext(page + 1 < r.totalPages ? page + 1 : null);
    } catch (e) {
      if (asked !== request.current) return;
      setError(e instanceof Error ? e.message : 'Đã có lỗi xảy ra');
      if (page === 0) { setItems(null); setNext(null); }   // rows of the previous filter must not stay under this one
    } finally {
      if (asked === request.current) setBusy(false);
    }
  }, []);
  useEffect(() => { void load(filter, 0); }, [load, filter]);

  useLayoutEffect(() => {
    if (away) { window.scrollTo(0, 0); return; }
    window.scrollTo(0, scroll.current);
    const keep = () => { scroll.current = window.scrollY; };
    window.addEventListener('scroll', keep, { passive: true });
    return () => window.removeEventListener('scroll', keep);
  }, [away]);

  const reloadTotals = totals.reload;
  useEffect(() => {
    const old = items?.find((x) => x.transactionId === latest?.transactionId);
    if (!latest || !old || old.status === latest.status) return;
    setItems((shown) => shown && shown.map((x) => (x.transactionId === latest.transactionId ? latest : x)));
    if (latest.status === 'COMPLETED') void reloadTotals();
  }, [latest]); // eslint-disable-line react-hooks/exhaustive-deps -- a list loaded later is newer than `latest`

  if (away) return null;
  const shownId = id ?? (wide ? items?.[0]?.transactionId : undefined);
  const sums = new Map(totals.data?.map((m) => [m.month, m]));
  return (
    <>
      <PageHead title="Lịch sử" />
      <div className="history">
        <div className="history-list">
          <div className="filters" role="group" aria-label="Lọc giao dịch">
            {FILTERS.map(([v, text]) => <button type="button" key={v} aria-pressed={filter === v} onClick={() => setFilter(v)}>{text}</button>)}
          </div>
          <section className="panel recent" aria-busy={busy}>
            {items && items.length === 0 && <p className="empty">{filter ? 'Chưa có giao dịch loại này.' : 'Chưa có giao dịch nào.'}</p>}
            {items && groupByMonth(items).map((g) => {
              const sum = filter === '' ? sums.get(g.month) : undefined;
              return (
                <section key={g.month}>
                  <header className="month">
                    <h2>Tháng {Number(g.month.slice(5))}, {g.month.slice(0, 4)}</h2>
                    {sum && <p><span>Thu {money(sum.in)}</span> <span>Chi {money(sum.out)}</span></p>}
                  </header>
                  <ul>{g.items.map((t) => <li key={t.transactionId}><TxRow tx={t} current={wide && t.transactionId === shownId} /></li>)}</ul>
                </section>
              );
            })}
            {!items && !error && <Spinner />}
            {error ? <LoadError onRetry={() => void load(filter, items ? next ?? 0 : 0)}>Không tải được lịch sử. {error}.</LoadError>
              : next !== null && <button type="button" className="more" disabled={busy} onClick={() => void load(filter, next)}>{busy ? 'Đang tải…' : 'Xem thêm'}</button>}
          </section>
        </div>
        {wide && shownId && (
          <TransactionDetail key={shownId} id={shownId} beside initial={items?.find((t) => t.transactionId === shownId)} onChange={onDetail} />
        )}
      </div>
    </>
  );
}
