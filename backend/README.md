# Fabula backend

Backend for **Fabula**, a company communication platform. It has two services:

- **API** (`api/`): the REST API under `/api/v1`, port 8080.
- **Socket Service** (`socket-service/`): WebSocket real-time delivery and presence, port 8081.

The scope follows the PSP project estimation document. The task plan is in [docs/PLAN.md](docs/PLAN.md).

| | |
|---|---|
| Stack | Java 21, Spring Boot 4, PostgreSQL 16, Flyway, Gradle |
| Frontend guide (REST) | [docs/API.md](docs/API.md) |
| Frontend guide (real-time) | [docs/REALTIME.md](docs/REALTIME.md) |
| Interactive API docs | `http://localhost:8080/docs` (Swagger UI), `http://localhost:8080/docs/openapi.json` |

## Requirements

- JDK 21
- Docker (for PostgreSQL and Mailpit), or a local PostgreSQL 16 with the databases `fabula` and `fabula_test`

The Gradle wrapper (`./gradlew`, on Windows `gradlew.bat`) downloads Gradle itself; nothing else needs installing.

## Run it locally

```bash
docker compose up -d db mailpit                                  # PostgreSQL :5432, Mailpit SMTP :1025, UI http://localhost:8025
./gradlew :api:bootRun --args='--spring.profiles.active=seed'    # API on :8080, with demo data
./gradlew :socket-service:bootRun                                # Socket Service on :8081 (second terminal)
```

Start the API first: it creates the database tables (Flyway migrations) when it starts.

Check that it works:

- `http://localhost:8080/health` returns `{"status":"ok",...}`
- `http://localhost:8081/health` returns `{"status":"ok","connections":0}`
- `http://localhost:8080/docs` opens Swagger UI. Log in with `POST /api/v1/auth/login`, copy the `token`,
  click **Authorize** and try any endpoint.
- Emails (invitations, password reset) appear in Mailpit at `http://localhost:8025`.

To run everything in containers instead: `docker compose up --build` (API :8080, Socket Service :8081).

### Demo data

The `seed` profile creates the workspace **Fabula Demo** once (running it again changes nothing):

| Email | Role | Password |
|---|---|---|
| `admin@fabula.demo` | Workspace Administrator | `Password123` |
| `alice@fabula.demo` | Member | `Password123` |
| `bob@fabula.demo` | Member | `Password123` |
| `carol@fabula.demo` | Member | `Password123` |

Channels: `general` (public, pinned welcome message, a deleted message), `random` (public, an edited message),
`project-x` (private: Bob and Alice), `old-news` (archived). These are local demo accounts only.
Without `--args=...` the API starts with an empty database and you register a workspace yourself.

### Configuration

Everything is read from environment variables with local defaults; see [.env.example](.env.example).
For production set at least `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`, `APP_SECRET`
(a long random value), `WEB_APP_URL`, `CORS_ORIGINS` and the SMTP settings.

## Run the tests

The tests start the real applications against a real PostgreSQL database (`fabula_test`, created by Docker Compose).

```bash
docker compose up -d db
./gradlew test          # or: ./gradlew build
```

What is covered:

- `api` integration tests for every requirement area (auth, profile, invitations, channels, members, messages,
  unread, search, notifications, administration, cleanup job, demo data), through the same HTTP endpoints the
  frontend uses.
- `api/.../e2e/UserJourneyTest`: one end-to-end walk from workspace registration, invitation by email, login,
  channels and messages to moderation, role change and deactivation.
- `socket-service` tests: a real WebSocket client connects, receives events, gets disconnected when its session
  ends, sees presence changes and gets `pong`.

HTML reports: `api/build/reports/tests/test/index.html` and `socket-service/build/reports/tests/test/index.html`.
GitHub Actions runs the same build and tests on every push (Actions tab of the repository).

## Database

The schema is created by Flyway migrations in `api/src/main/resources/db/migration` when the API starts.
Hibernate only validates that the entities match it. To change the schema, add the next file
(`V3__something.sql`, ...); never edit a migration that has been pushed.

A daily job (03:00 UTC, `CLEANUP_CRON`) permanently removes deleted message content older than the workspace
audit period, old edit versions, notifications older than 30 days and ended sessions.

## Project layout

```
api/                         REST API (Spring Boot)
  src/main/java/com/fabula/api/
    auth/ user/ invitation/  Sessions, login, password reset, profile, invitations
    channel/ message/        Channels, members, unread state, messages, pins
    search/ notification/    Message search, notification center
    admin/ audit/            Administration and audit log
    realtime/                Hand-over of events to the Socket Service (outbox + NOTIFY)
    jobs/ seed/              Daily cleanup, demo data
    common/ config/          Error format, filters, security, OpenAPI
  src/main/resources/db/migration/   Flyway SQL migrations
  src/test/java/             Integration and end-to-end tests
socket-service/              WebSocket service (Spring Boot)
docs/                        Plan and frontend guides
```

## Error format

Every error response has the same JSON body:

```json
{ "code": "VALIDATION_ERROR", "message": "Validation failed", "fieldErrors": [{ "field": "name", "message": "..." }] }
```

`fieldErrors` is present only for validation errors. The full list of codes is in [docs/API.md](docs/API.md#12-errors).
