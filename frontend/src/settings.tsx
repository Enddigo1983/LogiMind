import { useState } from 'react';
import { Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, MenuItem, TextField } from '@mui/material';
import { ArrowRight, Pencil, Plus, Trash2 } from 'lucide-react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { api, errorText, post, type Role, type Row } from './api';
import { date, Feedback, Header, labels, num, Pager, Panel, SearchBox, Table, useGet, useList, valueOf, type Column } from './ui';

type Kind = 'processes' | 'activities' | 'resources' | 'users' | 'rules' | 'audit';
type Field = {
  key: string; label: string; type?: 'text' | 'number' | 'password' | 'boolean' | 'select';
  optional?: boolean; values?: string[]; max?: number; fraction?: string; pattern?: string;
};
type Config = { title: string; singular: string; fields: Field[] };
const code = { key: 'code', label: 'Код', max: 40, pattern: '[A-Z][A-Z0-9_]{0,39}' };
const configs: Record<Kind, Config> = {
  processes: { title: 'Логистические процессы', singular: 'Процесс', fields: [
    { key: 'name', label: 'Название', max: 160 }, { key: 'description', label: 'Описание', max: 2000, optional: true },
  ] },
  activities: { title: 'Операции', singular: 'Операция', fields: [
    code, { key: 'name', label: 'Название', max: 160 },
    { key: 'normative_duration', label: 'Норматив длительности, мин', type: 'number', optional: true },
    { key: 'normative_waiting', label: 'Норматив ожидания, мин', type: 'number', optional: true },
    { key: 'normative_cost', label: 'Норматив стоимости', type: 'number', optional: true },
  ] },
  resources: { title: 'Ресурсы', singular: 'Ресурс', fields: [
    code, { key: 'name', label: 'Название', max: 160 }, { key: 'resource_type', label: 'Тип ресурса', max: 80 },
    { key: 'hourly_cost', label: 'Часовая стоимость', type: 'number' },
  ] },
  users: { title: 'Пользователи', singular: 'Пользователь', fields: [
    { key: 'username', label: 'Логин', max: 80, pattern: '[a-zA-Z0-9._\\-]{3,80}' },
    { key: 'password', label: 'Пароль', type: 'password', max: 72 },
    { key: 'full_name', label: 'Имя', max: 160 }, { key: 'email', label: 'Email', max: 160 },
    { key: 'role', label: 'Роль', type: 'select', values: ['ADMIN','ANALYST','MANAGER'] },
    { key: 'enabled', label: 'Активная учётная запись', type: 'boolean' },
  ] },
  rules: { title: 'Экспертные правила', singular: 'Правило', fields: [
    { key: 'name', label: 'Название', max: 180 }, { key: 'description', label: 'Описание', max: 2000 },
    { key: 'problem_type', label: 'Тип проблемы', type: 'select', values: ['DURATION','WAITING','REWORK','COST','UTILIZATION'] },
    { key: 'activity_code', label: 'Код операции', optional: true, max: 40, pattern: code.pattern },
    { key: 'default_effect', label: 'Относительный эффект (0–1)', type: 'number', max: 1, fraction: '0.000001' },
    { key: 'estimated_cost', label: 'Стоимость внедрения', type: 'number' },
    { key: 'enabled', label: 'Правило активно', type: 'boolean' },
  ] },
  audit: { title: 'Журнал действий', singular: 'Действие', fields: [] },
};

function fieldValue(key: string, value: unknown) {
  if (key === 'role' || key === 'problem_type') return labels[String(value)] ?? valueOf(value);
  if (key === 'enabled') return <span className={'source ' + (value ? 'source-demo' : '')}>{value ? 'Активно' : 'Заблокировано'}</span>;
  if (key === 'created_at') return date(value);
  return typeof value === 'number' ? num(value, 4) : valueOf(value);
}

function Editor({ kind, row, endpoint, close, saved }: { kind: Kind; row: Row; endpoint: string; close: () => void; saved: () => void }) {
  const config = configs[kind];
  const [values, setValues] = useState<Record<string, string | boolean>>(() => Object.fromEntries(config.fields.map(field => [
    field.key, field.type === 'boolean' ? Boolean(row[field.key] ?? true) : String(row[field.key] ?? field.values?.[0] ?? ''),
  ])));
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  async function save() {
    setBusy(true); setError('');
    const payload = Object.fromEntries(config.fields.map(field => {
      const value = values[field.key];
      return [field.key, field.type === 'number' ? (value === '' ? null : Number(value)) :
        value === '' && (field.key === 'activity_code' || field.type === 'password') ? null : value];
    }));
    try {
      if (row.id) await api.put(endpoint + '/' + row.id, payload);
      else await post(endpoint, payload);
      saved();
    } catch (e) { setError(errorText(e)); }
    finally { setBusy(false); }
  }
  return <Dialog open onClose={() => !busy && close()} fullWidth maxWidth="sm">
    <form onSubmit={event => { event.preventDefault(); void save(); }}>
      <DialogTitle>{row.id ? 'Редактирование' : 'Новая запись'} · {config.singular}</DialogTitle>
      <DialogContent><div className="form-stack dialog-fields">
        <Feedback loading={busy} error={error}/>
        {config.fields.map(field => field.type === 'boolean' ? <FormControlLabel key={field.key} label={field.label}
          control={<Checkbox checked={Boolean(values[field.key])} onChange={event => setValues(old => ({ ...old, [field.key]: event.target.checked }))}/>}/> :
          <TextField key={field.key} label={field.label} value={values[field.key]} type={field.type === 'number' || field.type === 'password'
            ? field.type : field.key === 'email' ? 'email' : 'text'} autoComplete={field.type === 'password' ? 'new-password' : undefined}
            helperText={field.type === 'password' && row.id ? 'Оставьте пустым, чтобы сохранить текущий пароль' : undefined}
            select={field.type === 'select'} disabled={busy} multiline={field.key === 'description'} minRows={field.key === 'description' ? 3 : undefined}
            required={!field.optional && !(row.id && field.type === 'password')}
            onChange={event => setValues(old => ({ ...old, [field.key]: event.target.value }))}
            slotProps={{ htmlInput: field.type === 'number' ? { min: 0, max: field.max, step: field.fraction ?? '0.0001' } :
              { maxLength: field.max, minLength: field.type === 'password' && values[field.key] ? 10 : undefined, pattern: field.pattern } }}>
            {field.values?.map(value => <MenuItem key={value} value={value}>{labels[value] || value}</MenuItem>)}
          </TextField>)}
      </div></DialogContent>
      <DialogActions><Button disabled={busy} onClick={close}>Отмена</Button><Button disabled={busy} type="submit" variant="contained">Сохранить</Button></DialogActions>
    </form>
  </Dialog>;
}

function Directory({ kind, endpoint, editable }: { kind: Kind; endpoint: string; editable: boolean }) {
  const list = useList<Row>(endpoint);
  const config = configs[kind];
  const [editing, setEditing] = useState<Row | null>(null);
  const [confirm, setConfirm] = useState<Row | null>(null);
  const [failure, setFailure] = useState('');
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const removeTitle = kind === 'users' ? 'Заблокировать' : kind === 'rules' ? 'Отключить' : 'Удалить';
  async function remove() {
    if (!confirm?.id) return;
    setBusy(true); setFailure(''); setMessage('');
    try {
      await api.delete(endpoint + '/' + confirm.id);
      setConfirm(null); list.refresh(); setMessage('Изменения сохранены.');
    } catch (error) { setFailure(errorText(error)); }
    finally { setBusy(false); }
  }
  const visible = config.fields.filter(field => field.key !== 'password');
  const columns: Column<Row>[] = kind === 'audit' ? [
    { title: 'Дата', sort: 'created_at', value: row => date(row.created_at) },
    { title: 'Пользователь', value: row => valueOf(row.username) },
    { title: 'Действие', sort: 'action', value: row => <span className="source mono">{valueOf(row.action)}</span> },
    { title: 'Объект', value: row => valueOf(row.entity_type) + ' #' + valueOf(row.entity_id) },
    { title: 'Детали', value: row => valueOf(row.details) },
  ] : visible.map(field => ({
    title: field.label, numeric: field.type === 'number',
    sort: field.key === 'name' || field.key === 'code' || field.key === 'username' || field.key === 'role' || field.key === 'estimated_cost' ? field.key : undefined,
    value: row => field.key === 'name' && kind === 'processes' ? <Link className="table-main" to={'/processes/' + row.id}>
      {valueOf(row.name)} <ArrowRight size={16}/></Link> : fieldValue(field.key, row[field.key]),
  }));
  if (kind === 'processes') columns.push({ title: 'Наборы данных', numeric: true, value: row => num(row.dataset_count, 0) });
  if (editable) columns.push({ title: 'Действия', value: row => <div className="action-row no-wrap">
    <IconButton title="Редактировать" onClick={() => setEditing(row)}><Pencil size={16}/></IconButton>
    <IconButton title={removeTitle} onClick={() => { setConfirm(row); setFailure(''); }}><Trash2 size={16}/></IconButton>
  </div> });
  return <>
    <Panel title={kind === 'processes' ? 'Справочник процессов' : config.title} action={<div className="filters">
      <SearchBox value={list.q} onChange={list.setQ}/>
      {editable && <Button variant="contained" startIcon={<Plus size={17}/>} onClick={() => setEditing({})}>Добавить</Button>}
    </div>}>
      <Feedback loading={list.loading} error={list.error || (!confirm ? failure : '')} success={message}/>
      {list.data && <><Table items={list.data.items} columns={columns} keyOf={row => row.id!} sort={list.sort} onSort={list.setSort}/>
        <Pager data={list.data} onPage={list.setPage}/></>}
    </Panel>
    {editing && <Editor kind={kind} row={editing} endpoint={endpoint} close={() => setEditing(null)}
      saved={() => { setEditing(null); setMessage('Изменения сохранены.'); list.refresh(); }}/>}
    <Dialog open={!!confirm} onClose={() => !busy && setConfirm(null)} fullWidth maxWidth="xs">
      <DialogTitle>{removeTitle} запись?</DialogTitle>
      <DialogContent><Feedback loading={busy} error={failure}/><p>{valueOf(confirm?.name ?? confirm?.username)}</p></DialogContent>
      <DialogActions><Button disabled={busy} onClick={() => setConfirm(null)}>Отмена</Button><Button color="error" variant="contained"
        disabled={busy} onClick={() => void remove()}>{removeTitle}</Button></DialogActions>
    </Dialog>
  </>;
}

export function Processes({ role }: { role: Role }) {
  const { processId } = useParams();
  const process = useGet<Row>(processId ? '/processes/' + processId : null);
  const [params, setParams] = useSearchParams();
  const kind = params.get('tab') === 'resources' ? 'resources' : 'activities';
  if (!processId) return <>
    <Header title="Логистические процессы" subtitle="Управление процессами, нормативами операций и ресурсами"/>
    <Directory endpoint="/processes" kind="processes" editable={role === 'ADMIN'}/>
  </>;
  return <>
    <Header title={process.data ? String(process.data.name) : 'Логистический процесс'} subtitle={process.data ? String(process.data.description) : undefined} back="/processes"/>
    <Feedback loading={process.loading} error={process.error}/>
    {process.data && <>
      <div className="tabbar workspace-tabs">
        <button className={kind === 'activities' ? 'active' : ''} onClick={() => setParams({ tab: 'activities' })}>Операции</button>
        <button className={kind === 'resources' ? 'active' : ''} onClick={() => setParams({ tab: 'resources' })}>Ресурсы</button>
      </div>
      <Directory key={kind + processId} endpoint={'/processes/' + processId + '/' + kind} kind={kind} editable={role === 'ADMIN'}/>
    </>}
  </>;
}

export function Catalog({ kind }: { kind: 'users' | 'rules' | 'audit' }) {
  const subtitle = { users: 'Роли, доступ и блокировка учётных записей', rules: 'Нормативные условия и эффекты рекомендаций',
    audit: 'История авторизаций, импорта, анализа и согласования' }[kind];
  return <><Header title={configs[kind].title} subtitle={subtitle}/>
    <Directory key={kind} kind={kind} endpoint={kind === 'rules' ? '/optimization-rules' : '/' + kind} editable={kind !== 'audit'}/></>;
}
