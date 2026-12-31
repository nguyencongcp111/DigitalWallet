import { Link } from 'react-router-dom';
import { Icon, type IconName } from './Icon';

/** Stands in for a form that cannot work yet: what is missing, and the way to it. */
export function NeedFirst({ icon, title, children, to, action, next }: {
  icon: IconName; title: string; children: string; to: string; action: string; next?: string;
}) {
  return (
    <section className="panel need money-single">
      <span className="disc disc-square"><Icon name={icon} size={24} /></span>
      <h2>{title}</h2>
      <p className="muted">{children}</p>
      <div className="actions">
        <Link className="btn btn-primary" to={to} state={next ? { next } : undefined}>{action}</Link>
        <Link className="btn btn-secondary" to="/">Để sau</Link>
      </div>
    </section>
  );
}
