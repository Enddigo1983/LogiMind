# Версии технологий

| Компонент | Версия |
| --- | --- |
| Java / Maven | Java 21 (Eclipse Temurin, 21.0.13.1+2 в работающем контейнере), Maven 3.9.11 |
| Spring | Boot 3.5.8, Spring Web, Security, JPA, Hibernate, Flyway и PostgreSQL JDBC по BOM Spring Boot 3.5.8 |
| REST-документация и файлы | Springdoc 2.8.15, Commons CSV 1.14.1, PDFBox 3.0.6 |
| База | PostgreSQL 16.11 |
| Python | Python 3.12.12 в образе, FastAPI 0.121.3, Pydantic 2.12.4, Pandas 2.3.3, NumPy 2.2.6, NetworkX 3.5, Uvicorn 0.38.0 |
| Frontend | Node 22.21.1 в образе, React 19.2.1, TypeScript 5.9.3, Vite 7.2.6, React Router 7.10.1 |
| UI и HTTP | MUI 7.3.5, Recharts 3.5.0, React Flow 12.10.0, Axios 1.13.5, Lucide 0.554.0 |
| Тесты | JUnit 5 и Mockito по BOM Spring Boot, Testcontainers 1.21.3, Pytest 8.4.2, Playwright 1.57.0 |
| Инфраструктура | Docker Engine 29.9.2 и Compose 2.40.3 в проверенной среде, Nginx 1.28.0 |

Точные JS транзитивные версии указаны в `frontend/package-lock.json`. Версии JVM-библиотек разворачиваются Maven из [pom.xml](../backend/pom.xml) и импортированного BOM. Python прямые зависимости зафиксированы в [requirements.txt](../analytics-service/requirements.txt).
