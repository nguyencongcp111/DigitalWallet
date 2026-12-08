import { Link, useParams } from 'react-router-dom';
import { TxSummary } from '../components/TxSummary';
import { Alert, Spinner } from '../components/ui';
import { useAsync } from '../hooks/useAsync';
import { api } from '../services/api';

/** UC05 — transaction detail. */
export function TransactionDetailPage() {
  const { id = '' } = useParams();
  const { data, error, loading } = useAsync(() => api.transaction(id), [id]);
  return (
    <div className="stack narrow">
      <Link to="/history" className="back">‹ Lịch sử giao dịch</Link>
      <h1>Chi tiết giao dịch</h1>
      <div className="card">{loading ? <Spinner /> : error ? <Alert>{error}</Alert> : data && <TxSummary tx={data} />}</div>
    </div>
  );
}
