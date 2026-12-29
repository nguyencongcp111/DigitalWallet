import { useCallback, useEffect, useRef, useState } from 'react';
import { useSummary } from '../components/Shell';
import { Empty, Icon, LoadError, Notice, Skeleton } from '../components/ui';
import { usePolling } from '../hooks/usePolling';
import { ApiError, api, messageOf } from '../services/api';
import type { Outcome, StuckItem } from '../types';
import { ago, dateTime, money } from '../utils/format';

const ASK_EVERY = 2000;
const ASK_FOR = 60_000;
const SHOW_RESULT = 5000;

/** `leaving`: finished, the row fades out. */
interface Retry { item: StuckItem; phase: 'running' | 'done' | 'leaving'; tone?: 'ok' | 'bad' | 'wait'; text?: string }

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
const bank = (charged?: boolean) =>
  charged === undefined ? 'Không qua ngân hàng' : charged ? 'Đã trừ tiền ngân hàng' : 'Chưa rõ đã trừ tiền chưa';

export function StuckPage() {
  const { data, error, reload } = usePolling(api.stuck, 5000);
  const { reloadSummary } = useSummary();
  const [retries, setRetries] = useState<Record<string, Retry>>({});
  const [problem, setProblem] = useState<string | null>(null);
  const alive = useRef(true);
  useEffect(() => {
    alive.current = true;
    return () => { alive.current = false; };
  }, []);

  const put = useCallback((r: Retry) => setRetries((all) => ({ ...all, [r.item.transactionId]: r })), []);
  const drop = useCallback((id: string) => setRetries(({ [id]: _, ...rest }) => rest), []);

  const finish = async (item: StuckItem, tone: 'ok' | 'bad' | 'wait', text: string) => {
    put({ item, phase: 'done', tone, text });
    void reload();
    reloadSummary();
    await wait(SHOW_RESULT);
    put({ item, phase: 'leaving', tone, text });
    await wait(200);
    drop(item.transactionId);
  };

  const retry = async (item: StuckItem) => {
    const id = item.transactionId;
    setProblem(null);
    put({ item, phase: 'running' });
    try {
      await api.retry(id);
    } catch (e) {
      drop(id);
      setProblem(e instanceof ApiError && e.code === 'NOT_STUCK' ? e.message : `Chưa thử lại được: ${messageOf(e)}`);
      void reload();
      return;
    }
    const until = Date.now() + ASK_FOR;
    while (alive.current && Date.now() < until) {
      await wait(ASK_EVERY);
      let o: Outcome;
      try {
        o = await api.outcome(id);
      } catch {
        continue;   // ask again: the retry itself was accepted
      }
      if (o.status === 'PROCESSING') continue;
      if (o.status === 'COMPLETED') return finish(item, 'ok', 'Đã hoàn tất');
      if (o.status === 'NEEDS_REVIEW') return finish(item, 'wait', 'Vẫn chưa biết kết quả');
      return finish(item, 'bad', `Thất bại${o.failureReason ? `: ${o.failureReason}` : ''}`);
    }
    if (alive.current) void finish(item, 'wait', 'Vẫn đang xử lý, hãy xem lại sau');
  };

  // A retried transaction leaves the server's list at once; its row stays until the result has been read.
  const rows = new Map((data ?? []).map((s) => [s.transactionId, s]));
  for (const r of Object.values(retries)) rows.set(r.item.transactionId, r.item);
  const items = [...rows.values()].sort((a, b) => a.stuckSince.localeCompare(b.stuckSince));

  return (
    <main className="page">
      <div className="page-head">
        <div>
          <h1>Chờ kiểm tra</h1>
          <p>Hệ thống đã tự thử nhiều lần mà chưa biết kết quả. Thử lại không trừ tiền hai lần.</p>
        </div>
      </div>
      {error && <LoadError what="danh sách" message={error} stale={!!data} onRetry={reload} />}
      {problem && <Notice key={problem} tone="wait">{problem}</Notice>}
      {!data && !error && <Skeleton rows={3} />}
      {data && items.length === 0 && <div className="panel"><Empty title="Không có giao dịch nào bị kẹt">Giao dịch tự động thử lại không xong sẽ hiện ở đây.</Empty></div>}
      {items.length > 0 && (
        <div className="panel table-scroll">
          <table className="stuck">
            <thead>
              <tr><th>Loại</th><th className="num">Số tiền</th><th>Kẹt từ</th><th className="num">Đã thử</th><th>Lý do</th><th>Ngân hàng</th><th><span className="sr-only">Hành động</span></th></tr>
            </thead>
            <tbody>
              {items.map((s) => {
                const r = retries[s.transactionId];
                return (
                  <tr key={s.transactionId} className={r?.phase === 'leaving' ? 'leaving' : ''}>
                    <td title={`Mã ${s.transactionId}`}>{s.type === 'DEPOSIT' ? 'Nạp tiền' : 'Chuyển tiền'}</td>
                    <td className="num"><strong>{money(s.amount)}</strong></td>
                    <td title={dateTime(s.stuckSince)}>{ago(s.stuckSince)}</td>
                    <td className="num">{s.attempts} lần</td>
                    <td>
                      {s.reason ?? 'Không rõ'}
                      {s.lastRetryAt && <small title={dateTime(s.lastRetryAt)}>Đã thử lại {s.retries} lần từ trang này, gần nhất {ago(s.lastRetryAt)}</small>}
                    </td>
                    <td>{bank(s.bankCharged)}</td>
                    <td className="action" aria-live="polite">
                      {r && r.phase !== 'running'
                        ? <span className={`result ${r.tone}`}><Icon name={r.tone === 'ok' ? 'check' : r.tone === 'bad' ? 'cross' : 'clock'} size={16} />{r.text}</span>
                        : <button type="button" className="btn btn-secondary" disabled={!!r} onClick={() => void retry(s)}>{r ? 'Đang thử lại…' : 'Thử lại một lần'}</button>}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </main>
  );
}
