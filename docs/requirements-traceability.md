# Трассировка функциональных требований

Исходники Java находятся в [backend/src/main/java/ru/logimind](../backend/src/main/java/ru/logimind), аналитика — в [main.py](../analytics-service/main.py). Имена эндпоинтов ниже приведены относительно `/api/v1`. UI-сценарий описан в [workflow.spec.ts](../frontend/tests/workflow.spec.ts), проверки Java — в [тестах backend](../backend/src/test/java/ru/logimind), вычисления — в [test_analytics.py](../analytics-service/tests/test_analytics.py).

| FR | Реализация и вход | Покрытие |
| --- | --- | --- |
| 01 | `Security.java`, `POST /auth/login`, `GET /auth/me` | JUnit и Playwright |
| 02 | Spring Security и `@PreAuthorize` на контроллерах | JUnit и Playwright |
| 03 | `CatalogApi`, `/users` | JUnit проверяет доступ, Playwright показывает список администратора |
| 04 | `CatalogApi`, `/processes`, `/activities`, `/resources` | Справочники используются при импорте и сквозном тесте |
| 05 | `Store.page/order/search`, списки CSV, сеансов, моделей, справочников | Списки используются в Playwright |
| 06 | `DatasetApi`, `POST /datasets/import`, `ImportPage` | JUnit и Playwright |
| 07 | `ImportService`, `POST /datasets/preview` | JUnit и Playwright |
| 08 | `prepare`, `route_samples`, `POST /analyze` | Pytest и Playwright |
| 09 | `summarize`, `GET /models/{id}/graph` | Pytest и Playwright |
| 10 | `prepare`, `AnalyticalSql.dataset`, `GET /analyses/{id}/kpi` | Pytest и сквозное измерение |
| 11 | `summarize`, `utilization`, API KPI | Pytest, Playwright и SQL-сверка |
| 12 | `problems`, `GET /analyses/{id}/bottlenecks` | Pytest и Playwright |
| 13 | `prepare`, `problems`, `AnalyticalSql.dataset` | Pytest и SQL-срезы в API анализа |
| 14 | `analyze`, `GET /analyses/{id}/recommendations`, `/optimization-rules` | Pytest и Playwright |
| 15 | `optimize`, `POST /analyses/{id}/optimize` | Pytest, JUnit, Playwright |
| 16 | `optimize`, `route_samples`, `summarize` | Pytest и сквозное измерение |
| 17 | `AnalyticalSql.comparison`, `GET /models/compare` | Playwright и сквозное измерение |
| 18 | `AnalysisService`, `GET /analyses/{id}/models` | JUnit |
| 19 | `AnalysisApi`, `POST /models/{id}/submit`, `POST /models/{id}/review` | JUnit и Playwright |
| 20 | `ReportApi`, `/reports/{modelId}` | Playwright |
| 21 | `ReportApi`, `GET /reports/{modelId}/pdf` и `/csv` | Playwright проверяет загрузки и содержимое |
| 22 | `Store.audit`, `GET /audit` | JUnit проверяет доступ, сценарий генерирует записи |
