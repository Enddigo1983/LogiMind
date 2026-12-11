# Развёртывание

## Локальная демонстрация

На компьютере с Docker Engine и Docker Compose v2 выполните в корне репозитория:

```bash
docker compose up --build -d
docker compose ps
curl -fsS http://localhost:8080/health
docker compose exec -T analytics python -c "import urllib.request; print(urllib.request.urlopen('http://127.0.0.1:8002/health').read().decode())"
docker compose logs -f backend analytics
```

Установленный Docker должен иметь доступ к Docker Hub, Maven Central, PyPI и npm. `.env.example` содержит список настроек. Сменить локальный порт можно командой `APP_PORT=8090 docker compose up -d`. Swagger доступен по `http://localhost:8080/swagger-ui.html` с учётом выбранного порта. `docker compose down` останавливает сервисы, оставляя том данных. PostgreSQL хранит данные в томе `pgdata`.

Для сред с корпоративным HTTPS-прокси контейнеры сборки поддерживают необязательные BuildKit secrets: `build_ca` (PEM trust bundle для Python и Node), `maven_settings` и `java_trust` (proxy settings XML и Java trust store). Их можно привязать через `build.secrets` в отдельном Compose override. Proxy hostname должен разрешаться в build-сети. Проверка TLS остаётся включённой.

## HTTPS во внешней среде

Используйте отдельный Compose-проект и новый том для production. Запустите с `DEMO_MODE=false`, собственными `DB_PASSWORD` и `JWT_SECRET` (минимум 32 байта), а также одноразовым `BOOTSTRAP_ADMIN_PASSWORD` для создания первого администратора в пустой базе. Удалите bootstrap-пароль из окружения после первого входа. Приложение использует JWT сроком 2 часа. При локальном demo и отсутствии JWT_SECRET ключ генерируется при каждом старте.

Оставьте `APP_HOST=127.0.0.1` и разместите на хосте обратный прокси с сертификатом для домена. Пример для отдельного Nginx:

```nginx
server {
    listen 443 ssl;
    server_name logimind.example.org;
    ssl_certificate /etc/letsencrypt/live/logimind.example.org/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/logimind.example.org/privkey.pem;
    client_max_body_size 34m;
    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Proto https;
        proxy_read_timeout 90s;
    }
}
```

Настройте редирект HTTP → HTTPS и регулярное обновление сертификата. Для внешнего сервиса задайте ограничение частоты запросов к авторизации на внешнем прокси и предусмотрите резервное копирование базы. Для отключения Swagger доступны свойства Spring `springdoc.api-docs.enabled=false` и `springdoc.swagger-ui.enabled=false`.
