# Тестирование Quiz

Документ описывает существующие проверки, их границы и подтверждённые результаты. Исходные формулировки REQ/AC находятся в [requirements.md](requirements.md), численные нагрузочные результаты и методика — в [load-testing.md](load-testing.md). Проценты покрытия строк и ветвлений инструментально не измерялись; перечисление сценариев не заменяет такое измерение.

Проверка полного перехода persistence layer на JPA/Hibernate (14 декабря 2026): локальный `gradlew.bat check bootJar` и Linux `./gradlew clean check bootJar` — PASS; 31 backend unit test, 14 PostgreSQL integration tests, 28 frontend/contract checks, без пропусков. Assertions существующих сценариев сохранены; fixtures используют production Spring Data repository proxies и `JpaTransactionManager`. JDBC в тестах применяется для независимых проверок состояния и управления конкурирующими соединениями. Реальная схема V1–V5 проходит Hibernate validation; RuntimePostgresTest проверяет запуск с runtime role без DDL и singleton fence.

`JpaAuthoringPostgresTest` проверяет Hibernate statistics: загрузка определения из 20 вопросов и 40 вариантов выполняет ровно два SELECT и не загружает entity. `JpaRuntimePostgresTest` проверяет moderator snapshot для 20 вопросов и 30 участников: 10 SQL-операций с фиксированным тестовым временем и ноль загруженных entity. Production clock добавляет два необходимых `clock_timestamp()` запроса: время решения после locks и серверное время ответа. Для single choice с одним выбранным вариантом принятие ответа выполняет 11 SQL-операций, замена — 12 (production clock добавляет один запрос), точный replay — два; замена и replay не загружают entity. DTO-блокировки activation, quiz, question и answer проверяются независимым JDBC-соединением: `FOR UPDATE NOWAIT` получает SQLSTATE `55P03`, пока ORM-транзакция удерживает locks. Пакетное чтение 30 roster members выполняет один SELECT, в том числе при составном PK. Проверяются native DTO projections SSE/статистики/deadlines/диагностики и увеличение answer revision при замене с тем же `acceptedAt`, включая точный replay. Существующий тест библиотеки проверяет увеличение версии ровно на один, включая native получение серверного времени перед dirty checking.

## Уровни проверок

| Вид | Инструменты и реальные компоненты | Покрытие и граница |
|---|---|---|
| Unit / functional / contracts | JUnit, Spring tests, Node test runner, TypeScript, Ajv, OpenAPI parser | Валидация definition, бизнес-переходы, SDK adapters, permissions, безопасные ошибки; внешние authority заменяются управляемыми fixtures |
| PostgreSQL integration | Testcontainers, PostgreSQL 17.7, Flyway V1–V5 | Реальные SQL, constraints, receipts, версии, transactions, locks, projections, cohort, таймеры и retention; Meet/SDK peers преимущественно тестовые |
| Browser integration | Playwright/Chrome, упакованный Spring HTTP backend и реальный PostgreSQL | Production React UI, REST/SSE, opaque sandbox, published frontend SDK, reconnect/refresh/privacy; host/Manager/LiveKit в этом harness — fixtures |
| Full platform E2E | Meet, Manager, Registry, Redis, MongoDB, LiveKit, StreamAPI, Quiz, PostgreSQL, TLS proxies, MinIO/NATS | Регистрация, активация/остановка, настоящий browser context и текущая авторизация, ответы и результаты; это отдельный стенд, а не предыдущий browser fixture |
| Security / privacy | Java/Node tests и настоящий platform harness | Forged/expired/revoked/foreign grants, scopes, cross-plugin/call/activation isolation, role downgrade, participant JSON, iframe navigation/sibling spoof, private ingress/TLS |
| Concurrency / idempotency | PostgreSQL integration и platform load client | Ответ/close/deadline, конкурентные команды и повторы, неизменность receipts, отсутствие двойного учёта |
| Recovery | PostgreSQL suites, SIGKILL и backup/restore platform harness | Durable ответы/receipts, deadline catch-up, SDK reconnect/generation, STOPPED tombstones, encrypted credentials и сохранность room library |
| Regression / extensibility | Реальные Manager/Registry/StreamAPI и минимальный клиент другого pluginId | SDK refresh с другим API prefix на том же origin, credential/grant isolation и scopes; опубликованный Attendance без изменения исходников |

Основные Java suites: `DefinitionParserTest`, `AuthoringSecurityTest`, `AuthoringPostgresTest`, `DomainSchemaPostgresTest`, `TimersPostgresTest`, `ProjectionPostgresTest`, `StreamPostgresTest`, `RuntimePostgresTest`, `LoadPostgresTest`, `SecurityBoundaryTest`, `RequestBoundaryTest`, `QuizAuditTest`; platform suites `MeetContextClientTest`, `MeetTlsIntegrationTest`, `LaunchAuthenticationFilterTest`, `LaunchCorsTest`, `ControlSecurityTest`, `ActivationSubscriptionRegistryTest`, `ActivationPostgresTest`, `ActivationCredentialStoreTest`, `LifecycleMaintenancePostgresTest`, `SdkCallEventSourceTest`. Исходники и fixtures находятся в `backend/src/test` и `frontend/test`.

## Запуск локальных проверок

Требуются JDK 25, Docker для Testcontainers и доступ `read:packages` к Java SDK через `GITHUB_ACTOR`/`GITHUB_TOKEN` или private Gradle properties. Полный `check` также запускает browser integration: нужны установленный Chrome, `node` в PATH (Node 24+ с поддержкой используемых test scripts) и OpenSSL; в Windows browser script ищет OpenSSL из Git for Windows. Пароли нельзя передавать в аргументах CLI. Для npm tasks Gradle загружает Node 24.22.1; это не заменяет `node` в PATH для отдельного browser process. Vendor frontend SDK уже закреплён в репозитории.

Из `plugin-quiz/backend`:

```sh
./gradlew clean check bootJar
./gradlew test
./gradlew postgresTest
```

В Windows используется `gradlew.bat`. `check` включает Java unit, frontend/schema checks и `postgresTest`; отсутствие Docker не считается успешным skip. `test` отдельно исключает PostgreSQL-tagged tests и не заменяет `check`. Для frontend из `plugin-quiz/frontend`:

```sh
npm ci
npm test
npm run build
```

Полный перечень Gradle browser/network tasks и их параметры определён в [build.gradle.kts](../backend/build.gradle.kts); browser scripts расположены в [frontend/test](../frontend/test). Для полного стенда, подготовки assets и запуска E2E используется команда [load-testing.md](load-testing.md#воспроизведение); флаг `--load` добавляет нагрузочный сценарий, без него остаются functional/security/extensibility проверки. Требуются Chrome, Python, OpenSSL, Docker и sibling checkout deployer/StreamAPI с закреплёнными исходниками.

`scripts/network-smoke.py --deployer <checkout> --image <image> --manager-app` проверяет packaged Quiz, PostgreSQL, TLS/ACL/public deny и Java SDK с реальным Manager; Registry/Meet/StreamAPI peers в этом smoke — fixtures. Подготовка image/tasks описана в самом скрипте и Gradle. Этот smoke не заменяет full platform E2E.

На сохранённом **изолированном** platform стенде `platform-integration.mjs <private browser.json> --restore --recovery-only` выполняет recovery/restore проверки. Используется собственная новая Quiz DB; исходная DB и данные других компонентов не удаляются. `platform-attendance.mjs <private browser.json>` требует предварительно установленный опубликованный Attendance и его маршруты; базовый harness не устанавливает его автоматически. Эти destructive-to-test-runtime сценарии нельзя направлять на пользовательский или production стенд. `browser.json` содержит секреты и не публикуется как артефакт.

## Что делает CI

[plugin-quiz.yml](../../.github/workflows/plugin-quiz.yml) выполняет `clean check bootJar`, 28 frontend tests, TypeScript/Vite build, schema/OpenAPI checks и реальный PostgreSQL Testcontainers. Проверяются упакованный UI и Java SDK в JAR, повторная сборка JAR и совпадение hash. Branch pipeline публикует Docker image без production deployment.

Отдельная branch job `platform-acceptance` поднимает настоящий полный стек, запускает production-browser functional/security сценарии, минимальный второй клиент, SIGKILL recovery и профиль 1×30. Этот job требует Docker/доступ к образам и не эквивалентен unit или fixture job. Полный PostgreSQL dump/restore и Attendance smoke имеют отдельные подтверждённые запуски на изолированном стенде, но не выполняются автоматически при каждом CI run. [Артефакт quiz-test-reports](https://github.com/dwspurpleteam/plugins/actions/runs/49325970528/artifacts/16774514094) содержит результаты Java/PG и отчёты Quiz; [quiz-platform-load](https://github.com/dwspurpleteam/plugins/actions/runs/49325970528/artifacts/16776685445) — обезличенные нагрузочные показатели. У артефактов ограниченный срок хранения.

## Подтверждённые результаты

Срез проверенной реализации: Plugins `33393df9ff681fae8430ec4a8356b399cfe343c3`, Meet `3f918195cabedca9ed178c34b5d305edadae1784`, frontend SDK `c05d5f44d7a03be8b3e7bfe707dcab94a580537e`. Source/runtime закреплён независимо от последующих изменений документации. Полный PostgreSQL dump/restore, Attendance regression и дополнительный platform 10×30 ниже относятся к прежнему JDBC runtime и для текущего image отдельно не повторялись.

| Проверка | Фактический результат и источник |
|---|---|
| Java/PG/frontend/contracts/package + image + full platform | Успешный [run 49325970528](https://github.com/dwspurpleteam/plugins/actions/runs/49325970528), platform job `151785142741`; 31 unit + 14 PostgreSQL + 28 frontend/contract checks, воспроизводимый JAR и опубликованный image |
| Реальная функциональность/security | Production moderator/participant UI; все 9 сочетаний timer/reveal, локальный Continue, replacement/receipt replay, refresh/reconnect, role downgrade/revocation/deactivation, navigation/sibling spoof и JSON privacy — PASS в том же platform job |
| Минимальный второй клиент | Другой pluginId, тот же origin и другой API prefix, context/refresh, cross-grant/activation denial, scopes и собственный STOPPED lifecycle — PASS; control backend клиента — минимальный echo handler, не второй production-плагин |
| 1×30 / AC-020 | 90 ответов + 90 точных повторов, 30 устойчивых SSE; консервативная верхняя граница acceptedAt → moderator DOM: p95 430,2 мс, max 606,5 мс — PASS; сравнение с baseline, методика и погрешность в нагрузочном отчёте |
| SIGKILL | На том же полном стенде подтверждённый ответ и receipt восстановлены; стендовое наблюдение 12,851 с, без гарантии production RTO |
| PostgreSQL backup/restore | Реальный полный стенд на JDBC baseline: 10 точных fingerprints таблиц, encrypted activation credentials, answers/selections/receipts/library, SDK reconnect и новый timed run — PASS; наблюдение около 28 с. Для текущего JPA image отдельно не повторялся; это не автоматический тест каждого CI run |
| Attendance regression | Неизменённый образ Attendance 1.0.2 (`8c6a86c7decece64778d5187e125b12b69b4e1b8`, digest `393915a8009896bbd2815672b20b9c672215113c0fd8e7b1628e7d71cc0cfe3f`) и SDK build 17.1: реальный Manager activate/deactivate, StreamAPI join/leave, legacy launch/identity и CSV bytes — PASS. CSV запускался DOM button click; проверки координатного клика не заявляются |
| 10×30, JDBC baseline | 900 ответов + 900 точных повторов, 300 устойчивых SSE, корректные агрегаты/приватность; задержка больше секунды. Дополнительная характеристика, не незакрытый обязательный gate; [данные и ограничения](load-testing.md) |

Разовые локальные restore/Attendance наблюдения не имеют отдельного публичного CI artifact; они не должны трактоваться как регулярно исполняемый pipeline. Проверяемые image/source pins находятся в [integration-pins.json](../contracts/v1/integration-pins.json) и deployment runbook. Часть ранних измерений с несогласованными часами непригодна для latency acceptance и не включена в итоговые показатели.

## Матрица требований и тестов

Номер AC совпадает с номером REQ. «Platform» ниже — настоящий полный стек; «Browser» — также fixture browser suite, если отдельно не указано. Для REQ-024 подтверждена корректность нескольких звонков, но нет обещания секундной задержки для 300 пользователей.

| REQ / AC | Что проверяется | Основные проверки |
|---|---|---|
| 001–002 | Создание, вопросы и необязательная проверка | DefinitionParser, AuthoringSecurity/AuthoringPostgres; Browser/Platform |
| 003–004 | Собственный UI, trusted subject и dedup сессий | ProjectionPostgres, LaunchAuthenticationFilter; privacy/Platform |
| 005–006 | Замена ответа и команды модератора | RuntimePostgres, AuthoringPostgres; concurrency/Platform |
| 007–010 | Три режима, deadlines, ручной FINISH | TimersPostgres; 9 timer/reveal комбинаций Platform |
| 011–013 | Агрегаты, отклонения, итоговая сводка | ProjectionPostgres, RuntimePostgres; browser DOM/Platform |
| 014–015 | Reveal и состояния UI | ProjectionPostgres, frontend tests; Browser/Platform |
| 016–017 | Reconnect, собственный ответ, автоматы | StreamPostgres, RuntimePostgres; refresh/Platform |
| 018–019 | JSON import/export, UI и room library | DefinitionParser, AuthoringPostgres; Browser/Platform |
| 020 | Цель ≤ 1 с в профиле 1×30 | Native full-platform load, причинные clock brackets, actual moderator DOM |
| 021–022 | Нет двойного учёта, версии согласованы | RuntimePostgres/concurrency; exact receipts и snapshots Platform |
| 023 | Сетевой сбой и восстановление | StreamPostgres; reconnect/polling fallback Browser/Platform |
| 024 | Несколько изолированных звонков | LoadPostgres; полный 10×30 correctness, отдельная performance характеристика |
| 025–026 | Audit и минимизация данных | QuizAudit, SecurityBoundary, privacy suites; проверка platform логов |
| 027 | Restart, durable состояние, catch-up | ActivationPostgres, TimersPostgres; SIGKILL и PG restore |
| 028–029 | Trusted identity и только moderator management | LaunchAuthenticationFilter, AuthoringSecurity; actual role downgrade/revocation |
| 030–031 | Чужие данные/call/activation/plugin | ProjectionPostgres, SecurityBoundary; Platform и synthetic client |
| 032–033 | Закрытие/deadline/повтор | TimersPostgres, RuntimePostgres; duplicate/concurrent answer-close |
| 034–035 | Secure bootstrap и безопасный snapshot | MeetContextClient, LaunchCors, schemas; SDK/Browser/Platform |
| 036–037 | Binding ответов и проверка команд | RuntimePostgres, AuthoringSecurity; Platform |
| 038–039 | Hints/aggregates и полные итоги | StreamPostgres, ProjectionPostgres; production moderator UI |
| 040 | Серверное время, catch-up и countdown | TimersPostgres, frontend countdown; QUESTION/GLOBAL Platform |

Дополнительно покрыты room library после смены звонка, независимость template/run, отвечающий moderator, поздний admission/leave, cleanup без удаления templates, stop-before-activate, late callbacks, SDK retries и key rotation. Исходные REQ/AC не заменяются этой матрицей.

## Ограничения доказательств

Стенд запускает реальные сервисы, но не имитирует весь production интернет, remote devices или media throughput; участники нагрузки используют минимальные клиенты и один настоящий moderator UI на звонок. Restore не доказывает установленный production RPO/RTO. Attendance smoke целевой, а не полная приёмка Attendance. Multi-replica/HA не реализованы и не испытывались. На GitHub runner задержка 1×30 подтверждена только для описанного окружения. Full GitSail rollout, production host firewall и production deployment не выполнялись.
