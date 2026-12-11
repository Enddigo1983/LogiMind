import { StrictMode, useEffect, useMemo, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Link, Navigate, NavLink, Outlet, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { Button, CssBaseline, IconButton, TextField, ThemeProvider, createTheme } from '@mui/material';
import { Activity, ArrowRight, Boxes, ChartNoAxesCombined, ChevronRight, ClipboardCheck, Database, Eye, EyeOff,
  FileDown, GitBranch, Layers3, LayoutDashboard, LogOut, Menu, Moon, Network, Package, ScanLine, Settings2, Sun, Users, X } from 'lucide-react';
import { errorText, get, post, type Role, type User } from './api';
import { Feedback, labels } from './ui';
import { Dashboard, Sessions, Workspace, ModelPage, ModelList } from './analysis';
import { Datasets, DatasetPage, ImportPage } from './datasets';
import { Catalog, Processes } from './settings';
import '@xyflow/react/dist/style.css';
import './style.css';

const links: { title: string; items: { label: string; to: string; icon: typeof Users; admin?: boolean }[] }[] = [
  { title: 'Рабочая область', items: [
    { label: 'Обзор', to: '/', icon: LayoutDashboard },
    { label: 'Процессы', to: '/processes', icon: Layers3 },
    { label: 'Данные', to: '/datasets', icon: Database },
    { label: 'Анализы', to: '/analyses', icon: ChartNoAxesCombined },
  ] },
  { title: 'Результаты', items: [
    { label: 'Модели', to: '/models', icon: GitBranch },
    { label: 'Согласование', to: '/reviews', icon: ClipboardCheck },
    { label: 'Отчёты', to: '/reports', icon: FileDown },
  ] },
  { title: 'Администрирование', items: [
    { label: 'Пользователи', to: '/users', icon: Users, admin: true },
    { label: 'Экспертные правила', to: '/rules', icon: Settings2, admin: true },
    { label: 'Журнал действий', to: '/audit', icon: Activity, admin: true },
  ] },
];

function Brand() {
  return <div className="brand"><div className="brand-mark"><Network size={20} strokeWidth={2.25}/></div>
    <div>Logi<span>Mind</span><small>АНАЛИТИКА ПРОЦЕССОВ</small></div></div>;
}

function Login({ onLogin, demo }: { onLogin: (user: User) => void; demo: boolean }) {
  const navigate = useNavigate();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [visible, setVisible] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  async function login(name: string, secret: string) {
    setLoading(true);
    setError('');
    try {
      const session = await post<{ token: string; user: User }>('/auth/login', { username: name, password: secret });
      sessionStorage.setItem('logimind-token', session.token);
      onLogin(session.user);
      navigate('/');
    } catch (e) { setError(errorText(e)); }
    finally { setLoading(false); }
  }
  const demos: { role: Role; name: string; password: string; icon: typeof Users }[] = [
    { role: 'ANALYST', name: 'analyst', password: 'AnalystDemo!2026', icon: ChartNoAxesCombined },
    { role: 'MANAGER', name: 'manager', password: 'ManagerDemo!2026', icon: ClipboardCheck },
    { role: 'ADMIN', name: 'admin', password: 'AdminDemo!2026', icon: Settings2 },
  ];
  return <main className="login">
    <section className="login-visual">
      <Brand/>
      <div className="login-intro">
        <h1>Анализ и оптимизация<br/> складских процессов</h1>
        <p>Загрузите журнал событий, изучите фактические маршруты заказов и оцените эффект изменений до внедрения.</p>
        <div className="login-flow" aria-label="Данные, фактическая модель, целевая модель">
          <div><Database size={26}/><b>Данные</b><span>Журнал событий</span></div><ChevronRight size={19}/>
          <div><GitBranch size={26}/><b>AS-IS</b><span>Фактическая модель</span></div><ChevronRight size={19}/>
          <div><ChartNoAxesCombined size={26}/><b>TO-BE</b><span>Целевая модель</span></div>
        </div>
      </div>
      <span className="login-foot"><Package size={17}/> Склад интернет-магазина</span>
    </section>
    <section className="login-side"><div className="login-card">
      <span className="feature-icon"><ScanLine size={25}/></span>
      <h2>Вход в LogiMind</h2><p>Введите данные учётной записи.</p>
      <Feedback error={error} loading={loading}/>
      <form className="form-stack" onSubmit={event => { event.preventDefault(); void login(username, password); }}>
        <TextField label="Логин" name="username" value={username} required autoComplete="username"
          onChange={event => setUsername(event.target.value)} slotProps={{ htmlInput: { maxLength: 80 } }}/>
        <TextField label="Пароль" name="password" value={password} required autoComplete="current-password"
          type={visible ? 'text' : 'password'} onChange={event => setPassword(event.target.value)}
          slotProps={{ input: { endAdornment: <IconButton title={visible ? 'Скрыть пароль' : 'Показать пароль'} onClick={() => setVisible(x => !x)}>
            {visible ? <EyeOff size={17}/> : <Eye size={17}/>}</IconButton> } }}/>
        <Button type="submit" variant="contained" size="large" disabled={loading} endIcon={<ArrowRight size={18}/>}>Войти</Button>
      </form>
      {demo && <div className="demo-login"><h3>Демонстрационный доступ</h3><div>
        {demos.map(({ role, name, password: secret, icon: Icon }) => <button key={role} disabled={loading}
          onClick={() => void login(name, secret)}><Icon size={16}/>{labels[role]}</button>)}
      </div></div>}
    </div></section>
  </main>;
}

function Layout({ user, logout, mode, toggle }: { user: User; logout: () => void; mode: 'dark' | 'light'; toggle: () => void }) {
  const [open, setOpen] = useState(false);
  const location = useLocation();
  const active = links.flatMap(group => group.items).find(item =>
    item.to === location.pathname || (item.to !== '/' && location.pathname.startsWith(item.to + '/')));
  const initials = user.full_name.split(' ').map(value => value[0]).slice(0, 2).join('');
  return <div className="shell">
    {open && <button className="drawer-backdrop" onClick={() => setOpen(false)} aria-label="Закрыть меню"/>}
    <aside className={'sidebar ' + (open ? 'sidebar-open' : '')}>
      <div className="sidebar-brand"><Link to="/" onClick={() => setOpen(false)}><Brand/></Link>
        <IconButton className="mobile-toggle" onClick={() => setOpen(false)} aria-label="Закрыть меню"><X size={20}/></IconButton></div>
      <nav>{links.map(group => {
        const items = group.items.filter(item => !item.admin || user.role === 'ADMIN');
        return items.length > 0 && <div className="nav-group" key={group.title}><h2>{group.title}</h2>
          {items.map(({ label, to, icon: Icon }) => <NavLink key={to} to={to} end={to === '/'} onClick={() => setOpen(false)}>
            <Icon size={18}/><span>{label}</span></NavLink>)}
        </div>;
      })}</nav>
      <div className="sidebar-footer"><div className="avatar">{initials}</div><div><b>{user.full_name}</b><small>{labels[user.role]}</small></div>
        <IconButton onClick={logout} title="Выйти"><LogOut size={17}/></IconButton></div>
    </aside>
    <div className="shell-main">
      <div className="topbar"><div className="breadcrumbs">
        <IconButton className="mobile-toggle" onClick={() => setOpen(true)} aria-label="Открыть меню"><Menu size={21}/></IconButton>
        <Boxes size={17}/><span>Рабочее пространство</span><ChevronRight size={15}/><strong>{active?.label ?? 'LogiMind'}</strong>
      </div><IconButton aria-label={mode === 'dark' ? 'Светлая тема' : 'Тёмная тема'} onClick={toggle}>
        {mode === 'dark' ? <Sun size={19}/> : <Moon size={19}/>}</IconButton></div>
      <main className="content"><Outlet/></main>
    </div>
  </div>;
}

function App() {
  const [user, setUser] = useState<User | null>(null);
  const [checking, setChecking] = useState(!!sessionStorage.getItem('logimind-token'));
  const [demo, setDemo] = useState(false);
  const [mode, setMode] = useState<'dark' | 'light'>(() => localStorage.getItem('logimind-theme') === 'light' ? 'light' : 'dark');
  const theme = useMemo(() => createTheme({
    palette: { mode, primary: { main: mode === 'dark' ? '#51d6da' : '#007983', contrastText: mode === 'dark' ? '#0c252c' : '#fff' },
      background: { default: mode === 'dark' ? '#101523' : '#eef3f8', paper: mode === 'dark' ? '#171e30' : '#fff' } },
    shape: { borderRadius: 9 },
    typography: { fontFamily: 'Inter, "Segoe UI", Arial, sans-serif', button: { textTransform: 'none', fontWeight: 700 } },
    components: { MuiButton: { defaultProps: { disableElevation: true } } },
  }), [mode]);
  useEffect(() => { document.documentElement.dataset.theme = mode; localStorage.setItem('logimind-theme', mode); }, [mode]);
  useEffect(() => {
    const event = () => { setUser(null); setChecking(false); };
    window.addEventListener('logimind-logout', event);
    if (sessionStorage.getItem('logimind-token')) get<User>('/auth/me').then(setUser).catch(event).finally(() => setChecking(false));
    get<{ demo: boolean }>('/auth/config').then(data => setDemo(data.demo)).catch(() => undefined);
    return () => window.removeEventListener('logimind-logout', event);
  }, []);
  const logout = () => { sessionStorage.removeItem('logimind-token'); setUser(null); };
  return <ThemeProvider theme={theme}><CssBaseline/>
    {checking ? <Feedback loading/> : <Routes>
      <Route path="/login" element={user ? <Navigate to="/" replace/> : <Login onLogin={setUser} demo={demo}/>}/>
      <Route element={user ? <Layout user={user} logout={logout} mode={mode} toggle={() => setMode(mode === 'dark' ? 'light' : 'dark')}/> : <Navigate to="/login" replace/>}>
        {user && <>
          <Route index element={<Dashboard role={user.role} demo={demo}/>}/>
          <Route path="processes" element={<Processes role={user.role}/>}/>
          <Route path="processes/:processId" element={<Processes role={user.role}/>}/>
          <Route path="datasets" element={<Datasets role={user.role}/>}/>
          <Route path="datasets/import" element={user.role === 'ANALYST' ? <ImportPage demo={demo}/> : <Navigate to="/datasets" replace/>}/>
          <Route path="datasets/:id" element={<DatasetPage role={user.role}/>}/>
          <Route path="analyses" element={<Sessions role={user.role}/>}/>
          <Route path="analyses/:id" element={<Workspace role={user.role}/>}/>
          <Route path="models" element={<ModelList kind="models"/>}/>
          <Route path="models/:id" element={<ModelPage role={user.role}/>}/>
          <Route path="reviews" element={<ModelList kind="reviews"/>}/>
          <Route path="reports" element={<ModelList kind="reports"/>}/>
          {user.role === 'ADMIN' && <>
            <Route path="users" element={<Catalog kind="users"/>}/>
            <Route path="rules" element={<Catalog kind="rules"/>}/>
            <Route path="audit" element={<Catalog kind="audit"/>}/>
          </>}
        </>}
        <Route path="*" element={<Navigate to="/" replace/>}/>
      </Route>
    </Routes>}
  </ThemeProvider>;
}

createRoot(document.getElementById('root')!).render(<StrictMode><BrowserRouter><App/></BrowserRouter></StrictMode>);
