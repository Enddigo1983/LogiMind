# База данных

Точная схема с типами, индексами и ограничениями находится в [V1__schema.sql](../backend/src/main/resources/db/migration/V1__schema.sql). [V2__knowledge.sql](../backend/src/main/resources/db/migration/V2__knowledge.sql) создаёт роли и экспертные правила. Единицы нормативов длительности и ожидания — минуты. Денежные поля хранятся как `NUMERIC`, времена — `TIMESTAMPTZ`.

| Таблица | Атрибуты и связь |
| --- | --- |
| roles | id, name, description. Уникальное имя роли |
| users | id, role_id → roles, username, password_hash, full_name, email, enabled, created_at. Уникальные логин и email |
| processes | id, name, description, created_by → users, created_at |
| activities | id, process_id → processes, code, name, нормативы duration/waiting/cost. Код уникален внутри процесса |
| resources | id, process_id → processes, code, name, resource_type, hourly_cost. Код уникален внутри процесса |
| resource_shifts | id, resource_id, dataset_id, process_id, start_time, end_time. Смена уникальна для ресурса, набора и интервала |
| datasets | id, process_id → processes, uploaded_by → users, file_name, status, uploaded_at, source_type |
| process_instances | id, dataset_id → datasets, external_order_id. Заказ уникален в наборе |
| event_logs | id, instance_id, dataset_id, process_id, activity_id, resource_id, sequence_number, start_time, end_time, cost. Номер события уникален в заказе |
| analysis_sessions | id, dataset_id → datasets, created_by → users, status, parameters, created_at, completed_at, error_message, statistics |
| process_models | id, analysis_id → analysis_sessions, parent_model_id → process_models, model_type, version, status, created_at, forecast |
| model_nodes | id, model_id → process_models, activity_id → activities, code, label, node_type, frequency, avg_duration, avg_cost |
| model_transitions | id, model_id, source_node_id, target_node_id, frequency, avg_waiting. Оба узла относятся к модели перехода |
| kpi_results | id, model_id → process_models, metric_code, metric_value, unit. Один результат на код KPI и модель |
| bottlenecks | id, model_id → process_models, node_id или resource_id, problem_type, actual_value, threshold_value, deviation, frequency, score, severity, description |
| optimization_rules | id, problem_type, activity_code, name, description, target_metric, default_effect, estimated_cost, enabled |
| recommendations | id, bottleneck_id → bottlenecks, rule_id → optimization_rules, expected_effect, implementation_cost, priority, description, target_metric |
| model_recommendations | (model_id, recommendation_id) → process_models и recommendations, applied_effect, implementation_cost |
| model_reviews | id, model_id → process_models, reviewer_id → users, decision, comment, reviewed_at. Одно окончательное решение на версию |
| audit_logs | id, user_id → users, action, entity_type, entity_id, details, created_at |

Составные внешние ключи проверяют принадлежность операций, ресурсов и набора одному процессу. Ключи событий и смен включают дублируемые идентификаторы для декларативных проверок целостности. Поля статистики JSONB хранят варианты маршрутов, допущения и параметры вычислений. Основные показатели и связи хранятся в отдельных таблицах. Отсутствующий показатель представлен SQL NULL. Частоты графа хранятся как NUMERIC и допускают дроби.

## Аналитические запросы

Все восемь запросов находятся в [AnalyticalSql.java](../backend/src/main/java/ru/logimind/AnalyticalSql.java).

| Запрос | Использование |
| --- | --- |
| Средняя длительность операций | `GET /analyses/{id}/kpi` → `sql.durations` → диаграмма обзора |
| Средняя и суммарная стоимость | тот же GET → `sql.costs` → вкладка «Показатели» |
| Самые длительные заказы | тот же GET → `sql.longest` → срез длительности |
| Ожидание с LAG по sequence_number | тот же GET → `sql.waiting` → срез ожидания |
| Повторы через GROUP BY / HAVING | тот же GET → `sql.repeats` → срез повторов |
| Загрузка смен через range_agg и пересечение | тот же GET → `sql.utilization` → срез загрузки |
| Сравнение KPI по кодам | `GET /models/compare` → сравнение, отчёты PDF и CSV |
| Рейтинг по приоритету, цене и ID | `GET /analyses/{id}/recommendations`, выбор сценария, PDF |

Усреднение ожидания по операциям включает нулевой входной интервал первого события заказа, как и в Python. Для переходов DFG частота и ожидание относятся к конкретной паре соседних операций. Ресурсные интервалы объединяются до пересечения со сменами.
