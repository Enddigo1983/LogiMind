# Архитектура

```mermaid
flowchart LR
    U[Браузер пользователя] --> N[Nginx и React]
    N -->|REST /api/v1| J[Java 21 · Spring Boot]
    J -->|SQL · JPA и JDBC| D[(PostgreSQL 16)]
    J -->|REST · JSON| P[Python 3.12 · FastAPI]
```

Браузер загружает React из Nginx и обращается к Java через один origin. В Spring Security настроен bearer JWT. На каждом аутентифицированном запросе роль и доступность учётной записи проверяются по базе. Для паролей используется BCrypt. Учетные записи читаются через Spring Data JPA, а массовый импорт, операции с графами и аналитические запросы используют JDBC. Схему создаёт Flyway, Hibernate работает с `ddl-auto=validate`.

Java хранит данные, управляет транзакциями и публикует OpenAPI. FastAPI получает DTO по HTTP, извлекает последовательности Pandas, собирает граф NetworkX и возвращает вычисленные результаты. Зависимостей на SQL и учётных данных PostgreSQL в аналитическом сервисе нет.

В Compose Nginx и Java находятся в сети `web`. Доступ к PostgreSQL и FastAPI идёт через внутреннюю сеть `data`. Единственный опубликованный порт принадлежит Nginx. База хранится в именованном томе.
