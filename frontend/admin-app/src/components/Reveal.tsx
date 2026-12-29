import type { Reveal as RevealData, Side } from '../types';
import { GROUP, ending, modelLabel, reason, score } from '../utils/format';
import { Icon, LevelMeter, VerdictChip } from './ui';

function SideBlock({ title, side, opening }: { title: string; side: Side; opening: boolean }) {
  return (
    <section className="side">
      <header><h3 title={side.name}>{title}</h3><VerdictChip verdict={side.verdict} /></header>
      <div className="side-score"><LevelMeter level={side.level} /><span>Điểm {score(side.score)}</span></div>
      <ul>{side.reasons.map((r) => <li key={r}>{reason(r)}</li>)}</ul>
      {opening && <div className="cover" aria-hidden="true" />}
    </section>
  );
}

/** `opening`: the case was labelled just now, so the covers slide away once. */
export function Reveal({ data, opening }: { data: RevealData; opening: boolean }) {
  return (
    <div className={opening ? 'reveal reveal-opening' : 'reveal'}>
      <SideBlock title="Bộ luật" side={data.rules} opening={opening} />
      <SideBlock title={modelLabel(data.model.name)} side={data.model} opening={opening} />
      <section className="outcome">
        <h3>{GROUP[data.group]}</h3>
        <p>{ending(data.status, data.stepUp)}</p>
      </section>
    </div>
  );
}

export function Sealed() {
  return (
    <section className="sealed">
      <h3><Icon name="hidden" />Kết quả của máy đang được giấu</h3>
      <p>Để câu trả lời của máy không ảnh hưởng tới bạn. Kết quả mở ra tại đây ngay sau khi gán.</p>
      <h4>Bộ luật</h4><div className="hatch" />
      <h4>Mô hình</h4><div className="hatch" />
    </section>
  );
}
