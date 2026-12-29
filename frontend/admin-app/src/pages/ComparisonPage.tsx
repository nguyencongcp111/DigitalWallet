import { useCallback, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { Icon, LoadError, Notice, Select, Skeleton } from '../components/ui';
import { usePolling } from '../hooks/usePolling';
import { api, messageOf } from '../services/api';
import type { ComparisonView, Level, SideCounts } from '../types';
import { LEVEL, count, modelLabel } from '../utils/format';

const LEVELS: Level[] = ['LOW', 'MEDIUM', 'HIGH'];
const MIN_ALERTS = 30;   // Payment sends a precision from this many labelled alerts

function SideRow({ name, side, most }: { name: string; side: SideCounts; most: number }) {
  return (
    <tr>
      <th scope="row">{name}</th>
      <td>
        {side.alerts === 0 ? <span className="muted">Chưa có lần báo nào được gán nhãn</span> : (
          <div className="alerts" style={{ width: `${(side.alerts / most) * 100}%` }}>
            {side.hits > 0 && <span className="right" style={{ flexGrow: side.hits }}>Đúng {count(side.hits)}</span>}
            {side.falseAlarms > 0 && <span className="wrong" style={{ flexGrow: side.falseAlarms }}>Nhầm {count(side.falseAlarms)}</span>}
          </div>
        )}
      </td>
      <td className="figure">{count(side.missesSeen)}</td>
      <td>
        {side.precision === undefined
          ? <><strong>Chưa đủ nhãn</strong><small>{side.alerts}/{MIN_ALERTS} lần báo đã gán</small></>
          : <><span className="figure">{Math.round(side.precision * 100)}%</span><small>{count(side.hits)} trong {count(side.alerts)} lần báo</small></>}
      </td>
    </tr>
  );
}

function Matrix({ view }: { view: ComparisonView }) {
  return (
    <section className="panel matrix">
      <h2>Hai bên chấm khác nhau ở đâu</h2>
      <p>Số hồ sơ theo mức của mỗi bên. Bấm một ô để xem các hồ sơ đó.</p>
      <table>
        <thead><tr><td />{LEVELS.map((m) => <th key={m} scope="col">Mô hình: {LEVEL[m]}</th>)}</tr></thead>
        <tbody>
          {LEVELS.map((r) => (
            <tr key={r}>
              <th scope="row">Bộ luật: {LEVEL[r]}</th>
              {LEVELS.map((m) => {
                const n = view.matrix.find((c) => c.rules === r && c.model === m)?.count ?? 0;
                const className = (r === 'HIGH') !== (m === 'HIGH') ? 'cell one-side' : 'cell';
                const query = new URLSearchParams({ tab: 'labelled', rules: r, model: m, version: view.model ?? '' });
                return (
                  <td key={m}>
                    {n === 0 ? <span className={className}>0</span>
                      : <Link className={className} to={`/?${query}`} aria-label={`${n} hồ sơ: bộ luật ${LEVEL[r]}, mô hình ${LEVEL[m]}`}>{count(n)}</Link>}
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
      </table>
      <p className="legend"><i />Chỉ một bên báo mức Cao</p>
    </section>
  );
}

export function ComparisonPage() {
  const [params, setParams] = useSearchParams();
  const version = params.get('version');
  const load = useCallback(() => api.comparison(version), [version]);
  const { data, error, reload } = usePolling(load, 15_000);
  const [saving, setSaving] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);

  const download = async () => {
    setSaving(true);
    setProblem(null);
    try {
      const url = URL.createObjectURL(new Blob([await api.csv()], { type: 'text/csv;charset=utf-8' }));
      const a = document.createElement('a');
      a.href = url;
      a.download = 'nhan-giao-dich.csv';
      a.click();
      setTimeout(() => URL.revokeObjectURL(url), 10_000);
    } catch (e) {
      setProblem(`Chưa tải được CSV: ${messageOf(e)}`);
    } finally {
      setSaving(false);
    }
  };

  const most = data ? Math.max(data.rules.alerts, data.ml.alerts, 1) : 1;
  return (
    <main className="page">
      <div className="page-head">
        <div>
          <h1>Bộ luật và mô hình</h1>
          <p>{data ? `${count(data.labelled)} hồ sơ có nhãn Gian lận hoặc Bình thường, gán khi chưa thấy kết quả.` : 'So sánh trên các hồ sơ đã gán nhãn.'}</p>
        </div>
        {data?.model && (
          <div className="page-actions">
            <Select label="Phiên bản mô hình" value={data.model} options={data.models.map((m) => [m, modelLabel(m)])}
              onChange={(v) => setParams({ version: v }, { replace: true })} />
            <button type="button" className="btn btn-secondary" onClick={download} disabled={saving}><Icon name="download" size={16} />{saving ? 'Đang tải…' : 'Tải CSV'}</button>
          </div>
        )}
      </div>
      {error && <LoadError what="phần so sánh" message={error} stale={!!data} onRetry={reload} />}
      {problem && <Notice tone="bad">{problem}</Notice>}
      {!data && !error && <Skeleton rows={4} />}
      {data && data.labelled === 0 && (
        <div className="panel empty">
          <Icon name="scale" size={24} />
          <strong>Chưa có nhãn để so sánh</strong>
          <p>Cần ít nhất một hồ sơ có nhãn đầu tiên là Gian lận hoặc Bình thường.</p>
          <Link className="btn btn-primary" to="/">Mở hàng chờ gán nhãn</Link>
        </div>
      )}
      {data && data.labelled > 0 && (
        <>
          <div className="panel table-scroll">
            <table className="sides">
              <thead><tr><td /><th scope="col">Số lần báo mức Cao</th><th scope="col">Bỏ sót đã phát hiện</th><th scope="col">Đúng khi báo</th></tr></thead>
              <tbody>
                <SideRow name="Bộ luật" side={data.rules} most={most} />
                <SideRow name="Mô hình" side={data.ml} most={most} />
              </tbody>
            </table>
          </div>
          <div className="lower">
            <Matrix view={data} />
            <div className="notes">
              <h2>Vì sao không có tỉ lệ bắt được</h2>
              <p>Khi không bên nào báo mức Cao, chỉ khoảng 10% giao dịch được đưa vào hàng chờ. Số gian lận bị cả hai bỏ sót vì thế không đếm đủ, và một tỉ lệ tính từ đó sẽ sai.</p>
              <h2>Nhãn nào được tính</h2>
              <p>Chỉ nhãn đầu tiên của mỗi hồ sơ, gán khi chưa thấy kết quả của máy. Hồ sơ "Chưa rõ" không được tính.</p>
            </div>
          </div>
        </>
      )}
    </main>
  );
}
