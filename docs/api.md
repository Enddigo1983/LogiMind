# REST API

Java API prefix `/api/v1`. All routes except `/auth/login` and `/auth/config` use `Authorization: Bearer <JWT>`. Login returns token and user profile. Swagger resides at `/swagger-ui.html`, with raw OpenAPI at `/v3/api-docs`.

```json
{"username":"analyst","password":"<локальный пароль>"}
```
```json
{"token":"<JWT>","user":{"id":2,"username":"analyst","full_name":"Алексей Волков","email":"analyst@logimind.example","role":"ANALYST"}}
```

| Routes | Method and contract |
| --- | --- |
| /auth/login, /auth/me, /auth/config | POST credentials; GET user profile; GET public demo flag |
| /users | GET page; POST `username,password,full_name,email,role,enabled` |
| /users/{id} | PUT same DTO with optional password; DELETE blocks account |
| /processes, /processes/{id} | GET, POST, PUT, DELETE. DTO `name,description` |
| /processes/{id}/activities | GET, POST. DTO `code,name,normative_duration,normative_waiting,normative_cost`; PUT and DELETE at `/{key}` |
| /processes/{id}/resources | GET, POST. DTO `code,name,resource_type,hourly_cost`; PUT and DELETE at `/{key}` |
| /datasets, /datasets/{id} | GET page with optional `processId`, or GET details |
| /datasets/preview, /datasets/import | POST multipart `processId,file`; preview accepts `shifts=true` to validate a shift file; import accepts optional `shifts` file and `synthetic=true` |
| /datasets/template, /datasets/demo | GET canonical header via `shifts` selector; POST synthetic example in demo mode |
| /datasets/{id}/events | GET event page. Extra filters `activity` and `resource` |
| /datasets/{id}/shifts | GET shifts page; POST multipart `file` before first analysis |
| /analyses, /analyses/{id} | GET list with `datasetId,status`, GET details; POST start (DTO below) |
| /analyses/{id}/retry | POST repeat failed session |
| /analyses/{id}/kpi | GET `model_id,items,statistics,sql` |
| /analyses/{id}/bottlenecks | GET typed problem list with scope, threshold, frequency, score |
| /analyses/{id}/recommendations | GET ranked suggestion list with expected effect and implementation cost |
| /analyses/{id}/models | GET model versions of a session |
| /analyses/{id}/optimize | POST budget and optional per-recommendation overrides |
| /models, /models/{id}, /models/{id}/graph | GET paginated index, model with review history, or model with nodes/transitions and KPI |
| /models/compare | GET with `asIs` and `toBe` model IDs; returns `as_is,to_be,items,applied` |
| /models/{id}/submit, /models/{id}/review | POST submit; POST `decision,comment` where decision is APPROVED or REJECTED |
| /optimization-rules | GET, POST expert rules `name,description,problem_type,activity_code,default_effect,estimated_cost,enabled`; PUT or DELETE (disable) at `/{id}` |
| /reports/{modelId}/pdf, /reports/{modelId}/csv | GET attachment generated from saved model |
| /audit | GET immutable audit history (admin) |

List parameters `page` (0-based), `size` (1–200), `q` and `sort=field,asc|desc` apply where documented by Swagger. Page response is `{"items":[],"total":0,"page":0,"size":50}`. Sorting is limited by per-endpoint allowlists. CSV errors carry `valid,rows,sample,errors,error_count`, where each error has `line,message`. HTTP 401 covers authentication, 403 role denial, 409 state or integrity conflict, 413 upload too large, and 422 invalid import.

Start AS-IS:
```json
{"dataset_id":1,"rework_threshold":10,"utilization_threshold":85}
```
Optimize:
```json
{"budget":800,"recommendations":[{"id":12,"enabled":true,"effect":0.3,"cost":150}]}
```
A new TO-BE returns `id,analysis_id,parent_model_id,model_type,version,status,created_at,forecast,reviews`. Percent thresholds are 0–100; expected effects and priorities are 0–1. Metrics use `metric_code,metric_value,unit`; missing values are JSON null. Graph transitions reference node codes, including `@start` and `@end`.

## FastAPI contract

Internal `/health` returns `{"status":"ok"}`. `POST /api/v1/analyze` takes the following structure. Times require explicit timezone offsets, sequence numbers start at 1, duration/cost must be nonnegative and events of an order cannot overlap.

```json
{
  "events":[{"order_id":"1","activity":"PICKING","resource":"EMP01","sequence_number":1,
    "start_time":"2026-12-01T09:00:00Z","end_time":"2026-12-01T09:30:00Z","cost":8.2}],
  "activities":[{"code":"PICKING","name":"Сборка","normative_duration":22,"normative_waiting":8,"normative_cost":7}],
  "shifts":[{"resource":"EMP01","start_time":"2026-12-01T08:00:00Z","end_time":"2026-12-01T20:00:00Z"}],
  "parameters":{"rework_threshold":10,"utilization_threshold":85},
  "rules":[{"id":1,"problem_type":"DURATION","activity_code":"PICKING","name":"Маршрутизация",
    "description":"Сократить перемещения","target_metric":"duration","default_effect":0.28,"estimated_cost":180,"enabled":true}]
}
```

Response fields combine the graph and statistics:
```json
{
  "nodes":[{"code":"PICKING","label":"Сборка","node_type":"ACTIVITY","frequency":1,"avg_duration":30,"avg_cost":8.2}],
  "transitions":[{"source":"@start","target":"PICKING","frequency":1,"avg_waiting":0}],
  "kpi":[{"metric_code":"avg_time","metric_value":30,"unit":"min"}],
  "variants":[{"activities":["PICKING"],"frequency":1}],"observation_days":1,
  "resources":[{"resource":"EMP01","available_min":720,"busy_min":30,"utilization":4.1666666667}],
  "bottlenecks":[{"problem_type":"DURATION","activity":"PICKING","resource":null,"actual_value":30,
    "threshold_value":22,"deviation":0.363636,"frequency":1,"score":0.14545,"severity":"LOW","description":"Длительность операции: 30.00 при пороге 22.00"}],
  "recommendations":[{"problem_index":0,"rule_id":1,"expected_effect":0.28,"implementation_cost":180,
    "priority":0.254545,"description":"Маршрутизация. Сократить перемещения","target_metric":"duration"}]
}
```
The response fragment shows one row per collection. A full graph includes terminal nodes, all observed transitions and KPI. Problem indexes reference the ordered `bottlenecks` array. The findings for an operation share a weighted score computed from its available metrics.

`POST /api/v1/optimize` accepts the same event context, a nonnegative `budget` and a list of candidate objects
`{"id":12,"activity":"PICKING","resource":null,"target_metric":"duration","expected_effect":0.3,"implementation_cost":150,"priority":0.85}`.
Resource waiting rules use `resource` and set `activity` to null. The response includes the same graph/statistics and a `forecast` object with budget, implementation cost, objective, evaluated scenario count, candidate IDs and their configured parameters, applied IDs and parameters, and assumptions. FastAPI's generated request schema is available on its internal `/openapi.json`.
