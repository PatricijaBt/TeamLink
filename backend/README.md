# Fabula backend

Backend for **Fabula**, a company communication platform: a REST API (`/api/v1`) and a real-time
Socket Service (WebSocket). The scope follows the PSP project estimation document; the task plan is in
[docs/PLAN.md](docs/PLAN.md).

| | |
|---|---|
| Stack | Java 21, Spring Boot 4, PostgreSQL 16, Flyway, Gradle |
| API docs (interactive) | `http://localhost:8080/docs` (Swagger UI) |
| Frontend guide | [docs/API.md](docs/API.md) |

## Requirements

- JDK 21
- Docker (for PostgreSQL and Mailpit), or a local PostgreSQL 16 with databases `fabula` and `fabula_test`

The Gradle wrapper (`./gradlew`) downloads Gradle itself; nothing else needs installing.

## Run it locally

```bash
docker compose up -d db mailpit   # PostgreSQL on :5432, Mailpit SMTP :1025 / UI http://localhost:8025
./gradlew :api:bootRun            # API on http://localhost:8080 (migrations run automatically)
```

Check `http://localhost:8080/health` (should return `{"status":"ok",...}`) and open `http://localhost:8080/docs`.

To run everything in containers instead: `docker compose up --build`.

Configuration is read from environment variables; see [.env.example](.env.example) for the list and defaults.

## Run the tests

The tests start the whole application against a real PostgreSQL database (`fabula_test`, created by Docker Compose).

```bash
docker compose up -d db
./gradlew test
```

The HTML report is written to `api/build/reports/tests/test/index.html`.
GitHub Actions runs the same build and tests on every push (Actions tab).

## Database

The schema is created by Flyway migrations in `api/src/main/resources/db/migration` when the API starts.
Hibernate only validates that the entities match it. To add a change, create the next file
(`V2__something.sql`, ...); never edit a migration that has been pushed.

## Project layout

```
api/                      REST API (Spring Boot)
  src/main/java/com/fabula/api/
    common/               Error format, filters, shared helpers
    config/               Security, OpenAPI, application properties
    <area>/               One package per business area (controller, service, entities)
  src/main/resources/db/migration/   Flyway SQL migrations
  src/test/java/          Integration tests
docs/                     Plan and frontend guides
```

## Error format

Every error response has the same JSON body:

```json
{ "code": "VALIDATION_ERROR", "message": "Validation failed", "fieldErrors": [{ "field": "name", "message": "..." }] }
```

`fieldErrors` is present only for validation errors. Status codes follow the system description:
400/422 validation, 401 not authenticated, 403 forbidden or `WORKSPACE_MISMATCH`, 404 not found,
409 conflict, 423 login blocked, 426 client too old, 429 too many requests.
