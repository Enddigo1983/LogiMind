# LogiMind

Учебное веб-приложение для анализа логистики склада интернет-магазина. Оно восстанавливает наблюдаемую модель AS-IS из CSV, находит отклонения, подбирает сценарий TO-BE в пределах бюджета и сохраняет версии для согласования.

## Быстрый запуск

Требуется Docker с Compose v2.

```bash
docker compose up --build -d
docker compose ps
```

Веб-приложение доступно на [localhost:8080](http://localhost:8080), Swagger — на [localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html). Состояние Java и PostgreSQL проверяет `curl -fsS http://localhost:8080/health`. Логи доступны через `docker compose logs -f backend analytics`. Для другого локального порта задайте `APP_PORT`.

В демонстрационном режиме открыт локальный вход под тремя ролями:

| Логин | Пароль | Роль |
| --- | --- | --- |
| `analyst` | `AnalystDemo!2026` | Аналитик |
| `manager` | `ManagerDemo!2026` | Руководитель |
| `admin` | `AdminDemo!2026` | Администратор |

Войдите как аналитик и нажмите **Начать с демоданных**, чтобы проанализировать журнал из 100 синтетических заказов. Для собственных данных откройте **Импорт CSV**. После анализа в разделе **Оптимизация** задайте бюджет и рассчитайте TO-BE. В карточке версии доступны сравнение, согласование и отчёты.

```bash
python3 demo-data/generate.py --orders 10000 --seed 42
python3 tests/benchmark.py --orders 10000
```

Скрипт нагрузки загружает отдельный синтетический набор в демонстрационную базу. Подробности приведены в [руководстве пользователя](docs/user-guide.md). Для внешней эксплуатации используйте отдельную базу, `DEMO_MODE=false`, собственные секреты и [настройку HTTPS](docs/deployment.md).

## Документация

- [Архитектура](docs/architecture.md), [интеграция](docs/integration.md) и [версии технологий](docs/technology-versions.md)
- [Требования](docs/requirements.md) и [трассировка реализации](docs/requirements-traceability.md)
- [Схема базы](docs/database.md), [REST API](docs/api.md) и [алгоритмы](docs/algorithms.md)
- [Концептуальная BPMN-схема](docs/warehouse-reference.bpmn), [допущения и ограничения](docs/limitations.md)
- [Развёртывание](docs/deployment.md) и [фактически выполненные тесты](docs/test-results.md)
