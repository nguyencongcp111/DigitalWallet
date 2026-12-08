import { useState } from 'react';
import { Link } from 'react-router-dom';
import { Alert, Spinner, StatusBadge } from '../components/ui';
import { useAsync } from '../hooks/useAsync';
import { api } from '../services/api';
import { dateTime, money } from '../utils/format';

/** UC04 — transaction history. */
export function HistoryPage() {
  const [page, setPage] = useState(0);
  const [type, setType] = useState('');
  const { data, error, loading } = useAsync(() => api.transactions(page, 15, type || undefined), [page, type]);

  return (
    <div className="stack">
      <div className="page-head">
        <h1>Lịch sử giao dịch</h1>
        <select value={type} onChange={(e) => { setType(e.target.value); setPage(0); }} aria-label="Lọc loại giao dịch">
          <option value="">Tất cả</option>
          <option value="TRANSFER">Chuyển tiền</option>
          <option value="DEPOSIT">Nạp tiền</option>
        </select>
      </div>
      <div className="card">
        {loading ? <Spinner /> : error ? <Alert>{error}</Alert> : !data || data.items.length === 0 ? (
          <p className="muted">Chưa có giao dịch nào.</p>
        ) : (
          <>
            <table className="table">
              <thead>
                <tr><th>Thời gian</th><th>Giao dịch</th><th>Nội dung</th><th>Trạng thái</th><th className="num">Số tiền</th></tr>
              </thead>
              <tbody>
                {data.items.map((t) => (
                  <tr key={t.transactionId}>
                    <td data-label="Thời gian">{dateTime(t.createdAt)}</td>
                    <td data-label="Giao dịch">
                      <Link to={`/history/${t.transactionId}`}>
                        {t.type === 'DEPOSIT' ? `Nạp từ ${t.bankAccount?.bankCode ?? 'ngân hàng'} ${t.bankAccount?.maskedAccountNumber ?? ''}` :
                          t.direction === 'OUT' ? `Chuyển tới ${t.receiver?.name}` : `Nhận từ ${t.sender?.name}`}
                      </Link>
                    </td>
                    <td data-label="Nội dung" className="muted">{t.description ?? '—'}</td>
                    <td data-label="Trạng thái"><StatusBadge status={t.status} /></td>
                    <td data-label="Số tiền" className={`num ${t.direction === 'IN' ? 'amount-in' : 'amount-out'}`}>
                      {t.direction === 'IN' ? '+' : '−'}{money(t.amount)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            <div className="pager">
              <button className="btn btn-ghost btn-sm" disabled={page === 0} onClick={() => setPage(page - 1)}>‹ Trước</button>
              <span className="muted">Trang {data.page + 1} / {Math.max(1, data.totalPages)} · {data.totalItems} giao dịch</span>
              <button className="btn btn-ghost btn-sm" disabled={page + 1 >= data.totalPages} onClick={() => setPage(page + 1)}>Sau ›</button>
            </div>
          </>
        )}
      </div>
    </div>
  );
}
