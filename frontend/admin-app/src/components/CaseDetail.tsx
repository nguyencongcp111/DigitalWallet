import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, api, messageOf } from '../services/api';
import type { CaseDetail as Case, Evidence, Label } from '../types';
import { count, dateTime, decimal, duration, money } from '../utils/format';
import { History } from './History';
import { LabelForm } from './LabelForm';
import { Reveal, Sealed } from './Reveal';
import { Icon, LabelChip, LoadError, Notice, Skeleton } from './ui';

/** A missing value says so in words: 0 would be a claim. */
function Row({ name, value, missing = 'Không rõ' }: { name: string; value?: string; missing?: string }) {
  return <div><dt>{name}</dt><dd className={value === undefined ? 'missing' : ''}>{value ?? missing}</dd></div>;
}

function show<T>(v: T | undefined, text: (v: T) => string) {
  return v === undefined ? undefined : text(v);
}

function EvidenceList({ e }: { e: Evidence }) {
  const none = 'Chưa có lịch sử';
  return (
    <>
      <section>
        <h3>So với thói quen của người gửi</h3>
        <dl>
          <Row name="Người nhận" value={show(e.newRecipient, (v) => (v ? 'Chưa từng chuyển' : 'Đã từng chuyển'))} />
          <Row name={e.timesAverage30d === undefined ? 'Số tiền so với mức trung bình 30 ngày' : 'Số tiền'} missing={none}
            value={show(e.timesAverage30d, (v) => `${v >= 1 ? 'Gấp' : 'Bằng'} ${decimal(v)} lần mức trung bình 30 ngày`)} />
          <Row name="Số dư còn lại sau giao dịch" value={show(e.balanceLeftPercent, (v) => `${decimal(v)}%`)} />
        </dl>
      </section>
      <section>
        <h3>Trong 24 giờ qua</h3>
        <dl>
          <Row name="Số giao dịch trong 1 giờ" value={show(e.txLastHour, count)} />
          <Row name="Tổng tiền đã chuyển" value={show(e.amountLast24h, money)} />
          <Row name="Số người đã nhận tiền từ người gửi" value={show(e.recipients24h, count)} />
          <Row name="Số người đã gửi tới người nhận này" value={show(e.sendersToReceiver24h, count)} />
        </dl>
      </section>
      <section>
        <h3>Tài khoản gửi</h3>
        <dl>
          <Row name="Tuổi tài khoản" value={show(e.accountAgeDays, (v) => `${count(v)} ngày`)} />
          <Row name="Lần nạp tiền gần nhất" missing={none} value={show(e.minutesSinceDeposit, (v) => `${duration(v)} trước`)} />
        </dl>
      </section>
    </>
  );
}

export function CaseDetail({ id, onLabelled, onNext }: {
  id: string;
  onLabelled: (id: string, label: Label) => void;
  onNext: () => void;
}) {
  const [data, setData] = useState<Case | null>(null);
  const [error, setError] = useState<{ text: string; gone: boolean } | null>(null);
  const [opening, setOpening] = useState(false);
  const [editing, setEditing] = useState(false);
  const [saved, setSaved] = useState(0);
  const [taken, setTaken] = useState(false);
  const next = useRef<HTMLButtonElement>(null);
  const alive = useRef(true);
  useEffect(() => {
    alive.current = true;
    return () => { alive.current = false; };
  }, []);

  const load = useCallback(async () => {
    setError(null);
    try {
      const c = await api.case(id);
      if (alive.current) setData(c);
    } catch (e) {
      if (alive.current) setError({ text: messageOf(e), gone: e instanceof ApiError && e.status === 404 });
    }
  }, [id]);
  useEffect(() => { void load(); }, [load]);

  const submit = async (label: Label, note: string) => {
    const correction = !!data?.reveal;
    try {
      const reveal = await api.label(id, label, note, correction);
      onLabelled(id, label);
      if (!alive.current) return;
      setData((d) => d && { ...d, reveal });
      setOpening(!correction);
      setSaved((n) => n + 1);
      setEditing(false);
      setTaken(false);
    } catch (e) {
      if (!(e instanceof ApiError && e.code === 'ALREADY_LABELLED')) throw e;
      // Somebody else was faster: show their label instead of an error.
      const c = await api.case(id);
      const theirs = c.reveal?.labels.at(-1)?.label;
      if (theirs) onLabelled(id, theirs);
      if (!alive.current) return;
      setData(c);
      setTaken(true);
    }
  };

  const labelled = !!data?.reveal;
  useEffect(() => {
    if (saved > 0) next.current?.focus({ preventScroll: true });   // Enter goes on to the next case
  }, [saved]);

  if (error && !data) {
    return error.gone
      ? <div className="load-error"><strong>Hồ sơ này không có trong hàng chờ</strong><p>Có thể giao dịch đã được chấm lại.</p>
          <button type="button" className="btn btn-secondary" onClick={onNext}>Hồ sơ tiếp theo</button></div>
      : <LoadError what="hồ sơ" message={error.text} onRetry={load} />;
  }
  if (!data) return <Skeleton rows={6} />;

  const labels = data.reveal?.labels ?? [];
  const current = labels.at(-1);
  return (
    <article className="case">
      <header>
        <h2>{money(data.amount)}</h2>
        <p>{dateTime(data.createdAt)} · Phí {money(data.fee)} · <span title={data.transactionId}>Mã {data.transactionId.slice(0, 8)}</span></p>
      </header>
      <div className="panel evidence">
        <EvidenceList e={data.evidence} />
        <History detail={data} />
      </div>
      <aside className="panel judgement" aria-label="Nhãn và kết quả của máy">
        {taken && <Notice tone="wait">Hồ sơ này vừa được gán nhãn. Kết quả bên dưới là của nhãn đó.</Notice>}
        {!labelled && <><LabelForm onSubmit={submit} /><Sealed /></>}
        {data.reveal && current && (
          <>
            {editing
              ? <LabelForm current={current.label} onSubmit={submit} onCancel={() => setEditing(false)} />
              : (
                <section className="given">
                  <header><h3>Nhãn đã gán</h3><LabelChip label={current.label} /></header>
                  {current.note && <p>{current.note}</p>}
                  {labels.length > 1 && <p className="hint">Nhãn đầu tiên: <LabelChip label={labels[0].label} /> Phần so sánh dùng nhãn này.</p>}
                </section>
              )}
            <div role="status"><Reveal data={data.reveal} opening={opening} /></div>
            <div className="case-actions">
              <button ref={next} type="button" className="btn btn-primary" onClick={onNext}>Hồ sơ tiếp theo<Icon name="next" size={16} /></button>
              {!editing && <button type="button" className="btn btn-link" onClick={() => setEditing(true)}>Sửa nhãn</button>}
            </div>
          </>
        )}
      </aside>
    </article>
  );
}
