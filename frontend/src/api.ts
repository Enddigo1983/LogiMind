import axios from 'axios';

export type Role = 'ADMIN' | 'ANALYST' | 'MANAGER';
export type User = { id: number; username: string; full_name: string; role: Role; email: string };
export type Row = { id?: number; [key: string]: unknown };
export type Page<T> = { items: T[]; total: number; page: number; size: number };
export type Dataset = {
  id: number; process_id: number; process_name: string; file_name: string; uploaded_at: string;
  source_type: 'DEMO' | 'CSV'; orders: number; events: number; shifts: number;
};
export type Session = {
  id: number; dataset_id: number; process_name: string; source_type: 'DEMO' | 'CSV'; file_name: string;
  status: 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED'; created_at: string; error_message?: string; orders: number;
  parameters: { rework_threshold: number; utilization_threshold: number }; author: string;
};
export type Metric = { metric_code: string; metric_value: number | null; unit: string };
export type Variant = { activities: string[]; frequency: number };
export type Usage = { resource: string; utilization: number; busy_min: number; available_min: number };
export type Statistics = {
  variants: Variant[]; resources: Usage[]; observation_days: number;
  optimization?: {
    budget: number; implementation_cost: number; objective: number;
    evaluated_scenarios: number; assumptions: string[];
  };
};
export type Kpis = {
  model_id: number; items: Metric[]; statistics: Statistics;
  sql: { durations: Row[]; costs: Row; longest: Row[]; waiting: Row[]; repeats: Row[]; utilization: Row[] };
};
export type Problem = {
  id: number; problem_type: string; activity?: string; activity_name?: string; resource?: string; resource_name?: string;
  actual_value: number; threshold_value: number; deviation: number; frequency: number; score: number;
  severity: 'LOW' | 'MEDIUM' | 'HIGH'; description: string;
};
export type Suggestion = {
  id: number; activity_name?: string; resource_name?: string; expected_effect: number; implementation_cost: number;
  priority: number; description: string; problem_type: string;
};
export type Model = {
  id: number; analysis_id: number; parent_model_id: number | null; model_type: 'AS_IS' | 'TO_BE';
  version: number; status: string; created_at: string; forecast: Statistics;
  reviews: { reviewer: string; decision: string; reviewed_at: string; comment: string }[];
  process_name?: string; file_name?: string;
};
export type GraphNode = {
  id: number; code: string; label: string; node_type: 'START' | 'END' | 'ACTIVITY'; frequency: number;
  avg_duration: number; avg_cost: number; bottleneck: boolean;
};
export type Graph = {
  model: Model; kpi: Metric[]; nodes: GraphNode[];
  transitions: { id: number; source: string; target: string; frequency: number; avg_waiting: number }[];
};
export type Comparison = {
  as_is: Model; to_be: Model;
  items: { metric_code: string; unit: string; as_is: number | null; to_be: number | null;
    absolute_change: number | null; relative_change: number | null; improvement: number | null }[];
  applied: { id: number; activity_name?: string; resource_name?: string; description: string;
    applied_effect: number; implementation_cost: number }[];
};
export type Preview = { valid: boolean; rows: number; sample: Row[]; errors: { line: number; message: string }[]; error_count: number };

export const api = axios.create({ baseURL: '/api/v1', timeout: 85000 });
api.interceptors.request.use(config => {
  const token = sessionStorage.getItem('logimind-token');
  if (token) config.headers.Authorization = 'Bearer ' + token;
  return config;
});
api.interceptors.response.use(undefined, (error: unknown) => {
  if (axios.isAxiosError(error) && error.response?.status === 401 && !error.config?.url?.endsWith('/auth/login')) {
    sessionStorage.removeItem('logimind-token');
    window.dispatchEvent(new Event('logimind-logout'));
  }
  return Promise.reject(error);
});
export const get = <T>(url: string, signal?: AbortSignal) => api.get<T>(url, { signal }).then(res => res.data);
export const post = <T>(url: string, data?: unknown) => api.post<T>(url, data).then(res => res.data);

export function errorText(error: unknown) {
  if (axios.isAxiosError(error)) {
    const data = error.response?.data;
    if (typeof data?.message === 'string') return data.message;
    if (typeof data?.detail === 'string') return data.detail;
    if (Array.isArray(data?.errors)) return data.errors.map((row: Preview['errors'][number]) => 'Строка ' + row.line + ' — ' + row.message).join('\n');
    if (error.response?.status === 403) return 'У вашей роли нет прав на это действие.';
    if (error.response?.status === 401) return 'Проверьте логин и пароль.';
    if (error.response?.status === 413) return 'Файл превышает допустимый размер.';
    if (error.response?.status === 409) return 'Данные уже изменились. Обновите страницу и повторите действие.';
    return error.code === 'ECONNABORTED' ? 'Истекло время ожидания. Проверьте историю сеансов.' : 'Сервис не ответил на запрос.';
  }
  return error instanceof Error ? error.message : 'Операцию не удалось выполнить.';
}

export async function download(path: string, filename: string) {
  const { data } = await api.get<Blob>(path, { responseType: 'blob' });
  const url = URL.createObjectURL(data);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
