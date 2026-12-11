import { useMemo, useState } from 'react';
import { Alert, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, TextField } from '@mui/material';
import { Activity, ArrowDownToLine, ArrowRight, BarChart3, Boxes, ChartNoAxesCombined, CircleAlert, ClipboardCheck,
  Clock3, FileSpreadsheet, FlaskConical, GitBranch, ListChecks, RotateCcw, Send, Sparkles, Target, UploadCloud, Wallet } from 'lucide-react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Background, BaseEdge, Controls, Handle, MarkerType, MiniMap, Position, ReactFlow, type Edge, type EdgeProps, type Node, type NodeProps } from '@xyflow/react';
import { download, errorText, post, type Comparison, type Graph, type GraphNode, type Kpis, type Metric, type Model,
  type Page, type Problem, type Role, type Row, type Session, type Suggestion } from './api';
import { date, Empty, Feedback, Header, labels, num, Pager, Panel, SearchBox, Status, Table, units, useGet, useList, valueOf, type Column } from './ui';

const sessionColumns: Column<Session>[] = [
  { title: 'Сеанс', value: row => <Link className="table-main mono" to={'/analyses/' + row.id}><span className="table-icon"><FileSpreadsheet size={16}/></span> #{row.id}</Link> },
  { title: 'Набор данных', value: row => <><strong>{row.file_name}</strong><small className="table-note">{row.process_name}</small></> },
  { title: 'Дата запуска', sort: 'created_at', value: row => date(row.created_at) },
  { title: 'Статус', sort: 'status', value: row => <Status code={row.status}/> },
  { title: 'Открыть', value: row => <Link aria-label={'Открыть сеанс ' + row.id} to={'/analyses/' + row.id}><ArrowRight size={17}/></Link> },
];
const kpiCards = [
  { code: 'orders', title: 'Обработано заказов', icon: Boxes, style: 'cyan', desc: 'В наблюдаемых маршрутах' },
  { code: 'avg_time', title: 'Среднее время заказа', icon: Clock3, style: 'blue', desc: 'От первой до последней операции' },
  { code: 'avg_cost', title: 'Средняя стоимость', icon: Wallet, style: 'violet', desc: 'В расчёте на заказ' },
  { code: 'rework_rate', title: 'Повторная обработка', icon: RotateCcw, style: 'amber', desc: 'Доля заказов с повторами' },
];
function MetricCards({ metrics }: { metrics?: Metric[] }) {
  return <div className="kpi-grid">{kpiCards.map(({ code, title, icon: Icon, style, desc }) => {
    const row = metrics?.find(value => value.metric_code === code);
    return <section className="kpi-card" key={code}><div className="kpi-label">{title}<span className={'feature-icon ' + style}><Icon size={18}/></span></div>
      <div className="kpi-value">{num(row?.metric_value, code === 'avg_cost' ? 2 : 1)}
        {row?.metric_value != null && <span>{units[row.unit] ?? row.unit}</span>}</div><p>{desc}</p></section>;
  })}</div>;
}

function DynamicTable({ rows, fields }: { rows: Row[]; fields: [string, string, boolean?][] }) {
  return <Table<Row> items={rows} keyOf={row => rows.indexOf(row)}
    columns={fields.map(([title, field, numeric]) => ({ title, numeric,
      value: row => numeric ? num(row[field], 2) : valueOf(row[field]) }))}/>;
}

function OperationsChart({ data }: { data: Row[] }) {
  const values = data.slice(0, 7).map(row => ({ name: valueOf(row.name), minutes: Number(row.avg_duration) }));
  if (!values.length) return <Empty title="Нет результатов по операциям" detail="Диаграмма появится после расчёта AS-IS."/>;
  return <div className="chart" aria-label="График длительности операций">
    <ResponsiveContainer width="100%" height="100%">
      <BarChart data={values} layout="vertical" margin={{ left: 3, right: 24, top: 3, bottom: 3 }}>
        <CartesianGrid stroke="var(--line)" strokeDasharray="3 5" horizontal={false}/>
        <XAxis type="number" unit=" мин" tick={{ fill: 'var(--muted)', fontSize: 11 }} axisLine={false} tickLine={false}/>
        <YAxis type="category" dataKey="name" width={133} tick={{ fill: 'var(--text)', fontSize: 11 }} axisLine={false} tickLine={false}/>
        <Tooltip cursor={{ fill: 'var(--hover)' }} contentStyle={{ background: 'var(--panel)', borderColor: 'var(--line)', borderRadius: 10 }}
          labelStyle={{ color: 'var(--text)' }} formatter={value => [num(value) + ' мин', 'Средняя длительность']}/>
        <Bar dataKey="minutes" fill="var(--accent)" radius={[0, 5, 5, 0]} barSize={13}/>
      </BarChart>
    </ResponsiveContainer>
  </div>;
}

function ProblemSummary({ problems }: { problems?: Problem[] }) {
  if (!problems?.length) return <Empty title="Узкие места не отображаются" detail={problems ? 'Пороговые значения не превышены.' : 'Запустите анализ, чтобы найти отклонения.'}/>;
  return <div className="problem-summary">{problems.slice(0, 4).map(problem => <div key={problem.id}>
    <span className={'feature-icon ' + (problem.severity === 'HIGH' ? 'red' : 'amber')}><CircleAlert size={17}/></span>
    <div><strong>{problem.activity_name || problem.resource_name}</strong><small>{labels[problem.problem_type]}</small></div>
    <Status code={problem.severity}/>
  </div>)}</div>;
}

export function Dashboard({ role, demo }: { role: Role; demo: boolean }) {
  const navigate = useNavigate();
  const recent = useGet<Page<Session>>('/analyses?size=5');
  const latest = useGet<Page<Session>>('/analyses?status=COMPLETED&size=30');
  const [selected, setSelected] = useState('');
  const id = Number(selected || latest.data?.items[0]?.id || 0);
  const kpi = useGet<Kpis>(id ? '/analyses/' + id + '/kpi' : null);
  const problems = useGet<Problem[]>(id ? '/analyses/' + id + '/bottlenecks' : null);
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState('');
  async function demoStart() {
    setBusy(true); setFailure('');
    try {
      const dataset = await post<{ id: number }>('/datasets/demo');
      const session = await post<Session>('/analyses', { dataset_id: dataset.id });
      navigate('/analyses/' + session.id);
    } catch (e) { setFailure(errorText(e)); }
    finally { setBusy(false); }
  }
  return <>
    <Header title="Обзор логистики" subtitle="Показатели склада, отклонения и последние сеансы анализа"
      action={role === 'ANALYST' && <Button component={Link} to="/datasets/import" variant="contained" startIcon={<UploadCloud size={18}/>}>Импорт CSV</Button>}/>
    <Feedback loading={busy || (latest.loading && !latest.data)} error={failure || kpi.error || problems.error || latest.error}/>
    {latest.data && !id && <section className="overview-banner">
      <div className="banner-content"><span className="feature-icon"><GitBranch size={21}/></span>
        <h2>Постройте фактическую модель процесса</h2>
        <p>Начните с журнала событий склада. LogiMind восстановит маршруты и рассчитает время, стоимость и повторную обработку заказов.</p>
        <div className="action-row">{role === 'ANALYST' ? <>
          {demo && <Button variant="contained" disabled={busy} startIcon={<FlaskConical size={17}/>} onClick={() => void demoStart()}>{busy ? 'Выполняется анализ…' : 'Начать с демоданных'}</Button>}
          <Button component={Link} variant={demo ? 'outlined' : 'contained'} to="/datasets">Открыть наборы данных</Button>
        </> : <Button component={Link} variant="outlined" to="/analyses">Перейти к сеансам</Button>}</div>
      </div>
      <div className="banner-map" aria-hidden="true"><div className="diagram-row"><span><DatabaseIcon/></span><i/><span><GitBranch size={25}/></span><i/><span><Target size={25}/></span></div></div>
    </section>}
    {!!id && <div className="overview-selector">
      <div><span className="signal"/><strong>Фактические показатели</strong>
        {latest.data?.items.find(s => s.id === id)?.source_type === 'DEMO' && <span className="source source-demo">Синтетические данные</span>}</div>
      <TextField select size="small" label="Сеанс анализа" value={id} onChange={event => setSelected(event.target.value)}>
        {latest.data?.items.map(session => <MenuItem value={session.id} key={session.id}>#{session.id} · {session.file_name}</MenuItem>)}
      </TextField>
    </div>}
    <MetricCards metrics={kpi.data?.items}/>
    <div className="dashboard-row">
      <Panel title="Длительность операций" detail="Среднее активное время по операциям"
        action={<span className="feature-icon blue"><BarChart3 size={18}/></span>}><OperationsChart data={kpi.data?.sql.durations ?? []}/></Panel>
      <Panel title="Узкие места" detail="Отклонения от нормативов" action={!!id &&
        <Button size="small" component={Link} to={'/analyses/' + id + '?tab=problems'} endIcon={<ArrowRight size={14}/>}>Все</Button>}>
        <ProblemSummary problems={problems.data}/>
      </Panel>
    </div>
    <Panel title="Последние сеансы" action={<Button component={Link} to="/analyses" endIcon={<ArrowRight size={15}/>}>История анализов</Button>}>
      <Feedback loading={recent.loading} error={recent.error}/>
      {recent.data && <Table items={recent.data.items} columns={sessionColumns} keyOf={row => row.id} empty="Сеансы ещё не запускались"/>}
    </Panel>
  </>;
}

function DatabaseIcon() { return <FileSpreadsheet size={25}/>; }

export function Sessions({ role }: { role: Role }) {
  const [status, setStatus] = useState('');
  const list = useList<Session>('/analyses', { status });
  return <>
    <Header title="Сеансы анализа" subtitle="История фактических моделей и сценариев" action={role === 'ANALYST' &&
      <Button component={Link} to="/datasets" variant="contained" startIcon={<ChartNoAxesCombined size={17}/>}>Выбрать набор данных</Button>}/>
    <Panel title="История сеансов" action={<div className="filters"><SearchBox value={list.q} onChange={list.setQ}/>
      <TextField select size="small" label="Статус" value={status} onChange={event => { setStatus(event.target.value); list.setPage(0); }}>
        {['', 'COMPLETED', 'RUNNING', 'PENDING', 'FAILED'].map(value => <MenuItem key={value} value={value}>{labels[value] || 'Все статусы'}</MenuItem>)}
      </TextField></div>}>
      <Feedback loading={list.loading} error={list.error}/>{list.data && <>
        <Table items={list.data.items} columns={sessionColumns} keyOf={row => row.id} sort={list.sort} onSort={list.setSort}/>
        <Pager data={list.data} onPage={list.setPage}/>
      </>}
    </Panel>
  </>;
}

const problemColumns: Column<Problem>[] = [
  { title: 'Операция / ресурс', value: row => <><strong>{row.activity_name || row.resource_name}</strong><small className="table-note mono">{row.activity || row.resource}</small></> },
  { title: 'Проблема', value: row => <span title={row.description}>{labels[row.problem_type]}</span> },
  { title: 'Факт', numeric: true, value: row => num(row.actual_value, 2) },
  { title: 'Порог', numeric: true, value: row => num(row.threshold_value, 2) },
  { title: 'Частота', numeric: true, value: row => num(row.frequency * 100) + ' %' },
  { title: 'Отклонение D', numeric: true, value: row => num(row.deviation, 3) },
  { title: 'Критичность', value: row => <span title={'Индекс S = ' + num(row.score, 3)}><Status code={row.severity}/> {num(row.score, 2)}</span> },
];
const modelColumns: Column<Model>[] = [
  { title: 'Модель', value: row => <Link className="table-main" to={'/models/' + row.id}><span className="table-icon"><GitBranch size={16}/></span>
    {labels[row.model_type]} · v{row.version}</Link> },
  { title: 'Статус', sort: 'status', value: row => <Status code={row.status}/> },
  { title: 'Дата создания', sort: 'created_at', value: row => date(row.created_at) },
  { title: 'Открыть', value: row => <Link aria-label={'Открыть модель ' + row.id} to={'/models/' + row.id}><ArrowRight size={17}/></Link> },
];

const workspaceTabs = [
  ['actual', 'Граф AS-IS', GitBranch], ['kpi', 'Показатели', Activity], ['problems', 'Узкие места', CircleAlert],
  ['recommendations', 'Рекомендации', ListChecks], ['scenario', 'Оптимизация', Sparkles], ['models', 'Версии моделей', LayersIcon],
] as const;
function LayersIcon({ size }: { size: number }) { return <Boxes size={size}/>; }

export function Workspace({ role }: { role: Role }) {
  const id = Number(useParams().id);
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const session = useGet<Session>('/analyses/' + id);
  const complete = session.data?.status === 'COMPLETED';
  const kpi = useGet<Kpis>(complete ? '/analyses/' + id + '/kpi' : null);
  const problems = useGet<Problem[]>(complete ? '/analyses/' + id + '/bottlenecks' : null);
  const recommendations = useGet<Suggestion[]>(complete ? '/analyses/' + id + '/recommendations' : null);
  const models = useGet<Model[]>(complete ? '/analyses/' + id + '/models' : null);
  const graph = useGet<Graph>(kpi.data ? '/models/' + kpi.data.model_id + '/graph' : null);
  const tab = params.get('tab') || 'actual';
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState('');
  return <>
    <Header title={'Анализ №' + id} back="/analyses" subtitle={session.data?.process_name}
      action={session.data && <Status code={session.data.status}/>}/>
    {session.data && <div className="meta"><span className="source">{session.data.file_name}</span>
      {session.data.source_type === 'DEMO' && <span className="source source-demo">Синтетические данные</span>}
      <span>{date(session.data.created_at)} · {session.data.author}</span></div>}
    <Feedback loading={session.loading || busy} error={session.error || failure || session.data?.error_message}/>
    {session.data && !complete && <Panel>
      <Empty title={session.data.status === 'FAILED' ? 'Анализ завершился с ошибкой' : 'Анализ ещё выполняется'}
        action={session.data.status === 'FAILED' && role === 'ANALYST' ?
          <Button variant="contained" disabled={busy} onClick={async () => {
            setBusy(true); setFailure('');
            try { await post('/analyses/' + id + '/retry'); session.refresh(); }
            catch (e) { setFailure(errorText(e)); } finally { setBusy(false); }
          }}>Повторить анализ</Button> : <Button onClick={session.refresh}>Обновить статус</Button>}/>
    </Panel>}
    {complete && <>
      <div className="tabbar workspace-tabs" aria-label="Разделы анализа">{workspaceTabs.filter(([key]) => key !== 'scenario' || role === 'ANALYST')
        .map(([key, label, Icon]) => <button key={key} className={tab === key ? 'active' : ''} onClick={() => setParams({ tab: key })}><Icon size={16}/> {label}</button>)}</div>
      <Feedback loading={
        (tab === 'actual' && (kpi.loading || graph.loading)) || (tab === 'kpi' && kpi.loading) ||
        (tab === 'problems' && problems.loading) || (['recommendations','scenario'].includes(tab) && recommendations.loading) ||
        (tab === 'models' && models.loading)
      } error={kpi.error || graph.error || problems.error || recommendations.error || models.error}/>
      {tab === 'actual' && graph.data && <GraphPanel graph={graph.data} title="Фактическая модель AS-IS"/>}
      {tab === 'kpi' && kpi.data && <KpiPanel data={kpi.data} graph={graph.data}/>}
      {tab === 'problems' && problems.data && <Panel title="Узкие места" detail="Критичность рассчитана по нормативам операций и порогам сеанса">
        <Table items={problems.data} columns={problemColumns} keyOf={row => row.id} empty="Отклонения не обнаружены"/>
        {!!problems.data.length && <details className="details"><summary>Объяснения отклонений</summary><ul>
          {problems.data.map(row => <li key={row.id}><b>{row.activity_name || row.resource_name}</b> · {row.description}</li>)}</ul></details>}
      </Panel>}
      {tab === 'recommendations' && recommendations.data && <Suggestions suggestions={recommendations.data}/>}
      {tab === 'scenario' && role === 'ANALYST' && recommendations.data && <Scenario key={id} id={id} suggestions={recommendations.data}
        onModel={model => navigate('/models/' + model.id)}/>}
      {tab === 'models' && models.data && <Panel title="Версии моделей">
        <Table items={models.data} columns={modelColumns} keyOf={row => row.id}/>
      </Panel>}
    </>}
  </>;
}

function KpiPanel({ data, graph }: { data: Kpis; graph?: Graph }) {
  const [detail, setDetail] = useState('variants');
  const actual = data.sql;
  const activityNames = new Map(graph?.nodes.map(row => [row.code, row.label]));
  return <>
    <MetricCards metrics={data.items}/>
    <div className="two-col">
      <Panel title="Показатели AS-IS"><Table items={data.items} keyOf={row => row.metric_code} columns={[
        { title: 'Показатель', value: row => labels[row.metric_code] || row.metric_code },
        { title: 'Значение', numeric: true, value: row => row.metric_value === null ? 'Недоступно' : num(row.metric_value, 2) + ' ' + units[row.unit] },
      ]}/></Panel>
      <Panel title="Средняя длительность операций"><OperationsChart data={actual.durations}/>
        <p className="inset muted small">Суммарная стоимость: {num(actual.costs.total_cost, 2)} · Средняя стоимость заказа: {num(actual.costs.avg_cost, 2)}</p>
      </Panel>
    </div>
    <Panel title="Детализация" action={<TextField select size="small" label="Срез" value={detail} onChange={event => setDetail(event.target.value)}>
      {[['variants','Варианты маршрута'],['longest','Самые длинные заказы'],['waiting','Ожидание'],['repeats','Повторы'],['utilization','Загрузка']].map(([value,label]) =>
        <MenuItem key={value} value={value}>{label}</MenuItem>)}</TextField>}>
      {detail === 'variants' && <Table items={data.statistics.variants.slice(0, 30)} keyOf={row => row.activities.join('|')} columns={[
        { title: 'Маршрут', value: row => row.activities.map(code => activityNames.get(code) ?? code).join(' → ') },
        { title: 'Частота', numeric: true, value: row => num(row.frequency, 2) },
      ]}/>}
      {detail === 'longest' && <DynamicTable rows={actual.longest} fields={[['Заказ','order_id'],['Длительность, мин','duration',true]]}/>}
      {detail === 'waiting' && <DynamicTable rows={actual.waiting} fields={[['Операция','activity'],['Ожидание, мин','avg_waiting',true],['Переходы','transitions',true]]}/>}
      {detail === 'repeats' && <DynamicTable rows={actual.repeats} fields={[['Операция','activity'],['Заказы с повтором','orders',true],['Повторные события','repeated_events',true]]}/>}
      {detail === 'utilization' && (actual.utilization.length ? <DynamicTable rows={actual.utilization}
        fields={[['Ресурс','resource'],['Доступно, мин','available_min',true],['Занято, мин','busy_min',true],['Загрузка, %','utilization',true]]}/> :
        <Empty title="Загрузка недоступна" detail="Для этого набора не загружены смены ресурсов."/>)}
    </Panel>
  </>;
}

function Suggestions({ suggestions }: { suggestions: Suggestion[] }) {
  return <Panel title="Рекомендации" detail="Экспертные правила, применимые к найденным отклонениям">
    <Table items={suggestions} keyOf={row => row.id} empty="Подходящих рекомендаций нет" columns={[
      { title: 'Рекомендация', value: row => <><strong>{row.description.split('. ')[0]}</strong><small className="table-note">{row.description.split('. ').slice(1).join('. ')}</small></> },
      { title: 'Операция / ресурс', value: row => row.activity_name || row.resource_name },
      { title: 'Ожидаемый эффект', numeric: true, value: row => num(row.expected_effect * 100) + ' %' },
      { title: 'Стоимость внедрения', numeric: true, value: row => num(row.implementation_cost, 2) },
      { title: 'Приоритет', numeric: true, value: row => num(row.priority, 3) },
    ]}/>
  </Panel>;
}

function Scenario({ id, suggestions, onModel }: { id: number; suggestions: Suggestion[]; onModel: (model: Model) => void }) {
  const [budget, setBudget] = useState('800');
  const [settings, setSettings] = useState<Record<number, { enabled?: boolean; effect?: string; cost?: string }>>({});
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState('');
  function set(key: number, patch: (typeof settings)[number]) { setSettings(old => ({ ...old, [key]: { ...old[key], ...patch } })); }
  async function optimize() {
    setBusy(true); setFailure('');
    try {
      const model = await post<Model>('/analyses/' + id + '/optimize', { budget: Number(budget),
        recommendations: Object.entries(settings).map(([row, value]) => ({
          id: Number(row), enabled: value.enabled ?? true,
          ...(value.effect === undefined ? {} : { effect: Math.round(Number(value.effect) * 10000) / 1000000 }),
          ...(value.cost === undefined ? {} : { cost: Number(value.cost) }),
        })) });
      onModel(model);
    } catch (e) { setFailure(errorText(e)); }
    finally { setBusy(false); }
  }
  return <Panel title="Конструктор сценария TO-BE" detail="Система оценит совместимые наборы из 12 приоритетных рекомендаций">
    <Feedback loading={busy} error={failure}/>
    <form className="form-stack" onSubmit={event => { event.preventDefault(); void optimize(); }}>
      <div className="inset"><TextField label="Бюджет внедрения" required value={budget} type="number" disabled={busy}
        onChange={event => setBudget(event.target.value)} slotProps={{ htmlInput: { min: 0, step: 0.01 } }}/></div>
      <Table items={suggestions} keyOf={row => row.id} empty="Можно сохранить оценку исходного сценария без изменений" columns={[
        { title: 'Включить', value: row => <Checkbox checked={settings[row.id]?.enabled ?? true} disabled={busy}
          onChange={event => set(row.id, { enabled: event.target.checked })} slotProps={{ input: { 'aria-label': 'Включить рекомендацию ' + row.id } }}/> },
        { title: 'Рекомендация', value: row => <><strong>{row.description.split('. ')[0]}</strong><small className="table-note">{row.activity_name || row.resource_name}</small></> },
        { title: 'Эффект, %', value: row => <TextField size="small" type="number" required disabled={busy || settings[row.id]?.enabled === false}
          value={settings[row.id]?.effect ?? Number((row.expected_effect * 100).toFixed(4))} onChange={event => set(row.id, { effect: event.target.value })}
          slotProps={{ htmlInput: { min: 0, max: 100, step: 0.01, 'aria-label': 'Эффект рекомендации ' + row.id } }}/> },
        { title: 'Стоимость', value: row => <TextField size="small" type="number" required disabled={busy || settings[row.id]?.enabled === false}
          value={settings[row.id]?.cost ?? row.implementation_cost} onChange={event => set(row.id, { cost: event.target.value })}
          slotProps={{ htmlInput: { min: 0, step: 0.0001, 'aria-label': 'Стоимость рекомендации ' + row.id } }}/> },
      ]}/>
      <div className="action-row inset"><div className="spacer"/>
        <Button type="submit" variant="contained" disabled={busy} startIcon={<Sparkles size={17}/>}>Рассчитать TO-BE</Button></div>
    </form>
  </Panel>;
}

type FlowNode = Node<{ item: GraphNode }, 'activity'>;
function ActivityNode({ data }: NodeProps<FlowNode>) {
  const row = data.item;
  return <div className={'flow-node ' + (row.bottleneck ? 'flow-bottleneck ' : '') + (row.node_type !== 'ACTIVITY' ? 'flow-terminal' : '')}>
    {row.node_type !== 'START' && <Handle type="target" position={Position.Left}/>}
    <strong>{row.label}</strong><small>{num(row.frequency, 2)} {row.node_type === 'ACTIVITY' ? 'соб. · ' + num(row.avg_duration, 2) + ' мин' : 'зак.'}</small>
    {row.node_type !== 'END' && <Handle type="source" position={Position.Right}/>}
  </div>;
}
const nodeTypes = { activity: ActivityNode };

function RepeatEdge({ id, sourceX, sourceY, targetX, targetY, markerEnd, label, style }: EdgeProps) {
  const peak = sourceY - 54;
  const path = `M ${sourceX} ${sourceY} C ${sourceX + 45} ${peak}, ${targetX - 45} ${peak}, ${targetX} ${targetY}`;
  return <BaseEdge id={id} path={path} markerEnd={markerEnd} style={style} label={label}
    labelX={(sourceX + targetX) / 2} labelY={peak + 13} labelStyle={{ fill: '#a8bbd0' }}
    labelBgStyle={{ fill: '#1b2940' }} labelBgPadding={[4,3]}/>;
}
const edgeTypes = { self: RepeatEdge };

function GraphPanel({ graph, title }: { graph: Graph; title: string }) {
  const [picked, setPicked] = useState<GraphNode>();
  const layout = useMemo(() => {
    const levels = new Map([['@start', 0]]);
    const queue = ['@start'];
    const outgoing = new Map<string, Graph['transitions']>();
    for (const edge of graph.transitions) {
      if (!outgoing.has(edge.source)) outgoing.set(edge.source, []);
      outgoing.get(edge.source)!.push(edge);
    }
    for (const code of queue) for (const edge of outgoing.get(code) ?? []) if (!levels.has(edge.target)) {
      levels.set(edge.target, levels.get(code)! + 1);
      queue.push(edge.target);
    }
    levels.set('@end', 1 + Math.max(0, ...[...levels].filter(([code]) => code !== '@end').map(([,level]) => level)));
    const width = new Map<number, number>();
    const nodes: FlowNode[] = graph.nodes.map(item => {
      const level = levels.get(item.code) ?? 0;
      const row = width.get(level) ?? 0;
      width.set(level, row + 1);
      return { id: item.code, data: { item }, type: 'activity', position: { x: level * 235, y: row * 128 } };
    });
    const edges: Edge[] = graph.transitions.map(edge => ({
      id: String(edge.id), source: edge.source, target: edge.target,
      type: edge.source === edge.target ? 'self' : 'default',
      label: num(edge.frequency, 2) + ' · ' + num(edge.avg_waiting, 1) + ' мин',
      style: { stroke: 'var(--flow-edge)', strokeWidth: 1.7 },
      markerEnd: { type: MarkerType.ArrowClosed, color: '#69a3b4', width: 14, height: 14 },
      labelStyle: { fill: '#a8bbd0', fontSize: 11 },
      labelBgStyle: { fill: '#1b2940' }, labelBgPadding: [4, 3],
    }));
    return { nodes, edges };
  }, [graph]);
  return <Panel title={title} detail="Частота и среднее ожидание показаны на переходах" className="graph-panel"
    action={<span className="source">Directly-Follows Graph</span>}>
    <div className="graph-canvas">
      <ReactFlow key={graph.model.id} defaultNodes={layout.nodes} defaultEdges={layout.edges} nodeTypes={nodeTypes} edgeTypes={edgeTypes} fitView
        fitViewOptions={{ padding: 0.2, maxZoom: 1 }} minZoom={0.1} maxZoom={2} nodesConnectable={false}
        onNodeClick={(_, node) => setPicked(node.data.item)} onPaneClick={() => setPicked(undefined)}
        colorMode={document.documentElement.dataset.theme === 'light' ? 'light' : 'dark'}>
        <Background gap={20} size={1}/><Controls showInteractive={false}/><MiniMap<FlowNode> pannable zoomable nodeColor={node => node.data.item.bottleneck ? '#ef7a91' : '#3dabb5'}/>
      </ReactFlow>
    </div>
    <div className="graph-caption"><span><i/> Операция</span><span className="danger"><i/> Узкое место</span>
      {picked && <b>{picked.label} · частота {num(picked.frequency, 2)} · стоимость {num(picked.avg_cost, 2)}</b>}</div>
    <details className="details"><summary>Таблица переходов</summary>
      <Table items={graph.transitions} keyOf={edge => edge.id} columns={[
        { title: 'Из', value: edge => graph.nodes.find(row => row.code === edge.source)?.label || edge.source },
        { title: 'В', value: edge => graph.nodes.find(row => row.code === edge.target)?.label || edge.target },
        { title: 'Частота', numeric: true, value: edge => num(edge.frequency, 2) },
        { title: 'Ожидание, мин', numeric: true, value: edge => num(edge.avg_waiting, 2) },
      ]}/></details>
  </Panel>;
}

function ExportButtons({ id, error }: { id: number; error: (message: string) => void }) {
  const [busy, setBusy] = useState(false);
  async function save(ext: 'pdf' | 'csv') {
    setBusy(true); error('');
    try { await download('/reports/' + id + '/' + ext, 'logimind-model-' + id + '.' + ext); }
    catch (e) { error(errorText(e)); } finally { setBusy(false); }
  }
  return <div className="action-row">
    <Button size="small" variant="outlined" disabled={busy} onClick={() => void save('pdf')} startIcon={<ArrowDownToLine size={15}/>}>PDF</Button>
    <Button size="small" variant="outlined" disabled={busy} onClick={() => void save('csv')}>CSV</Button>
  </div>;
}

export function ModelList({ kind }: { kind: 'models' | 'reviews' | 'reports' }) {
  const [status, setStatus] = useState(kind === 'reviews' ? 'SUBMITTED' : '');
  const [error, setError] = useState('');
  const list = useList<Model>('/models', { status });
  const title = { models: 'Модели процессов', reviews: 'Согласование моделей', reports: 'Аналитические отчёты' }[kind];
  const columns = [modelColumns[0], { title: 'Набор данных', value: (row: Model) => <><strong>{row.file_name}</strong><small className="table-note">{row.process_name}</small></> },
    modelColumns[1], modelColumns[2], kind === 'reports' ?
      { title: 'Экспорт', value: (row: Model) => <ExportButtons id={row.id} error={setError}/> } : modelColumns[3]];
  return <>
    <Header title={title} subtitle={kind === 'reports' ? 'PDF и CSV на основе сохранённых результатов' : 'История фактических и прогнозных версий'}/>
    <Panel title="Сохранённые модели" action={<div className="filters"><SearchBox value={list.q} onChange={list.setQ}/>
      <TextField select label="Статус" size="small" value={status} onChange={event => { setStatus(event.target.value); list.setPage(0); }}>
        {['', 'OBSERVED', 'DRAFT', 'SUBMITTED', 'APPROVED', 'REJECTED'].map(value => <MenuItem key={value} value={value}>{labels[value] || 'Все статусы'}</MenuItem>)}
      </TextField></div>}>
      <Feedback loading={list.loading} error={error || list.error}/>
      {list.data && <><Table items={list.data.items} columns={columns} keyOf={row => row.id} sort={list.sort} onSort={list.setSort}/>
        <Pager data={list.data} onPage={list.setPage}/></>}
    </Panel>
  </>;
}

export function ModelPage({ role }: { role: Role }) {
  const id = Number(useParams().id);
  const graph = useGet<Graph>('/models/' + id + '/graph');
  const model = graph.data?.model;
  const [params, setParams] = useSearchParams();
  const [failure, setFailure] = useState('');
  const [success, setSuccess] = useState('');
  const [busy, setBusy] = useState(false);
  const [review, setReview] = useState<'' | 'APPROVED' | 'REJECTED' | 'SUBMITTED'>('');
  const [comment, setComment] = useState('');
  const compare = useGet<Comparison>(model?.parent_model_id ? '/models/compare?asIs=' + model.parent_model_id + '&toBe=' + id : null);
  const tab = params.get('tab') || 'graph';
  async function change() {
    setBusy(true); setFailure(''); setSuccess('');
    try {
      if (review === 'SUBMITTED') await post('/models/' + id + '/submit');
      else await post('/models/' + id + '/review', { decision: review, comment });
      setSuccess(review === 'SUBMITTED' ? 'Модель отправлена на согласование.' : 'Решение сохранено.');
      setReview(''); setComment(''); graph.refresh(); compare.refresh();
    } catch (e) { setFailure(errorText(e)); }
    finally { setBusy(false); }
  }
  return <>
    <Header title={model ? 'Модель ' + labels[model.model_type] + ' · версия ' + model.version : 'Модель процесса'}
      back={model ? '/analyses/' + model.analysis_id + '?tab=models' : '/models'}
      subtitle={model ? 'Сеанс №' + model.analysis_id + ' · ' + date(model.created_at) : undefined}
      action={model && <><Status code={model.status}/><ExportButtons id={id} error={setFailure}/></>}/>
    <Feedback loading={graph.loading || busy} error={failure || graph.error || compare.error} success={success}/>
    {model && <>
      {model.model_type === 'TO_BE' && <Alert severity="info" className="forecast-note">Показатели TO-BE — прогноз при заданных допущениях. Эффект проверяется после внедрения.</Alert>}
      <div className="tabbar workspace-tabs">{[['graph','Граф процесса'],['summary','Показатели и маршруты'],
        ...(model.parent_model_id ? [['compare','Сравнение AS-IS и TO-BE'],['review','Согласование']] : [])].map(([key,label]) =>
        <button key={key} className={tab === key ? 'active' : ''} onClick={() => setParams({ tab: key })}>{label}</button>)}</div>
      {tab === 'graph' && graph.data && <GraphPanel graph={graph.data} title={'Граф ' + labels[model.model_type]}/>}
      {tab === 'summary' && graph.data && <div className="two-col">
        <Panel title="Показатели модели"><Table items={graph.data.kpi} keyOf={row => row.metric_code} columns={[
          { title: 'Показатель', value: row => labels[row.metric_code] },
          { title: 'Значение', numeric: true, value: row => row.metric_value === null ? 'Недоступно' : num(row.metric_value, 2) + ' ' + units[row.unit] },
        ]}/></Panel>
        <Panel title="Варианты маршрутов"><Table items={model.forecast.variants.slice(0, 30)} keyOf={row => row.activities.join('|')} columns={[
          { title: 'Маршрут', value: row => row.activities.join(' → ') }, { title: 'Частота', numeric: true, value: row => num(row.frequency, 2) },
        ]}/></Panel>
      </div>}
      {tab === 'compare' && <><Feedback loading={compare.loading}/>{compare.data && <Compare data={compare.data}/>}</>}
      {tab === 'review' && <Panel title="Согласование версии" action={<div className="action-row">
        {role === 'ANALYST' && model.status === 'DRAFT' && <Button variant="contained" startIcon={<Send size={16}/>} onClick={() => setReview('SUBMITTED')}>Отправить на согласование</Button>}
        {role === 'MANAGER' && model.status === 'SUBMITTED' && <>
          <Button variant="outlined" color="error" onClick={() => setReview('REJECTED')}>Отклонить</Button>
          <Button variant="contained" startIcon={<ClipboardCheck size={17}/>} onClick={() => setReview('APPROVED')}>Утвердить</Button>
        </>}</div>}>
        <Table items={model.reviews} keyOf={row => row.reviewed_at} empty="Решений по этой версии пока нет" columns={[
          { title: 'Руководитель', value: row => row.reviewer }, { title: 'Решение', value: row => <Status code={row.decision}/> },
          { title: 'Комментарий', value: row => row.comment }, { title: 'Дата', value: row => date(row.reviewed_at) },
        ]}/>
      </Panel>}
    </>}
    <Dialog open={!!review} onClose={() => !busy && setReview('')} fullWidth maxWidth="sm">
      <form onSubmit={event => { event.preventDefault(); void change(); }}>
        <DialogTitle>{review === 'SUBMITTED' ? 'Отправить версию на согласование?' : review === 'APPROVED' ? 'Утвердить версию?' : 'Отклонить версию?'}</DialogTitle>
        <DialogContent><div className="dialog-fields"><Feedback error={failure} loading={busy}/>
          {review !== 'SUBMITTED' && <TextField fullWidth required multiline minRows={3} label="Комментарий" value={comment}
            onChange={event => setComment(event.target.value)} slotProps={{ htmlInput: { maxLength: 2000 } }}/>}
        </div></DialogContent>
        <DialogActions><Button disabled={busy} onClick={() => setReview('')}>Отмена</Button>
          <Button type="submit" variant="contained" disabled={busy || (review !== 'SUBMITTED' && !comment.trim())}>Подтвердить</Button></DialogActions>
      </form>
    </Dialog>
  </>;
}

function Compare({ data }: { data: Comparison }) {
  const forecast = data.to_be.forecast.optimization;
  return <>
    <div className="mini-grid">{[['Стоимость внедрения', forecast?.implementation_cost], ['Бюджет', forecast?.budget],
      ['Целевая функция', forecast?.objective]].map(([label, amount]) => <Panel key={label} className="mini"><Target size={17}/><span>{label}</span><strong>{num(amount, 4)}</strong></Panel>)}</div>
    <Panel title="Сравнение показателей" detail={'Проверено допустимых сценариев: ' + num(forecast?.evaluated_scenarios, 0)}>
      <Table items={data.items} keyOf={row => row.metric_code} columns={[
        { title: 'Показатель', value: row => labels[row.metric_code] + (units[row.unit] ? ' · ' + units[row.unit] : '') },
        { title: 'AS-IS', numeric: true, value: row => num(row.as_is, 2) }, { title: 'TO-BE', numeric: true, value: row => num(row.to_be, 2) },
        { title: 'Изменение', numeric: true, value: row => num(row.absolute_change, 2) },
        { title: 'Изменение, %', numeric: true, value: row => num(row.relative_change, 2) },
        { title: 'Эффект, %', numeric: true, value: row => <span className={(row.improvement ?? 0) > 0 ? 'positive' : ''}>{num(row.improvement, 2)}</span> },
      ]}/>
    </Panel>
    <Panel title="Применённые рекомендации"><Table items={data.applied} keyOf={row => row.id} empty="Выбран исходный сценарий без изменений" columns={[
      { title: 'Рекомендация', value: row => <><strong>{row.description.split('. ')[0]}</strong><small className="table-note">{row.activity_name || row.resource_name}</small></> },
      { title: 'Эффект, %', numeric: true, value: row => num(row.applied_effect * 100) },
      { title: 'Стоимость', numeric: true, value: row => num(row.implementation_cost, 2) },
    ]}/>
    <details className="details"><summary>Допущения прогнозирования</summary><ul>
      {forecast?.assumptions.map(item => <li key={item}>{item}</li>)}</ul></details></Panel>
  </>;
}
