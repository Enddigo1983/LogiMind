import { useEffect, useState, type ReactNode } from 'react';
import { Alert, Button, LinearProgress, TextField } from '@mui/material';
import { ArrowDown, ArrowLeft, ArrowRight, ArrowUp, Inbox, Search } from 'lucide-react';
import { Link } from 'react-router-dom';
import { errorText, get, type Page } from './api';

export const labels: Record<string, string> = {
  orders: 'Количество заказов', events: 'События', activities: 'Уникальные операции', avg_time: 'Среднее время заказа',
  median_time: 'Медианное время заказа', p95_time: '95-й процентиль', avg_waiting: 'Ожидание на заказ',
  avg_active: 'Активное время на заказ', avg_cost: 'Стоимость заказа', total_cost: 'Суммарная стоимость',
  rework_rate: 'Повторная обработка', orders_per_day: 'Заказы за день', utilization: 'Загрузка ресурсов',
  DURATION: 'Длительность', WAITING: 'Ожидание', REWORK: 'Повторная обработка', COST: 'Стоимость', UTILIZATION: 'Загрузка',
  PENDING: 'В очереди', RUNNING: 'Выполняется', FAILED: 'Ошибка', COMPLETED: 'Завершён', OBSERVED: 'Фактическая',
  DRAFT: 'Черновик', SUBMITTED: 'На согласовании', APPROVED: 'Утверждена', REJECTED: 'Отклонена',
  HIGH: 'Высокая', MEDIUM: 'Средняя', LOW: 'Низкая', ADMIN: 'Администратор', ANALYST: 'Аналитик', MANAGER: 'Руководитель',
  AS_IS: 'AS-IS', TO_BE: 'TO-BE',
};
export const units: Record<string, string> = { min: 'мин', count: '', 'count/day': 'в день', currency: 'ден. ед.', '%': '%' };
export const num = (value: unknown, digits = 1) => typeof value === 'number' && Number.isFinite(value)
  ? new Intl.NumberFormat('ru-RU', { maximumFractionDigits: digits }).format(value) : '—';
export const date = (value: unknown, time = true) => typeof value === 'string'
  ? new Intl.DateTimeFormat('ru-RU', { dateStyle: 'medium', ...(time ? { timeStyle: 'short' } : {}) }).format(new Date(value)) : '—';
export const valueOf = (value: unknown) => value == null ? '—' : typeof value === 'object' ? JSON.stringify(value) : String(value);

export function useGet<T>(path: string | null): { data?: T; error?: string; loading: boolean; refresh: () => void } {
  const [revision, setRevision] = useState(0);
  const [state, set] = useState<{ path: string | null; data?: T; error?: string; loading: boolean }>({ path, loading: !!path });
  useEffect(() => {
    if (!path) {
      set({ path, loading: false });
      return;
    }
    const controller = new AbortController();
    set(old => ({ path, data: old.path === path ? old.data : undefined, loading: true }));
    get<T>(path, controller.signal).then(data => set({ path, data, loading: false })).catch(error => {
      if (!controller.signal.aborted) set({ path, error: errorText(error), loading: false });
    });
    return () => controller.abort();
  }, [path, revision]);
  return { ...(state.path === path ? state : { loading: !!path }), refresh: () => setRevision(x => x + 1) };
}

export function Header({ title, subtitle, action, back }: { title: string; subtitle?: string; action?: ReactNode; back?: string }) {
  return <header className="page-heading">
    <div>{back && <Link className="back" to={back}><ArrowLeft size={15}/> Назад</Link>}
      <h1>{title}</h1>{subtitle && <p>{subtitle}</p>}</div>
    {action && <div className="page-actions">{action}</div>}
  </header>;
}
export function Panel({ title, detail, action, children, className = '' }: {
  title?: string; detail?: string; action?: ReactNode; children: ReactNode; className?: string;
}) {
  return <section className={'panel ' + className}>
    {(title || action) && <div className="panel-heading"><div>{title && <h2>{title}</h2>}{detail && <p>{detail}</p>}</div>{action}</div>}
    {children}
  </section>;
}
export function Status({ code }: { code: string }) {
  return <span className={'status status-' + code.toLowerCase()}><i/>{labels[code] ?? code}</span>;
}
export function Empty({ title = 'Данных пока нет', detail, action }: { title?: string; detail?: string; action?: ReactNode }) {
  return <div className="empty"><span className="feature-icon"><Inbox size={22}/></span><strong>{title}</strong>
    {detail && <p>{detail}</p>}{action}</div>;
}

export function Feedback({ loading, error, success }: { loading?: boolean; error?: string; success?: string }) {
  return <>{loading && <LinearProgress aria-label="Загрузка" className="progress"/>}
    {error && <Alert severity="error" className="feedback">{error}</Alert>}
    {success && <Alert severity="success" className="feedback">{success}</Alert>}</>;
}

export type Column<T> = { title: string; value: (row: T) => ReactNode; sort?: string; numeric?: boolean };
export function Table<T>({ items, columns, keyOf, sort, onSort, empty }: {
  items: T[]; columns: Column<T>[]; keyOf: (row: T) => string | number;
  sort?: string; onSort?: (sort: string) => void; empty?: string;
}) {
  if (!items.length) return <Empty title={empty ?? 'Записей пока нет'}/>;
  return <div className="table-scroll"><table><thead><tr>{columns.map(col => <th key={col.title} className={col.numeric ? 'numeric' : ''}>
    {col.sort && onSort ? <button className="sort" onClick={() => onSort(col.sort + (sort === col.sort + ',asc' ? ',desc' : ',asc'))}>
      {col.title} {sort?.startsWith(col.sort + ',') && (sort.endsWith('desc') ? <ArrowDown size={13}/> : <ArrowUp size={13}/>)}
    </button> : col.title}</th>)}</tr></thead>
    <tbody>{items.map(row => <tr key={keyOf(row)}>{columns.map(col => <td key={col.title} className={col.numeric ? 'numeric' : ''}>
      {col.value(row)}</td>)}</tr>)}</tbody></table></div>;
}

export function Pager({ data, onPage }: { data: Page<unknown>; onPage: (page: number) => void }) {
  const last = Math.max(0, Math.ceil(data.total / data.size) - 1);
  return <div className="pager"><span>{num(data.total, 0)} записей</span><div>
    <Button size="small" aria-label="Предыдущая страница" disabled={!data.page} onClick={() => onPage(data.page - 1)}><ArrowLeft size={16}/></Button>
    <span>{data.page + 1} / {last + 1}</span>
    <Button size="small" aria-label="Следующая страница" disabled={data.page >= last} onClick={() => onPage(data.page + 1)}><ArrowRight size={16}/></Button>
  </div></div>;
}
export function SearchBox({ value, onChange, placeholder = 'Поиск' }: { value: string; onChange: (q: string) => void; placeholder?: string }) {
  return <TextField size="small" value={value} onChange={event => onChange(event.target.value)} placeholder={placeholder}
    slotProps={{ input: { startAdornment: <Search size={16} className="search-icon"/> }, htmlInput: { 'aria-label': placeholder } }}/>;
}
export function useList<T>(path: string | null, filters: Record<string, string | number> = {}) {
  const [q, setQ] = useState('');
  const [sort, setSort] = useState('');
  const [page, setPage] = useState(0);
  const params = new URLSearchParams(Object.entries({ ...filters, q, sort, page, size: 15 }).map(([key, value]) => [key, String(value)]));
  const result = useGet<Page<T>>(path ? path + '?' + params : null);
  return { ...result, q, sort, setQ: (next: string) => { setQ(next); setPage(0); },
    setSort: (next: string) => { setSort(next); setPage(0); }, setPage };
}
