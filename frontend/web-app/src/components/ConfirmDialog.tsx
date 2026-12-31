import { useEffect, useRef, type ReactNode } from 'react';

/** Native dialog: it keeps the focus inside, closes with Escape and gives the focus back. */
export function ConfirmDialog({ title, children, yes, no, onYes, onClose }: {
  title: string; children: ReactNode; yes: string; no: string; onYes: () => void; onClose: () => void;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => { if (!ref.current?.open) ref.current?.showModal(); }, []);
  return (
    <dialog ref={ref} className="dialog" aria-labelledby="dialog-title" onClose={onClose} onClick={(e) => { if (e.target === e.currentTarget) e.currentTarget.close(); }}>
      <div>
        <h2 id="dialog-title">{title}</h2>
        <p>{children}</p>
        <div className="actions">
          <button type="button" className="btn btn-secondary" autoFocus onClick={() => ref.current?.close()}>{no}</button>
          <button type="button" className="btn btn-danger" onClick={() => { onYes(); ref.current?.close(); }}>{yes}</button>
        </div>
      </div>
    </dialog>
  );
}
