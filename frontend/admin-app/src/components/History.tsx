import { useState } from 'react';
import type { CaseDetail } from '../types';
import { money, shortDateTime } from '../utils/format';

const DAYS = 30;
const LIMIT = 20;   // Payment sends at most this many

/** Earlier transfers of the sender on a 30-day line; the last, dark bar is the case itself. */
export function History({ detail }: { detail: CaseDetail }) {
  const [table, setTable] = useState(false);
  const { history } = detail;
  if (history.length === 0) {
    return (
      <section className="history">
        <header><h3>Các lần chuyển trước đó</h3></header>
        <p>Người gửi chưa chuyển lần nào trong {DAYS} ngày trước đó.</p>
      </section>
    );
  }

  const end = new Date(detail.createdAt).getTime();
  const largest = Math.max(...history.map((h) => h.amount));
  const top = Math.max(largest, detail.amount);
  const height = (amount: number) => `${Math.max(4, (amount / top) * 100)}%`;
  const same = history.filter((h) => h.sameRecipient).length;
  const summary = `${history.length === LIMIT ? `${LIMIT} lần gần nhất` : `${history.length} lần chuyển`}, tới `
    + `${new Set(history.map((h) => h.recipient)).size} người nhận. Lớn nhất ${money(largest)}. `
    + (same === 0 ? 'Chưa lần nào tới người nhận này.' : `${same} lần tới người nhận này.`);

  return (
    <section className="history">
      <header>
        <h3>Các lần chuyển trước đó</h3>
        <button type="button" className="btn btn-link" onClick={() => setTable(!table)}>{table ? 'Xem biểu đồ' : 'Xem từng lần'}</button>
      </header>
      {table ? (
        <table>
          <thead className="sr-only"><tr><th>Thời điểm</th><th>Người nhận</th><th>Số tiền</th></tr></thead>
          <tbody>
            {history.map((h) => (
              <tr key={h.at + h.amount}>
                <td>{shortDateTime(h.at)}</td>
                <td>{h.recipient}{h.sameRecipient && ' (người nhận này)'}</td>
                <td>{money(h.amount)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : (
        <>
          <div className="bars" role="img" aria-label={`Biểu đồ ${DAYS} ngày. ${summary}`}>
            {history.map((h) => (
              <i key={h.at + h.amount} title={`${shortDateTime(h.at)}: ${money(h.amount)}, ${h.recipient}`}
                style={{ left: `${Math.max(0, 100 - ((end - new Date(h.at).getTime()) / (DAYS * 86_400_000)) * 100) * 0.97}%`, height: height(h.amount) }} />
            ))}
            <i className="this" title={`Giao dịch này: ${money(detail.amount)}`} style={{ height: height(detail.amount) }} />
          </div>
          <div className="bars-axis"><span>{DAYS} ngày trước</span><strong>Giao dịch này</strong></div>
        </>
      )}
      <p>{summary}</p>
    </section>
  );
}
