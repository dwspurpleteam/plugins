# Quiz runtime

Java25, Boot4.1.1, Gradle9.8.1 (wrapper checksum), PostgreSQL17.7. No preview features.
Из этой директории: `./gradlew clean check bootJar` (Windows: `./gradlew.bat`).
`check` обязательно запускает Java unit/security/SDK, frontend/contract tests и `postgresTest`.
Последний требует работающий Docker, ошибки окружения не превращаются в skip.
`./gradlew test` — отдельная быстрая проверка, она не закрывает gate E1.

Java SDK скачивается исключительно из GitHub Packages: `GITHUB_ACTOR`/`GITHUB_USERNAME`
и `GITHUB_TOKEN` (read:packages), либо `gpr.user`/`gpr.key` в приватном Gradle user home.
Не передавайте ключи в CLI или tracked gradle.properties. Доступ Actions workflow к пакету
должен быть разрешён владельцем пакета. Lockfiles фиксируют resolved graph, не содержат credentials.
Frontend SDK поставляется из pinned upstream commit, локальный tarball + npm integrity; см. vendor/README.
Node24.22.1 скачивается Gradle; расположение внешних репозиториев для сборки не требуется.

Для dev DB создать локальные password files в ignored `../secrets`, задать переменные
`QUIZ_DEV_MIGRATION_PASSWORD_FILE`, `QUIZ_DEV_APP_PASSWORD_FILE` и выполнить
`docker compose -f ../dev/compose.yml up -d`. База слушает только localhost:55432;
роль `quiz_app` без DDL, миграции отдельным `quiz_migrator`. Init выполняется только на новом volume.
В production migrator должен владеть только своей БД/schema, без superuser; image default dev
superuser не является образцом production role. Не использовать таблицы Manager/Meet.

Обязательные настройки runtime:

| Переменная | Значение |
|---|---|
| QUIZ_DB_URL | jdbc:postgresql://host:5432/plugin_quiz; TLS/hostname verification в production |
| QUIZ_DB_USER / QUIZ_DB_PASSWORD | отдельная runtime role; пароль через secret environment |
| QUIZ_MIGRATION_USER / QUIZ_MIGRATION_PASSWORD | отдельная migration role |
| QUIZ_MEET_BASE_URL | HTTPS authority, без userinfo/query/fragment |
| QUIZ_MEET_SERVICE_KEY_FILE | смонтированный scoped random service secret, не основной ключ Meet |
| QUIZ_STREAM_API_TARGET | host:port, TLS JVM truststore |
| QUIZ_ENCRYPTION_KEY_FILE | base64 AES256 key; default keyId=primary |

Вместо env можно использовать Spring configtree из mounted secret directory (включая DB passwords).
Дополнительные properties: `quiz.stream-api.tls-ca-file` (валидация X.509; CA также должна находиться
в JVM truststore), `metadata` allowlist x-plugin-version/x-client-name, connect timeout ≤4s,
`quiz.encryption.active-key-id` и `key-files` для будущей ротации E2/E9.
Secrets не входят в typed properties, diagnostics, actuator env или логи; config содержит только пути.
Не включать HTTP body/debug/config logging. Резервная копия encryption keys хранится отдельно от БД.

`bootRun` starts the configured runtime; bootJar packages the production UI. Static GET assets support
Origin:null ES modules, while every business API request requires a freshly verified Meet grant.
Public /control remains closed. The separate private listener is disabled unless explicitly provisioned.
Production uses the published secure SDK artifact pinned in frontend/vendor; browser demo is explicit ?demo.
See [operations](../docs/operations.md) and [implementation progress](../docs/implementation-progress.md)
for current recovery/retention/configuration, evidence and unresolved platform gates.

Readiness = DB + Flyway validate/no pending migrations + session advisory fence + Boot readiness.
Fence использует отдельное непулируемое соединение с фиксированным key и bounded socket timeout;
второй процесс завершает startup. Потеря соединения снимает fence (poll1s + timeout≤2s), API503;
автоматического переизбрания нет, требуется перезапуск. Будущие jobs/SSE обязаны следовать этому gate.
Это защита от случайного overlapping rollout, не HA; replicas=1, stop/start deployment.
Liveness не зависит от Meet. Health не раскрывает детали; остальные actuator endpoints закрыты.

Graceful shutdown20s, ограниченные Tomcat/Hikari/executor queues; no-store и server-generated
X-Correlation-ID, безопасный application/problem+json. Подтверждённое состояние на shutdown не удаляется.
Domain/activation migrations добавляются в E2/E3 после V1__runtime.sql; released SQL не редактировать.

Фактические проверки и незакрытые gates: [E0/E1 report](../docs/e0-e1-report.md).
