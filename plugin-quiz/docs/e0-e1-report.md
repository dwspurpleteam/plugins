# E0/E1 — фактический результат 11.12.2026

**E0 и E1 выполнены; локальные проверки и clean GitHub Actions пройдены.
E2 и последующие этапы не начинались.**

Ветка `feature/42/plugin-quiz-backend`, исходный HEAD `c8e69dfbfd29a46ab4bb2f15ff8a7f9fe7e58a20`.
Исходное дерево plugins было чистым; plugins/main и Quiz frontend уже ancestors HEAD, merge
не требовался. Соседние Meet/deployer и пользовательские изменения оставлены как были.
Заказчик отдельно разрешил commit/push. Публикация SDK/образов, merge/rebase и deployment не выполняются.

## Контракты и решения E0

Созданы browser/host OpenAPI3.1, JSON Schema2020-12 definition/control/host/events, valid/invalid
examples, policies/pins, host integration contract. Сверены9 UC, room library, moderator answer,
identified reconnect. Tests валидируют оба OpenAPI, examples и запрет чужих полей/глобальной
версии в participant events. Это проверка контрактов, не acceptance будущей бизнес-логики.

Remote heads сверены через GitHub и совпали с архитектурой §2.1; изучены exact git objects,
deployer image pins и Java SDK main/tag v1.1.0. Реестр: `contracts/v1/integration-pins.json`.
Manager deactivate не имеет requestId/pluginVersion/registryId; notifier проверяет серверный
HTTPS, но не предъявляет caller certificate/service header. Source Manager/Registry/StreamAPI/
Java SDK/core не изменён. Готовые platform APIs не реализованы повторно.

Уточнения без пересогласования DEC/исходных REQ:

- Cohort — confirmed observation/admission до close; delayed event не меняет CLOSED. Recovery
  использует persisted last-known seed, без реконструкции отсутствующей истории.
- После deactivate durable lifecycle poll60s обходит STOPPED/tombstones независимо от SDK.
  Existing Meet getRoom/listRooms позволяет authoritative SID check. При отсутствии endedAt срок24h
  отсчитывается от first authoritative end confirmation, возможна задержка обнаружения/простоя.
  Outage не означает конец; backlog/age alert обязателен. Реализация — E2/EXT-03/E9.
- Control требует Manager-exclusive default-deny network/ingress и закрытия direct/shared-network
  обходов; просто убрать public route недостаточно. В E1 `/control` полностью закрыт.
- Auth verify остаётся на каждый запрос, без cache; метрики/burst/SSE snapshots/Meet outage
  описаны в `load-test-plan.md`. Инструментация — E2/E7, нагрузка — E11.

EXT-01–07 сохранены; lifecycle уточняет EXT-03. Secure SDK и Meet endpoints только специфицированы.

## Компоненты E1 и файлы

| Группа | Создано/изменено |
|---|---|
| Build | `backend/{settings.gradle.kts,build.gradle.kts,gradlew,gradlew.bat,gradle/**,*lockfile,README.md}`: Java25/Boot4.1.1/Gradle9.8.1, SDK1.1.0, BOM/locks, wrapper checksum, npm packaging |
| Java | `PluginQuizApplication`; configuration `QuizProperties/SecretFiles/SecurityConfiguration`; runtime `SingletonFence/MigrationsHealthIndicator`; web `RequestBoundaryFilter/Problems/ApiErrors` |
| Resources | `application.yml`, `db/migration/V1__runtime.sql` (runtime marker, без domain schema) |
| Tests | `QuizPropertiesTest`, `PlatformSdkTest`, `SecurityBoundaryTest`, `RequestBoundaryTest`, `RuntimePostgresTest`; `frontend/test/contracts.test.mjs` |
| SDK/frontend | `frontend/package*.json`, `tsconfig.json`, `vite.config.ts`, `vendor/{README.md,*.tgz}`, `scripts/package-frontend-sdk.mjs`: exact upstream commit, public entry point, без sibling aliases |
| Contracts | `contracts/v1/{browser,host}.openapi.json`, four `*.schema.json`, `examples.json`, `policies.json`, `integration-pins.json`, `host-integration.md` |
| Dev/CI | `dev/{compose.yml,init.sh}`, `.gitignore`, `.gitattributes`, `.github/workflows/plugin-quiz.yml` |
| Docs | Пять исходных docs, этот отчёт, `load-test-plan.md`, README плагина |

Typed configuration проверяет HTTPS trust, budgets/metadata allowlist и secret files/keyId/AES256
без echo. JDBC/Flyway используют отдельную app role без DDL. Fence — dedicated physical connection
вне Hikari, stable advisory key, startup отказ второго экземпляра, monitoring потери. Readiness
проверяет DB/migrations/fence. Graceful shutdown, bounded queues, no-store/correlation/ProblemDetail;
все business/static/control paths закрыты до E2, production mocks отсутствуют.

Boot BOM разрешает gRPC1.83.1/protobuf4.35.1 вместо SDK source1.84.0/4.34.2. Versions не force-ятся:
реальный SDK создаёт TLS transport и проходит local gRPC subscribe/filter/event test. SDK proto
events и выбранный server proto идентичны. Java25 protobuf Unsafe warning не приводит к failure.

## Команды и фактические результаты

Gradle commands выполнялись из `plugin-quiz/backend`. Для clean resolution использован изначально
пустой `GRADLE_USER_HOME=../.work/clean-gradle`; credentials из приватного пользовательского
`~/.gradle/gradle.properties` переданы только в environment процесса. Local Maven proxy не использован.

| Команда/проверка | Результат |
|---|---|
| java -version; wrapper --version | OpenJDK25.0.1, Gradle9.8.1, distribution SHA проверен; Node24.22.1 |
| gradlew clean check bootJar --no-daemon | **BUILD SUCCESSFUL**,8 Java unit/security/SDK +1 PostgreSQL test,0 skipped;12 frontend/model/contract tests passed; обычные npm ci/Vite build прошли |
| gradlew bootJar --rerun-tasks --no-daemon | **BUILD SUCCESSFUL**, SHA256 jar совпал с предыдущей полной сборкой |
| Проверка jar contents | static/index.html/assets, V1 migration, application classes, настоящий SDK jar; Enable-Native-Access присутствует |
| java -jar build/libs/plugin-quiz.jar --server.port=0 без обязательной конфигурации | Ожидаемый exit1, fail-fast на отсутствующем Meet trust URL |
| node scripts/package-frontend-sdk.mjs [local-object-repository] | **9 upstream SDK tests passed**, обычный npm test без process workaround; artifact SHA256 воспроизведён |
| docker compose -p [temporary-project] -f dev/compose.yml up -d --wait | PostgreSQL17.7 healthy; quiz_app не superuser и без CREATE schema; временные контейнер/volume/network удалены |
| npm audit |0 vulnerabilities, тестовый Ajv8.20.0 закреплён вместо уязвимого8.17.1 |
| git diff --check; Compose config | Успех |
| Clean GitHub Actions на Ubuntu/Temurin25 | **SUCCESS**: clean check bootJar, оба SDK, PostgreSQL, jar contents и повторный SHA256 |

PostgreSQL test проверяет migrate+validate на чистой БД, повторный startup с той же БД, запрет
DDL app role, health/no-store/correlation, запрет business/control/static/actuator env, отказ второго
полного Spring context и отдельного fence connection, terminate lock session→readiness503/API503
и возможность нового владельца взять fence. Нет H2, mocks БД или skipped integration tests.

Первая DB-проверка выявила слишком строгое сравнение health JSON: Boot добавляет публичные
названия liveness/readiness groups. Тест исправлен на root status UP и отсутствие components/details;
остальные assertions сохранены. Затем весь check пройден заново.

Jar SHA256: `b664d9e3e36ac34496104812af00d271a72a985902807e8de38b6a8bc2dd5764`.
Downloaded и packaged Java SDK SHA256: `86255e07c9c9676fb27558af2439f58c1c31d4d61d94cfe3420095644809d25a`.
Frontend SDK SHA256: `891b460d0e6cabfc1adea7abfcaf6dc65e2067062b75ff27b2caf7cd276eeaed`, npm SHA512 в lockfile.

## Ограничения и передача

Ранние попытки в restricted sandbox падали на Docker Engine/Node child pipes. После включения
Docker/full access ограничения сняты. Registry credentials уже были в приватном user Gradle home;
ранний изолированный home их не видел. Это устранено без копирования credentials в репозиторий.

Отклонения от плана минимальны: V1 — runtime marker, domain/activation migrations будут V2+ в E2/E3;
frontend добавляется при bootJar, Java unit tests независимы от npm packaging. Version baseline
сохранён. Dev migrator — default superuser PostgreSQL image, что отдельно запрещено как production
pattern; app role без DDL проверена. Production DB/backup/provisioning — EXT-05/E10.

Удалённый [clean GitHub Actions](https://github.com/dwspurpleteam/plugins/actions/runs/48665597286) для implementation commit
`a3c0aae461e8fc55d018085543480621ebfabf23` завершился success: build/test, packaging,
reproducible archive и test reports. CI gate E1 закрыт. Implementation commit и последующее
обновление документации отправлены в feature/42/plugin-quiz-backend; рабочее дерево проверяется после push.
Реальная интеграция Meet/Manager/StreamAPI, secure launch SDK, encryption/recovery lifecycle,
нагрузка и private ingress tests — обязательные последующие этапы, не выполнены в E1.
Технический фундамент готов к E2. Начинать E2 можно только по отдельной задаче; в текущей работе он не начинается.
