import { useEffect, useRef } from 'react';
import type { CaseItem } from '../types';
import { day, money, time } from '../utils/format';
import { LabelChip } from './ui';

/** Newest first, with a line for each day. */
export function CaseList({ items, selected, onSelect }: { items: CaseItem[]; selected: string | null; onSelect: (id: string) => void }) {
  const current = useRef<HTMLButtonElement>(null);
  useEffect(() => { current.current?.scrollIntoView({ block: 'nearest' }); }, [selected]);

  const days: [string, CaseItem[]][] = [];
  for (const item of items) {
    const name = day(item.createdAt);
    if (days.at(-1)?.[0] !== name) days.push([name, []]);
    days.at(-1)![1].push(item);
  }
  return (
    <>
      {days.map(([name, list]) => (
        <section key={name}>
          <h2 className="day">{name}</h2>
          <ul>
            {list.map((c) => {
              const active = c.transactionId === selected;
              return (
                <li key={c.transactionId}>
                  <button type="button" ref={active ? current : undefined} aria-current={active || undefined} onClick={() => onSelect(c.transactionId)}>
                    <strong>{money(c.amount)}</strong>
                    <time dateTime={c.createdAt}>{time(c.createdAt)}</time>
                    <span>{c.newRecipient === undefined ? 'Không rõ người nhận' : c.newRecipient ? 'Người nhận mới' : 'Người nhận quen'}</span>
                    {c.label && <LabelChip label={c.label} />}
                  </button>
                </li>
              );
            })}
          </ul>
        </section>
      ))}
    </>
  );
}
