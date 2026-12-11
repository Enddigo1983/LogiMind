import { useState } from 'react';
import { Alert, Button, Checkbox, FormControlLabel, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, TextField } from '@mui/material';
import { ArrowDownToLine, ArrowRight, Database, FileSpreadsheet, FlaskConical, Play, UploadCloud } from 'lucide-react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { download, errorText, post, type Dataset, type Page, type Preview, type Role, type Row, type Session } from './api';
import { date, Empty, Feedback, Header, num, Pager, Panel, SearchBox, Table, useGet, useList, valueOf, type Column } from './ui';

function Source({ code }: { code: string }) {
  return <span className={'source ' + (code === 'DEMO' ? 'source-demo' : '')}>{code === 'DEMO' ? 'Синтетические' : 'Импорт CSV'}</span>;
}

export function Datasets({ role }: { role: Role }) {
  const processes = useGet<Page<Row>>('/processes?size=200');
  const [process, setProcess] = useState('');
  const list = useList<Dataset>('/datasets', process ? { processId: process } : {});
  const columns: Column<Dataset>[] = [
    { title: 'Набор данных', sort: 'file_name', value: row => <Link className="table-main" to={'/datasets/' + row.id}><FileSpreadsheet size={16}/> {row.file_name}</Link> },
    { title: 'Процесс', value: row => row.process_name },
    { title: 'Источник', value: row => <Source code={row.source_type}/> },
    { title: 'Заказы', numeric: true, value: row => num(row.orders, 0) },
    { title: 'Импортирован', sort: 'uploaded_at', value: row => date(row.uploaded_at) },
    { title: 'Открыть', value: row => <Link aria-label={'Открыть ' + row.file_name} to={'/datasets/' + row.id}><ArrowRight size={17}/></Link> },
  ];
  return <>
    <Header title="Наборы данных" subtitle="Журналы событий и рабочие смены ресурсов" action={role === 'ANALYST' &&
      <Button component={Link} to="/datasets/import" startIcon={<UploadCloud size={18}/>} variant="contained">Импорт CSV</Button>}/>
    <Panel title="Импортированные журналы" action={<div className="filters">
      <SearchBox value={list.q} onChange={list.setQ}/>
      <TextField select size="small" label="Процесс" value={process} onChange={event => { setProcess(event.target.value); list.setPage(0); }}>
        <MenuItem value="">Все процессы</MenuItem>{processes.data?.items.map(p => <MenuItem key={p.id} value={String(p.id)}>{valueOf(p.name)}</MenuItem>)}
      </TextField>
    </div>}>
      <Feedback loading={list.loading} error={list.error || processes.error}/>
      {list.data && <><Table items={list.data.items} columns={columns} keyOf={row => row.id} sort={list.sort} onSort={list.setSort}/>
        <Pager data={list.data} onPage={list.setPage}/></>}
    </Panel>
  </>;
}

const eventColumns: Column<Row>[] = [
  { title: 'Заказ', sort: 'order_id', value: e => <strong className="mono">{valueOf(e.order_id)}</strong> },
  { title: 'Операция', sort: 'activity', value: e => <span className="mono">{valueOf(e.activity)}</span> },
  { title: 'Начало', sort: 'start_time', value: e => date(e.start_time) },
  { title: 'Окончание', value: e => date(e.end_time) },
  { title: 'Ресурс', value: e => <span className="mono">{valueOf(e.resource)}</span> },
  { title: 'Длительность, мин', sort: 'duration', numeric: true, value: e => num(e.duration) },
  { title: 'Стоимость', sort: 'cost', numeric: true, value: e => num(e.cost, 2) },
];
const shiftsColumns: Column<Row>[] = [
  { title: 'Ресурс', value: row => valueOf(row.resource) },
  { title: 'Начало', value: row => date(row.start_time ?? row.start) },
  { title: 'Окончание', value: row => date(row.end_time ?? row.end) },
];

function Dropzone({ label, file, onFile }: { label: string; file: File | null; onFile: (file: File | null) => void }) {
  const [drag, setDrag] = useState(false);
  return <div className={'drop-zone ' + (drag ? 'drag' : '')} onDragOver={event => { event.preventDefault(); setDrag(true); }}
    onDragLeave={() => setDrag(false)} onDrop={event => { event.preventDefault(); setDrag(false); onFile(event.dataTransfer.files[0] ?? null); }}>
    <UploadCloud size={25}/><strong>{file ? file.name : label}</strong><span>{file ? num(file.size / 1024) + ' КБ' : 'Перетащите CSV-файл сюда'}</span>
    <div><Button component="label" size="small">{file ? 'Заменить' : 'Выбрать файл'}
      <input className="sr-only" aria-label={label} type="file" accept=".csv,text/csv" onChange={event => {
        onFile(event.target.files?.[0] ?? null); event.target.value = '';
      }}/></Button>
    {file && <Button size="small" color="inherit" onClick={() => onFile(null)}>Убрать</Button>}</div>
  </div>;
}

function form(process: number, file: File, shifts?: File | null) {
  const data = new FormData();
  data.append('processId', String(process));
  data.append('file', file);
  if (shifts) data.append('shifts', shifts);
  return data;
}

function checkFile(file: File) {
  if (!file.name.toLowerCase().endsWith('.csv')) throw new Error('Выберите файл с расширением .csv');
  if (file.size > 32 * 1024 * 1024) throw new Error('Размер файла превышает 32 МБ');
  if (!file.size) throw new Error('Файл пуст');
}

export function ImportPage({ demo }: { demo: boolean }) {
  const navigate = useNavigate();
  const processes = useGet<Page<Row>>('/processes?size=200');
  const [selected, setSelected] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const [shifts, setShifts] = useState<File | null>(null);
  const [synthetic, setSynthetic] = useState(false);
  const [preview, setPreview] = useState<Preview>();
  const [shiftPreview, setShiftPreview] = useState<Preview>();
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState('');
  const process = Number(selected || processes.data?.items[0]?.id || 0);
  const ready = preview?.valid && (!shifts || shiftPreview?.valid);
  function reset() { setPreview(undefined); setShiftPreview(undefined); setFailure(''); }
  async function check() {
    if (!file) return;
    reset(); setBusy(true);
    try {
      checkFile(file);
      if (shifts) checkFile(shifts);
      const [result, schedule] = await Promise.all([
        post<Preview>('/datasets/preview', form(process, file)),
        shifts ? post<Preview>('/datasets/preview?shifts=true', form(process, shifts)) : Promise.resolve(undefined),
      ]);
      setPreview(result); setShiftPreview(schedule);
    } catch (e) { setFailure(errorText(e)); }
    finally { setBusy(false); }
  }
  async function upload(useDemo = false) {
    setBusy(true); setFailure('');
    try {
      const result = await post<{ id: number }>(useDemo ? '/datasets/demo' : '/datasets/import?synthetic=' + synthetic,
        useDemo || !file ? undefined : form(process, file, shifts));
      navigate('/datasets/' + result.id, { state: { imported: true } });
    } catch (e) { setFailure(errorText(e)); }
    finally { setBusy(false); }
  }
  async function template(schedule: boolean) {
    try { await download('/datasets/template?shifts=' + schedule, schedule ? 'shifts-template.csv' : 'events-template.csv'); }
    catch (e) { setFailure(errorText(e)); }
  }
  const previewColumns: Column<Row>[] = [
    { title: 'Строка', value: row => valueOf(row.line) },
    { title: 'Заказ', value: row => valueOf(row.order) },
    { title: 'Операция', value: row => valueOf(row.activity) },
    ...shiftsColumns,
    { title: 'Стоимость', value: row => num(row.cost, 2) },
  ];
  return <>
    <Header title="Импорт журнала событий" subtitle="Проверьте CSV перед сохранением данных" back="/datasets"/>
    <Feedback loading={busy || processes.loading} error={failure || processes.error}/>
    <Panel title="Параметры импорта">
      {processes.data && !processes.data.items.length ? <Empty title="Нет процессов" detail="Администратор может добавить процесс и заполнить операции и ресурсы."/> :
        <fieldset className="form-stack unstyled" disabled={busy}>
          <TextField select label="Логистический процесс" value={process || ''} onChange={event => { setSelected(event.target.value); reset(); }}>
            {processes.data?.items.map(row => <MenuItem key={row.id} value={row.id}>{valueOf(row.name)}</MenuItem>)}
          </TextField>
          <div className="two-col">
            <Dropzone label="Журнал событий" file={file} onFile={next => { setFile(next); reset(); }}/>
            <Dropzone label="Рабочие смены · необязательно" file={shifts} onFile={next => { setShifts(next); reset(); }}/>
          </div>
          <FormControlLabel label="Синтетические данные" control={<Checkbox checked={synthetic} onChange={event => setSynthetic(event.target.checked)}/>}/>
          <div className="action-row">
            <Button onClick={() => void template(false)} startIcon={<ArrowDownToLine size={16}/>}>Шаблон событий</Button>
            <Button onClick={() => void template(true)} startIcon={<ArrowDownToLine size={16}/>}>Шаблон смен</Button>
            <div className="spacer"/>
            <Button variant="outlined" disabled={!file || !process || busy} onClick={() => void check()}>Проверить CSV</Button>
            <Button variant="contained" disabled={!ready || busy} onClick={() => void upload()}>Импортировать</Button>
          </div>
        </fieldset>}
    </Panel>
    {preview && <Panel title="Предварительный просмотр" detail={'Прочитано событий: ' + num(preview.rows, 0)}>
      {preview.valid ? <Feedback success="Журнал прошёл проверку."/> : <ImportIssues preview={preview}/>}
      <Table items={preview.sample} columns={previewColumns} keyOf={row => valueOf(row.line)}/>
    </Panel>}
    {shiftPreview && <Panel title="Проверка рабочих смен" detail={'Прочитано смен: ' + num(shiftPreview.rows, 0)}>
      {shiftPreview.valid ? <Feedback success="Смены прошли проверку."/> : <ImportIssues preview={shiftPreview}/>}
      <Table items={shiftPreview.sample} columns={shiftsColumns} keyOf={row => valueOf(row.line)}/>
    </Panel>}
    {demo && <Panel title="Демонстрационный набор" detail="100 синтетических заказов со сменами ресурсов" action={
      <Button variant="outlined" startIcon={<FlaskConical size={17}/>} disabled={busy} onClick={() => void upload(true)}>Загрузить демо</Button>}>
      <p className="muted small">Включает очереди перед упаковкой и повторную сборку после контроля качества.</p>
    </Panel>}
  </>;
}

function ImportIssues({ preview }: { preview: Preview }) {
  return <Alert severity="error" className="feedback"><strong>Ошибок: {preview.error_count}</strong><ul className="issues">
    {preview.errors.map((error, i) => <li key={i}>Строка {error.line} — {error.message}</li>)}</ul>
    {preview.errors.length < preview.error_count && <div>Показаны первые {preview.errors.length} ошибок.</div>}
  </Alert>;
}

export function StartAnalysis({ dataset, children = 'Запустить анализ' }: { dataset: number; children?: string }) {
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const [rework, setRework] = useState('10');
  const [utilization, setUtilization] = useState('85');
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState('');
  async function start() {
    setBusy(true); setFailure('');
    try {
      const data = await post<Session>('/analyses', { dataset_id: dataset, rework_threshold: Number(rework), utilization_threshold: Number(utilization) });
      navigate('/analyses/' + data.id);
      setOpen(false);
    } catch (e) { setFailure(errorText(e)); }
    finally { setBusy(false); }
  }
  return <>
    <Button variant="contained" startIcon={<Play size={16}/>} onClick={() => setOpen(true)}>{children}</Button>
    <Dialog open={open} onClose={() => !busy && setOpen(false)} fullWidth maxWidth="xs">
      <form onSubmit={event => { event.preventDefault(); void start(); }}>
        <DialogTitle>Параметры анализа</DialogTitle>
        <DialogContent><div className="form-stack dialog-fields">
          <Feedback loading={busy} error={failure}/>
          {busy && <p className="muted">Восстанавливаем маршруты и рассчитываем показатели. Это может занять до минуты.</p>}
          <TextField required label="Порог повторных операций, %" type="number" value={rework} disabled={busy}
            onChange={event => setRework(event.target.value)} slotProps={{ htmlInput: { min: 0, max: 100, step: 0.1 } }}/>
          <TextField required label="Порог загрузки ресурсов, %" type="number" value={utilization} disabled={busy}
            onChange={event => setUtilization(event.target.value)} slotProps={{ htmlInput: { min: 0, max: 100, step: 0.1 } }}/>
        </div></DialogContent>
        <DialogActions><Button disabled={busy} onClick={() => setOpen(false)}>Отмена</Button>
          <Button type="submit" variant="contained" disabled={busy}>Рассчитать AS-IS</Button></DialogActions>
      </form>
    </Dialog>
  </>;
}

export function DatasetPage({ role }: { role: Role }) {
  const id = Number(useParams().id);
  const data = useGet<Dataset>('/datasets/' + id);
  const [tab, setTab] = useState<'events' | 'shifts'>('events');
  const access = role !== 'MANAGER';
  const events = useList<Row>(access && tab === 'events' ? '/datasets/' + id + '/events' : null);
  const shifts = useList<Row>(access && tab === 'shifts' ? '/datasets/' + id + '/shifts' : null);
  const [file, setFile] = useState<File | null>(null);
  const [message, setMessage] = useState('');
  const [failure, setFailure] = useState('');
  const [busy, setBusy] = useState(false);
  async function upload() {
    if (!file || !data.data) return;
    setBusy(true); setMessage(''); setFailure('');
    try {
      checkFile(file);
      await post('/datasets/' + id + '/shifts', form(data.data.process_id, file));
      setMessage('Рабочие смены сохранены.'); setFile(null); data.refresh(); shifts.refresh();
    } catch (e) { setFailure(errorText(e)); }
    finally { setBusy(false); }
  }
  return <>
    <Header title={data.data?.file_name ?? 'Набор данных'} subtitle={data.data?.process_name} back="/datasets"
      action={role === 'ANALYST' && data.data && <StartAnalysis dataset={id}/>}/>
    <Feedback loading={data.loading} error={data.error}/>
    {data.data && <>
      <div className="mini-grid">{[['Заказы', data.data.orders], ['События', data.data.events], ['Рабочие смены', data.data.shifts]].map(([label, count]) =>
        <Panel key={label} className="mini"><Database size={16}/><span>{label}</span><strong>{num(count, 0)}</strong></Panel>)}</div>
      <div className="meta"><Source code={data.data.source_type}/> Импортирован {date(data.data.uploaded_at)}</div>
      {access && <Panel title="Содержимое набора" action={tab === 'events' && <SearchBox value={events.q} onChange={events.setQ} placeholder="Заказ, операция, ресурс"/>}>
        <div className="tabbar">
          <button className={tab === 'events' ? 'active' : ''} onClick={() => setTab('events')}>События</button>
          <button className={tab === 'shifts' ? 'active' : ''} onClick={() => setTab('shifts')}>Рабочие смены</button>
        </div>
        {tab === 'events' ? <>
          <Feedback loading={events.loading} error={events.error}/>
          {events.data && <><Table items={events.data.items} columns={eventColumns} keyOf={row => row.id!} sort={events.sort} onSort={events.setSort}/>
            <Pager data={events.data} onPage={events.setPage}/></>}
        </> : <>
          <Feedback loading={shifts.loading || busy} error={shifts.error || failure} success={message}/>
          {shifts.data && <><Table items={shifts.data.items} columns={shiftsColumns} keyOf={row => row.id!} empty="Рабочие смены отсутствуют"/>
            <Pager data={shifts.data} onPage={shifts.setPage}/></>}
          {role === 'ANALYST' && <div className="form-stack inset"><Dropzone label="Журнал рабочих смен" file={file} onFile={setFile}/>
            <Button disabled={!file || busy} variant="outlined" onClick={() => void upload()}>Сохранить смены</Button>
          </div>}
        </>}
      </Panel>}
    </>}
  </>;
}
