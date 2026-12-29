import { useCallback, useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { CaseDetail } from '../components/CaseDetail';
import { CaseList } from '../components/CaseList';
import { useSummary } from '../components/Shell';
import { Empty, Icon, LoadError, Select, Skeleton } from '../components/ui';
import { usePolling } from '../hooks/usePolling';
import { api } from '../services/api';
import type { CaseItem, Group, Label, Level } from '../types';
import { GROUP_FILTER, LABEL, LEVEL, count, modelLabel } from '../utils/format';

const LABELS: [Label | '', string][] = [['', 'Mọi nhãn'], ...(Object.entries(LABEL) as [Label, string][])];
const GROUPS: [Group | '', string][] = [['', 'Mọi nhóm'], ...(Object.entries(GROUP_FILTER) as [Group, string][])];

/** The address keeps tab, filters and open case: ?tab=labelled&label=&group=&rules=&model=&version=&case= */
export function QueuePage() {
  const [params, setParams] = useSearchParams();
  const labelledTab = params.get('tab') === 'labelled';
  const selected = params.get('case');
  const rules = params.get('rules') as Level | null;
  const model = params.get('model') as Level | null;
  const version = params.get('version');
  const { summary, reloadSummary } = useSummary();

  const query = useMemo(() => {
    const q = new URLSearchParams({ state: labelledTab ? 'labelled' : 'open' });
    if (labelledTab) {
      for (const name of ['label', 'group', 'rules', 'model', 'version']) {
        const v = params.get(name);
        if (v) q.set(name, v);
      }
    }
    return q.toString();
  }, [params, labelledTab]);

  const [pages, setPages] = useState({ query, n: 1 });
  const wanted = pages.query === query ? pages.n : 1;
  const load = useCallback(async () => {
    const loaded = await Promise.all(Array.from({ length: wanted }, (_, p) => api.cases(`${query}&page=${p}`)));
    // A case that arrives between two pages can be on both.
    const items = new Map(loaded.flatMap((p) => p.items).map((c) => [c.transactionId, c]));
    return { query, items: [...items.values()], total: loaded[0].total };
  }, [query, wanted]);
  const { data, error, reload } = usePolling(load, 5000);
  const list = data?.query === query ? data : null;

  /** Cases labelled during this visit: out of the queue, even while the list on screen is a few seconds old. */
  const [done, setDone] = useState<ReadonlyMap<string, Label>>(new Map());
  /** The open case as last seen in the list, so that it stays when the queue drops it. */
  const [kept, setKept] = useState<CaseItem | null>(null);
  useEffect(() => {
    const seen = list?.items.find((c) => c.transactionId === selected);
    if (seen) setKept(seen);
  }, [list, selected]);

  const waiting = useMemo(() => list?.items.filter((c) => labelledTab || !done.has(c.transactionId)) ?? [], [list, labelledTab, done]);
  const shown = useMemo(() => {
    if (!kept || kept.transactionId !== selected || waiting.some((c) => c.transactionId === selected)) return waiting;
    const item = { ...kept, label: done.get(kept.transactionId) ?? kept.label };
    const at = waiting.findIndex((c) => c.createdAt < item.createdAt);
    return at < 0 ? [...waiting, item] : [...waiting.slice(0, at), item, ...waiting.slice(at)];
  }, [kept, selected, waiting, done]);

  const open = useCallback((id: string | null) => {
    setParams((p) => {
      const q = new URLSearchParams(p);
      if (id) q.set('case', id); else q.delete('case');
      return q;
    }, { replace: true });
  }, [setParams]);

  // Something is always open; written to the address, so a newer case at the top never replaces the one being read.
  const first = waiting[0]?.transactionId;
  useEffect(() => { if (!selected && first) open(first); }, [selected, first, open]);

  const filter = (name: string, value: string) => {
    const q = new URLSearchParams(params);
    if (value) q.set(name, value); else q.delete(name);
    q.delete('case');
    setParams(q, { replace: true });
  };
  const switchTab = (labelled: boolean) => setParams(labelled ? { tab: 'labelled' } : {});

  const labelled = (id: string, label: Label) => {
    setDone((d) => new Map(d).set(id, label));
    reloadSummary();
    void reload();
  };
  const next = () => {
    if (labelledTab) return switchTab(false);
    const others = waiting.filter((c) => c.transactionId !== selected);
    const older = kept && others.find((c) => c.createdAt < kept.createdAt);
    open((older || others[0])?.transactionId ?? null);
  };

  const filtered = ['label', 'group', 'rules', 'model'].some((n) => params.get(n));
  const more = list && list.total > list.items.length;
  return (
    <main className="queue">
      <section className="queue-list" aria-label="Danh sách hồ sơ">
        <header>
          <h1>Hàng chờ gán nhãn</h1>
          <div className="tabs">
            <button type="button" aria-pressed={!labelledTab} onClick={() => switchTab(false)}>Chưa gán {summary && <span>{count(summary.openCases)}</span>}</button>
            <button type="button" aria-pressed={labelledTab} onClick={() => switchTab(true)}>Đã gán {summary && <span>{count(summary.labelledCases)}</span>}</button>
          </div>
        </header>
        <div className="queue-scroll">
          {labelledTab && (
            <div className="filters">
              <Select label="Lọc theo nhãn" value={(params.get('label') ?? '') as Label | ''} options={LABELS} onChange={(v) => filter('label', v)} />
              <Select label="Lọc theo nhóm" value={(params.get('group') ?? '') as Group | ''} options={GROUPS} onChange={(v) => filter('group', v)} />
              {rules && model && (
                <button type="button" className="btn btn-secondary btn-filter" onClick={() => switchTab(true)}
                  aria-label={`Bỏ lọc: bộ luật ${LEVEL[rules]}, mô hình ${LEVEL[model]}`}>
                  <span>Bộ luật {LEVEL[rules]}, {version ? modelLabel(version).toLowerCase() : 'mô hình'} {LEVEL[model]}</span><Icon name="cross" size={14} />
                </button>
              )}
            </div>
          )}
          {error && <LoadError what="danh sách" message={error} stale={!!list} onRetry={reload} />}
          {!list && !error && <Skeleton rows={8} />}
          <CaseList items={shown} selected={selected} onSelect={open} />
          {list && shown.length === 0 && labelledTab && (
            <p className="list-empty">{filtered ? 'Không có hồ sơ nào khớp bộ lọc.' : 'Chưa có hồ sơ nào được gán nhãn.'}</p>
          )}
          {more && <button type="button" className="btn btn-link btn-more" onClick={() => setPages({ query, n: wanted + 1 })}>Xem thêm hồ sơ cũ hơn</button>}
        </div>
      </section>
      <section className="queue-detail" key={selected ?? 'none'} aria-label="Hồ sơ đang mở">
        {selected
          ? <CaseDetail id={selected} onLabelled={labelled} onNext={next} />
          : list && !first && !labelledTab && <Empty title="Đã gán hết">Hồ sơ mới tự hiện ở đây khi có giao dịch đáng xem.</Empty>}
      </section>
    </main>
  );
}
