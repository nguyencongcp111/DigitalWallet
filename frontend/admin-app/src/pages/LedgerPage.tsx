import { Icon, LoadError, Skeleton } from '../components/ui';
import { usePolling } from '../hooks/usePolling';
import { api } from '../services/api';
import { count, dateTimeSeconds, money } from '../utils/format';

function Finding({ text, n }: { text: string; n: number }) {
  return (
    <div className="finding">
      <span className={n === 0 ? 'ok' : 'bad'}><Icon name={n === 0 ? 'check' : 'cross'} size={16} /></span>
      <span>{text}</span>
      <strong>{count(n)}</strong>
    </div>
  );
}

export function LedgerPage() {
  const { data, error, loading, reload } = usePolling(api.integrity, 0);
  const gap = data ? Math.abs(data.totalDebit - data.totalCredit) : 0;
  return (
    <main className="page page-narrow">
      <div className="page-head">
        <div>
          <h1>Sổ cái</h1>
          <p>{data ? `Kiểm tra lúc ${dateTimeSeconds(data.checkedAt)}` : 'Mỗi giao dịch phải có tổng nợ bằng tổng có.'}</p>
        </div>
        <button type="button" className="btn btn-secondary" onClick={reload} disabled={loading}>
          <Icon name="refresh" size={16} />{loading ? 'Đang kiểm tra…' : 'Kiểm tra lại'}
        </button>
      </div>
      {error && <LoadError what="kết quả kiểm tra" message={error} stale={!!data} onRetry={reload} />}
      {!data && !error && <Skeleton rows={3} />}
      {data && (
        <>
          <section className="panel ledger" aria-live="polite">
            <h2 className={data.ok ? 'ok' : 'bad'}>
              <Icon name={data.ok ? 'check' : 'cross'} size={22} />
              {data.ok ? 'Sổ cái khớp' : gap > 0 ? `Sổ cái lệch ${money(gap)}` : 'Sổ cái có sai lệch'}
            </h2>
            <dl>
              <div><dt>Tổng nợ</dt><dd>{money(data.totalDebit)}</dd></div>
              <span className={gap === 0 ? 'muted' : 'bad'} role="img" aria-label={gap === 0 ? 'bằng' : 'khác'}>{gap === 0 ? '=' : '≠'}</span>
              <div><dt>Tổng có</dt><dd>{money(data.totalCredit)}</dd></div>
            </dl>
            <Finding text="Ví có số dư khác sổ cái" n={data.walletsOutOfBalance} />
            <Finding text="Giao dịch có bút toán không cân" n={data.unbalancedTransactions} />
          </section>
          <p className="aside">
            {data.ok ? 'Trang này chỉ để xem. Số dư chỉ thay đổi qua giao dịch.'
              : 'Trang này không sửa được số dư. Hãy tìm nguyên nhân ở dịch vụ sổ cái trước khi cho chạy tiếp.'}
          </p>
        </>
      )}
    </main>
  );
}
