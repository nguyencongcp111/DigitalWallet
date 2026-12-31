import { Link } from 'react-router-dom';
import type { LinkedBankAccount } from '../types';
import { accountLabel, bankLabel } from '../utils/tx';
import { Icon } from './Icon';

/** One radio button drawn as a card. */
export function Choice({ name, checked, onChange, title, note }: { name: string; checked: boolean; onChange: () => void; title: string; note?: string }) {
  return (
    <label className="choice">
      <input type="radio" name={name} checked={checked} onChange={onChange} />
      <span><strong>{title}</strong>{note && <small>{note}</small>}</span>
    </label>
  );
}

export function BankChoice({ accounts, value, onChange }: { accounts: LinkedBankAccount[]; value: string; onChange: (id: string) => void }) {
  return (
    <fieldset className="choices">
      <legend className="field-label">Nạp từ</legend>
      {accounts.map((a) => (
        <Choice key={a.linkedBankAccountId} name="bank" checked={a.linkedBankAccountId === value} onChange={() => onChange(a.linkedBankAccountId)}
          title={bankLabel(a.bankName)} note={`${accountLabel(a.maskedAccountNumber)}${a.isDefault ? ' · Mặc định' : ''}`} />
      ))}
      <Link className="choice" to="/bank-accounts" state={{ next: '/deposit' }}><Icon name="plus" size={18} /><strong>Liên kết thêm</strong></Link>
    </fieldset>
  );
}
