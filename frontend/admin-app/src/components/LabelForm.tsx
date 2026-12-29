import { useEffect, useRef, useState, type FormEvent } from 'react';
import { messageOf } from '../services/api';
import type { Label } from '../types';
import { LABEL } from '../utils/format';
import { Notice } from './ui';

const CHOICES: Label[] = ['FRAUD', 'NORMAL', 'UNSURE'];
const MAX_NOTE = 500;

/**
 * The choice and the note live here, and the parent keys this form by transaction, so the list refreshing in the
 * background never touches them. Keys 1, 2, 3 choose and Ctrl+Enter submits, unless another field has the focus.
 */
export function LabelForm({ current, onSubmit, onCancel }: {
  /** The label being corrected; missing for a first label. */
  current?: Label;
  onSubmit: (label: Label, note: string) => Promise<void>;
  onCancel?: () => void;
}) {
  const [choice, setChoice] = useState<Label | null>(current ?? null);
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const form = useRef<HTMLFormElement>(null);
  const sending = useRef(false);

  const submit = async (e?: FormEvent) => {
    e?.preventDefault();
    if (!choice || sending.current) return;
    sending.current = true;
    setBusy(true);
    setError(null);
    try {
      await onSubmit(choice, note.trim());
    } catch (err) {
      setError(messageOf(err));
    } finally {
      sending.current = false;
      setBusy(false);
    }
  };

  const latest = useRef(submit);
  latest.current = submit;
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const field = (e.target as Element).closest?.('input, textarea, select');
      const mine = !!field && !!form.current?.contains(field);
      if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
        if (field && !mine) return;
        e.preventDefault();
        if (!e.repeat) void latest.current();
        return;
      }
      if (e.ctrlKey || e.metaKey || e.altKey || sending.current) return;
      if (field && !(mine && (field as HTMLInputElement).type === 'radio')) return;
      const picked = CHOICES[Number(e.key) - 1];
      if (!picked) return;
      setChoice(picked);
      form.current?.querySelector<HTMLInputElement>(`input[value=${picked}]`)?.focus();   // so that Tab goes on to the note
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, []);

  return (
    <form ref={form} className="label-form" onSubmit={submit}>
      <fieldset disabled={busy}>
        <legend>{current ? 'Sửa nhãn' : 'Nhãn của bạn'}</legend>
        {CHOICES.map((c, i) => (
          <label key={c} className="option">
            <input type="radio" name="label" value={c} checked={choice === c} onChange={() => setChoice(c)} />
            <span>{LABEL[c]}</span>
            <kbd>{i + 1}</kbd>
          </label>
        ))}
      </fieldset>
      <label className="note">
        <span>Ghi chú (không bắt buộc)<small>{note.length}/{MAX_NOTE}</small></span>
        <textarea value={note} maxLength={MAX_NOTE} rows={3} onChange={(e) => setNote(e.target.value)} readOnly={busy}
          placeholder={current ? 'Vì sao bạn sửa?' : 'Vì sao bạn chọn nhãn này?'} />
      </label>
      {error && <Notice tone="bad">Chưa gán được: {error}</Notice>}
      {current && <p className="hint">Nhãn đầu tiên vẫn được lưu. Phần so sánh chỉ dùng nhãn đầu tiên.</p>}
      <div className="form-actions">
        <button className="btn btn-primary" disabled={!choice || busy}>
          {busy ? 'Đang gán…' : current ? 'Lưu nhãn mới' : 'Gán nhãn'}
        </button>
        {onCancel && <button type="button" className="btn btn-link" onClick={onCancel} disabled={busy}>Huỷ</button>}
      </div>
      {!current && <p className="hint">Phím 1, 2, 3 để chọn. Ctrl + Enter để gán.</p>}
    </form>
  );
}
