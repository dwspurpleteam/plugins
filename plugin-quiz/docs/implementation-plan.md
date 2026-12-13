> FINAL technical acceptance13.12: mandatory1x30 PASS, CI49144115903/job151176910041.90 answers+90 exact replays,30 stable SSE; conservative aggregate p50/p95/p99/max=193/524/778/778ms; ACK338/890/990/990ms; verify520 calls15/155/237/259ms,5.78/answer. No recorded retries, stream/privacy/browser errors. Native4 CPUs/16GB, Quiz1GiB. Technical E11 gates closed; PR metadata write403 remains external. Older pending/10x30 statements below are historical and superseded.

> User scope decision13.12.2026: AC020 requires one call with30 participants and aggregate latency <=1s.10x30 is supplementary capacity evidence, not a release gate. No further performance optimization for300 participants. This supersedes older profile statements in this document; business/security requirements remain unchanged.

# Пошаговый план реализации бэкенда викторин

Пути `plugin-quiz/...`, `plugin-attendance/...` и `.github/...` отсчитываются от корня репозитория `plugins`. Записи вида `frontend-sdk/src/...` или `openvidu-meet/meet-ce/...` обозначают имя внешнего репозитория-компонента и путь внутри него; взаимное расположение репозиториев не предполагается. Сокращения `frontend/...` и `backend/...` относятся к каталогу `plugin-quiz`.

Статус 13.12.2026: **E0/E1 сохранены; E2–E10 реализованы. Функциональная и security-приёмка реального стенда пройдена; E11 открыт по AC-020 и передаче PR**. Нагрузочный latency gate перенесён в существующий Linux CI из-за немонотонных часов локального стенда. Изменение метаданных PR недоступно через GitHub connector (403). Фактические результаты и актуальные commits: [implementation-progress.md](implementation-progress.md). Техническая интеграция следует согласованным [универсальной архитектуре](generic-plugin-integration-architecture.md) и [сокращённому плану](platform-integration-refactoring-plan.md); они заменяют прежние Quiz-specific технические решения ниже. Продуктовые правила [requirements.md](requirements.md) и принятый фундамент [E0/E1](e0-e1-report.md) не пересмотрены.

Новый backend предполагается в `plugin-quiz/backend`, Java package `ru.itmo.plugins.quiz`. Плагины — самостоятельные проекты, не встраивать код в Manager/attendance. Реализационный агент использует эти пять документов и актуальные исходники компонентов; первоисточник требований вне репозитория не нужен, все исходные формулировки сохранены в requirements.md. Изменения контрактов компонентов необходимо учитывать при реализации.

Обязательные уточнения заказчика: **TECH-01 — backend использует plugin-sdk-java; TECH-02 — frontend использует frontend-sdk**. Они включены в E1/E2/E7/E9/E10/E11 и являются критериями завершения, не опциональными улучшениями. Backend получает события платформы через SDK; frontend получает UI-контекст/launch grant через SDK. REST/SSE обслуживают бизнес-операции Quiz. Доработки вне плагина с компонентами/файлами перечислены в §5; нынешние SDK возможности отделены от предлагаемых расширений.

## 0. Начало работы в новой сессии

Рабочая ветка `plugins` — `feature/42/plugin-quiz-backend`. Начинать продолжение с последнего checkpoint в [implementation-progress.md](implementation-progress.md) и [integration-pins.json](../contracts/v1/integration-pins.json). E2–E10 повторно не реализовывать. Исторический [e2-meet-report.md](e2-meet-report.md) описывает первый серверный срез, а не текущее состояние всей интеграции.

| Порядок чтения | Что получить для реализации |
|---|---|
| [requirements.md](requirements.md), §3–6, §11, §14 | Полные40 исходных REQ,40 AC и принятые дополнения; исходный PDF не нужен. |
| [open-questions.md](open-questions.md), §1, §6–7 | Принятые Q/DEC, границы внешних изменений и оставшиеся инженерные проверки. |
| [backend-architecture.md](backend-architecture.md), §2.1, затем §3–12 | Точные исходники компонентов, домен/SQL/API, конкурентность, безопасность, SDK и deployment. |
| [frontend-analysis.md](frontend-analysis.md), §3–6, §8–13 | Конкретные UI файлы, demo limitations, backend contracts и сохранённый разбор Figma. |
| Этот план, E0–E11, §3 и §5 | Порядок работ, traceability, проверки завершения и изменения по внешним репозиториям EXT. |

Принятые DEC конкретизируют неоднозначности исходных REQ; альтернативы и исторические расхождения в CON/АР не открывают согласование заново. `plugin-quiz/backend-contract.md` — раннее предложение frontend, не окончательный контракт: для реализации действуют таблицы архитектуры и уточнения DEC. При реальном новом противоречии явно зафиксировать его и влияние, не заменять согласованные правила поведением демо.

Первое действие реализации — E0: проверить доступ к репозиториям из архитектуры §2.1 и сверить refs, затем оформить контракты. Начинать с актуальной интеграционной базы и сохранить существующий Quiz UI; нельзя потерять его при выборе plugins/main. Отсутствие токенов package registry, service credentials или тестового стенда разрешается настройкой окружения по E1/EXT-05/06, а не production stubs или отключением авторизации. Адреса тестовых звонков и пароли не являются зависимостью документов и в Git не сохраняются.

Для передачи прогресса следующей сессии отмечать завершённые пункты только после соответствующего gate; в PR/этапе записывать commit/artifact pins, выполненные команды и результаты, невыполненные проверки и следующий пункт плана. Документы и репозитории содержат необходимый контекст; воспроизводить всю историю обсуждения или повторно разбирать PDF/Figma для начала работ не требуется. Повторно обращаться к Figma нужно при реализации конкретной визуальной детали, пользуясь ссылкой и node IDs из frontend-analysis §11.

## 1. Порядок и границы MVP

```mermaid
flowchart LR
  E0[E0 Решения/контракты] --> E1[E1 Build/runtime/DB]
  E0 --> E2[E2 Host auth/control]
  E1 --> E3[E3 Domain/schema/authoring]
  E2 --> E4[E4 Manual lifecycle]
  E3 --> E4
  E4 --> E5[E5 Answers/concurrency]
  E5 --> E6[E6 Projections/stats/results]
  E6 --> E7[E7 SSE + manual MVP]
  E7 --> E8[E8 Timers]
  E8 --> E9[E9 Recovery/lifecycle/retention]
  E9 --> E10[E10 Full UI/deploy]
  E10 --> E11[E11 Acceptance]
```

E1/E2 можно частично вести параллельно после согласования протокола. E3 domain unit можно вести с test host adapter, но реальный запуск E7 запрещён с fake auth. Все последующие этапы опираются на migrations/receipt primitives E3.

Поставка SDK без циклической зависимости: E1 может проверить legacy getLaunchParams на настоящем frontend-sdk из baseline §2.1 (metadata0.1.0); при поставке EXT-01 в E2 зависимость закрепляется на новом secure выпуске до использования getLaunchContext и до MVP. Такой промежуточный E1 build не является разрешением использовать legacy bridge для credential или production запуска. E1 поставляет V1__runtime.sql; activation/credential migrations поставляются срезом E2/E3 до integration E2; остальные domain migrations E3 завершаются затем.

Продуктовые блокеры выбора закрыты; DEC-01–DEC-18 в open-questions §6 являются входными решениями E0, повторное согласование не требуется. Новый scope: общая room library, identified moderators тоже отвечают, opaque Meet grant и unchanged Manager.

**MVP — контрольная точка после E7:** реальный доверенный участник/модератор в одном call сохраняет/выбирает шаблон общей библиотеки комнаты, создаёт независимый Quiz, ведёт MANUAL и moderator тоже отвечает, принимает и разрешённо заменяет ответы, получает live aggregates/итоги с нужной приватностью и безопасным reconnect. Он проверяет вертикальную интеграцию; это **не полное выполнение PDF**, поскольку timers/recovery/эксплуатационные gates ещё впереди. E8–E11 обязательны до приёмки всей задачи реализации. Нельзя исключить REQ с Medium priority.

## 2. Этапы

### E0. Зафиксировать принятые правила и актуальные интеграционные контракты

Цель: оформить уже принятые решения в точные machine-readable контракты перед зависимым production-кодом. Продуктовое согласование завершено; не запрашивать повторно подтверждённые DEC. Зависимости: подготовленная документация.

- [x] Отразить принятый opaque Meet grant/current verify/identified subject/unchanged Manager/private ingress в OpenAPI и host integration contracts; библиотека имеет room scope и доступна только в активном call.
- [x] Взять baseline из backend-architecture §2.1: повторно проверить remote heads/релиз SDK/deployer image pins; фиксировать точные refs/commit/artifacts в implementation PR. Использовать integrated dev Meet/Manager/Registry/frontend-sdk и main StreamAPI/Java SDK/deployer, а не более старую default branch. Сохранить Quiz UI из feat/quiz-frontend при объединении с актуальным plugins/main. Ни новая feature branch, ни дата commit сами по себе не означают включение в baseline.
- [x] Зафиксировать SDK contracts: Java SDK1.1.0 и обязательный frontend SDK с новым secure getLaunchContext; сохранить уже работающий getLaunchParams и parent-source check. В текущем контракте LaunchParams.call.id=Room.sid, session.id=participant.identity; новый context добавляет отдельные roomId/runtimeCallId. Использовать существующие Meet/Manager activate/deactivate, фактический deactivate payload без requestId. Соблюдать EXT-01–EXT-07 и DEC-17: небольшие plugin integration изменения backend Meet допустимы, OpenVidu/LiveKit core и Manager source не меняются.
- [x] Оформить принятые Q-03–Q-08/Q-13/Q-14: speakers+moderators, persisted room templates, независимый run, exact/partial grading, reveal, deadline catch-up, cancellation, PostgreSQL и совместимый JSON. Повторное продуктовое согласование не нужно.
- [x] Включить принятые limits1MiB/1000 вопросов/100 options/200-4000-1000 chars/1–86400s и gate10 calls×30 participants; run retention24h после call end, templates до удаления. Artifact/version/network/backup checks остаются инженерными задачами.
- [x] Распределить задачи endpoints Meet/frontend-sdk/deployer между implementation PR по EXT; scope внешних изменений уже согласован DEC-01/17. Ограничить backend Meet существующим контуром plugin routes/controllers/services и tests, без переписывания общей авторизации/медиа. Не объявлять quiz production-ready до проверки platform dependency.
- [x] Синхронно обновить ADR/Q и контрактные таблицы всех документов по принятым решениям. Сохранить исходные PDF формулировки и REQ IDs без переписывания под решения.
- [x] Создать при реализации versioned OpenAPI для browser API и JSON schemas для definition/events/host assertions; включить examples valid/invalid без секретов. Созданы contracts/v1 и contract tests; semantic guards, невыразимые JSON Schema, остаются в архитектуре и host-integration.md.

Изменения: versioned contracts/resources и актуализация технических деталей по принятым DEC. REQ:001–040 и TECH/DEC. Проверка:9 UC, room library, moderator answer, identified reconnect. Gate: implementation contracts соответствуют уже принятой архитектуре; нет новых продуктовых блокеров.

Фактические артефакты: [browser.openapi.json](../contracts/v1/browser.openapi.json), [host.openapi.json](../contracts/v1/host.openapi.json), schemas/examples/policies/pins и [host-integration.md](../contracts/v1/host-integration.md). Девять UC, библиотека, moderator answer и identified reconnect сверены. Уточнения cohort/retention/control/performance внесены без пересогласования DEC.

### E1. Создать воспроизводимую сборку и минимальный runtime

Цель: Java25/Boot сервис с PostgreSQL и будущим frontend packaging. Зависимости:E0 (Q-08/Q-09/Q-12).

- [x] Создать `backend/settings.gradle.kts`, `build.gradle.kts`, wrapper9.8.1 и `gradle/libs.versions.toml` по форме attendance, без зависимости на attendance classes.
- [x] Настроить Java25/Boot4.1.1 baseline/Gradle9.8.1; JDBC/validation/security/Flyway/actuator/test по BOM, pluginsdk:plugin-sdk:1.1.0; проверить gRPC/protobuf compatibility и package access. Для opaque grant достаточно starter-security+MeetContextClient/filter, JWT/JWKS/JOSE stack не добавлять. Quiz не подключается к Redis Meet.
- [x] Создать `PluginQuizApplication`, typed configuration и fail-fast проверки; production не запускается без DB/host verify trust settings. Secret values не входят в config dump.
- [x] Настроить PostgreSQL17 test/dev database и Flyway, отдельную app role; не использовать таблицы Manager или Meet как собственные.
- [x] Закрепить обязательный frontend-sdk из baseline §2.1 для E1 (secure выпуск EXT-01 — отдельная задача E2 по §1): точные package name/build version/source commit или CI artifact из этого commit, без зависимости от расположения каталогов. Metadata0.1.0 не различает старые ветки и актуальный dev. Проверить текущий dev release/publish workflow; интегрировать npm ci/test/build, dist→static. Production mock/stub запрещён. Учесть gRPC native access на Java25 как attendance.
- [x] Добавить StreamAPI SDK target/TLS CA/metadata allowlist/connect timeout и credential encryption key/keyId в typed configuration; secrets/registry tokens не попадают в Git и логи.
- [x] Ввести health/readiness с DB/migrations и singleton advisory fence; lifecycle jobs/API не запускаются на втором процессе. Не держать fence connection в общем pool с возможностью возврата.
- [x] Настроить общие ProblemDetail/correlation ID, no-store, bounded executors/pool, graceful shutdown.

Изменения: новый backend module/build/resources; frontend SDK dependency/config; CI supply. REQ:020,024–027,034; TECH-01/02. Тесты: Java25 clean build, resolution реального Java SDK, packaging реального frontend SDK, config fail-fast, DB/migrations smoke, second instance fence. Gate: clean CI с обоими SDK, без production stubs. Результат: запускаемый каркас с необходимыми зависимостями.

Фактически пройдены: clean registry resolution в пустом Gradle cache; npm ci/test/Vite build;8 Java +1 PostgreSQL test,12 frontend/contract tests и9 upstream SDK tests; app role без DDL; миграция/restart/readiness; второй context/fence loss; jar contents/native access; одинаковый SHA256 при повторной сборке. Удалённый [clean CI](https://github.com/dwspurpleteam/plugins/actions/runs/48665597286) завершился success, включая packaging/reproducibility; gate E1 закрыт. Точные команды и evidence — [отчёт E0/E1](e0-e1-report.md).

### E2. Реализовать доверенную активацию и host context

Статус 13.12.2026: E2 завершён по универсальному secure context v2. Оба production SDK настоящие; Manager/Registry/StreamAPI/Java SDK/core/Attendance source не изменялись. Результаты реального запуска и изоляции — в implementation-progress.md; исходный отчёт E2 сохранён как история.

Цель: связать текущего пользователя/call/activation с API. Зависимости:E0; интеграция с runtime E1 до завершения этапа.

- [x] Meet backend: generic launch-context, общий room-member access helper, existing TokenService/schema/current participant, LiveKit Room.sid и ACTIVE activation выбранного plugin/version/registry. Subject/role не принимаются из body.
- [x] Meet: current membership/role/epochs/revocation, 256-bit opaque grant TTL≤5min и срок source session. Hash/TTL в existing Redis; binding plugin/activation/room/call/session/subject/audience/selection; каждый verify проверяет текущий доступ без положительного межзапросного cache. Meet выдаёт платформенные facts; identified admission, quiz permissions и eligibility принадлежат QuizAccessPolicy. Основной токен не передаётся плагину.
- [x] Meet service roster/lifecycle адресуются activationId, проверяют scoped service principal и Manager ownership; roster требует ACTIVE, lifecycle поддерживает собственный STOPPED после route cleanup. SID берётся от Manager; unknown/404/outage не означают ENDED. Монотонный observation counter и минимальные платформенные roster facts сохранены. Реальные private TLS/ACL и публичные deny проверены.
- [x] Выполнить EXT-01 в `frontend-sdk`: добавить versioned getLaunchContext/types/messages/validator, origin/nonce/MessageChannel, refresh, destroy/disposal, legacy compatibility tests. Существующий parent-source check сохранить; новое auth API пока отсутствует, номер metadata0.1.0 не означает его готовности.
  Transport/getLaunchContext/refresh/disposal реализованы; 19 SDK тестов проходят, Ubuntu CI и
  публикация 0.1.0-build.22.1 успешны. Legacy API/bridge сохранены. Host и сквозные проверки E2
  продолжаются; актуальные cross-repository pins и gates — [implementation-progress.md](implementation-progress.md).
- [x] Выполнить EXT-02: расширить существующий `PluginIframeWindowComponent.onMessage`, уже отвечающий на PluginGetLaunchParams и проверяющий конкретный iframe/current context. Добавить новый SDK protocol, origin/nonce/MessageChannel/activation binding, выдачу/refresh grant и disposal. Сохранить legacy call.id=Room.sid и не пересылать room-member token/activationSecret. Отдельный credential bridge внутри quiz вместо SDK запрещён.
- [x] В quiz добавить LaunchPrincipal, MeetContextClient, LaunchAuthenticationFilter/SecurityFilterChain: bearer opaque grant→service verify на каждый request; path binding, identified access, current role. Same account/personal link в новом сеансе восстанавливает subject; общий anonymous получает403 QUIZ_IDENTIFICATION_REQUIRED. Main Meet token/LiveKit API secret остаются в Meet.
  Реализованы отдельные LaunchPrincipal/MeetContextClient с unit test; wiring/filter/CORS/security
  integration и HTTPS fixture tests ещё не завершены. Production endpoints остаются закрытыми.
- [x] Реализовать `ActivationService` и `/control` compatible activate payload. Отсутствие operation=activate; неизменный binding idempotent, другой call/version rejected. Commit STARTING+encrypted SDK credential, вне transaction открыть SDK и дождаться onConnected; перед ACTIVE повторно проверить status/generation под lock, ACK в budget4s при manager5s. При timeout503; retry не создаёт вторую подписку. Initial STARTING/control recovery не требует host user identity.
- [x] Принять уже существующий Manager deactivate payload без requestId: schemaVersion/operation/activationId/callId/pluginId/requestedBy/activationSecret. Idempotency по activationId+operation с постоянным binding и secret fingerprint. Под lock STOPPED/CANCELLED, отменить startup/recovery через generation и закрыть SDK вне transaction. Если stop доставлен до activate — persisted STOPPED tombstone; поздний activate не возрождает activation. Проверить duplicate stop, stop во время onConnected и restart. Новые поля/endpoint/изменения Manager не требуются.
- [x] Создать production `SdkCallEventSource` через PluginClient.builder(...).activation(...).build()/subscribeEvents и `ActivationSubscriptionRegistry`. Filter: participant.joined/left/connection_aborted/reconnecting/reconnected/kicked и call.ended; никаких прямых production gRPC stubs вместо SDK.
- [x] Проверить TLS через default SDK channel/JVM truststore: текущий Builder не имеет custom CA/client-cert/timeout setter; не проектировать вызовы отсутствующих методов. Startup timeout — ожидание callback в application, не gRPC builder option. Manager не меняется; control защищается private routing/ACL/HTTPS ingress в EXT-05.
- [x] Обработать EventListener.onConnected/onDisconnected/onFailed и Subscription.completion/close; bounded callback queue/coalesced reconciliation; disconnect не теряет Answer и не даёт прав, call.ended вызывает подтверждающую host сверку. SDK собственный reconnect и supervisor после terminal failure не создают retry storm.
- [x] Сохранять activationSecret только AES-GCM ciphertext+nonce+keyId с AAD activation/call; master key вне БД через secrets. Определить rotation и ошибку восстановления при недоступном key.
- [x] EXT-05: private routing/ACL/HTTPS ingress закрывают control без публичного обхода app prefix/порта. Plugin Manager и HttpPluginActivationNotifier не меняются; mTLS client не нужен. Существующий HTTPS control URL должен пройти Registry schema, TLS server certificate проверяется existing client.
- [x] CORS для opaque Origin:null на static/API, OPTIONS/Authorization/Content-Type/methods, без credentials. В production запретить demo role/context path.
- [x] Хранить полный roster как derived projection, помечать partial/stale seed, исключать служебные identities по host contract, не превращать его в ACL cache. Применять host versions монотонно, отклонять запоздавшие старые snapshots. Control не содержит roomId — разрешать его только через доверенный host, хранить registryId/control fingerprint.

Изменения: quiz platform/configuration/ControlController/credential store; frontend-sdk EXT-01; Meet EXT-02/03; deployer EXT-05 и compatibility check неизменённого Manager EXT-04; activation/credential migrations поставить совместным срезом E1/E3. REQ:003,004,028–031,034,037; TECH-01/02. Тесты: настоящий SDK через gRPC fixture (credentials/filter/callback/close/timeout), encrypted credential roundtrip, launch SDK legacy/new protocol/malicious sibling/refresh, wrong-scope/revoke/role downgrade/current call replacement, invalid control caller/binding, Origin:null. Gate: оба SDK содержательно работают в platform integration; нет production fake/direct bypass; speaker не может подделать moderator, ACTIVE control не подтверждается без первого SDK connection. Результат: безопасный SDK интеграционный фундамент.

### E3. Домен, схема PostgreSQL и подготовка Quiz

Цель: сохранять валидные DRAFT/READY из UI и import. Зависимости:E1, утверждённые authoring rules E0; API security E2 к завершению.

- [x] Создать domain Quiz/Question/Rules/AnswerPolicy/GradingPolicy и enum states, не Spring entities с сериализацией ключа напрямую.
- [x] V1/V2/V3: activation/credential/member, quiz_template(room_id,state,definition_json JSONB,version), quiz(snapshot/source_template_id nullable/source version), questions/options/cohort/answers/selections/receipts. Template не FK к activation и не каскадирует с run cleanup; run copy неизменна при edit/delete template.
- [x] Ввести `CommandReceipt` primitives: request hash canonicalization, unique scope, stored outcome; activation→quiz lock order; TransactionTemplate/DomainResult для commit-before-HTTP-error.
- [x] Реализовать отдельно partial DRAFT validation и strict READY validation, `AuthoringDefinitionInput` с опциональными полями/IDs и `ImportDefinitionInput` с индексами; format явно различает их. Некорректная структура/лимиты не допустимы даже в DRAFT; обязательные поля можно заполнить позже. SQL nullability согласовать с DRAFT, full guards выполняются при READY.
- [x] Реализовать validate/import mapping legacy indexes→server IDs, mode/reveal mapping, schemaVersion/defaults/warnings. Пустой correct допустим без автопроверки; file size/строки/nesting ограничены.
- [x] Создать POST A/quizzes, GET/PUT Q/definition, POST Q/ready, POST A/quiz/validate, GET Q/export. Ready direct import сохраняется атомарно; validation error не оставляет READY.
- [x] Зафиксировать READY edit policy, optimistic controlVersion, immutable after START. Export не меняет READY/stateVersion и не содержит ответов/credentials.

Компоненты: `domain/`, `application/QuizService`, JDBC repositories, authoring DTO/controllers, resources/db/migration. REQ:001,002,005,007,014,017–019,029,034,037; Figma manual/import/export. Тесты: валидный/ошибочный JSON по всем полям, no-key, single/multiple, mapping/roundtrip export, DRAFT→READY, concurrent create/edit, foreign IDs, constraints/migrations с PostgreSQL17. Gate: сохранение/повтор create/reload/export устойчивы; invalid import не создаёт запускаемую Quiz. Результат: подготовленная викторина без runtime answers.

Дополнительный обязательный срез E3 — библиотека комнаты (DEC-11/13):

- [x] TemplateService/TemplateRepository и L=A/library/templates: list/get/create/update/delete/export с current moderator/identified active call ACL и roomId из проверенного контекста. Межкомнатный доступ запрещён, личной библиотеки/вне-call страницы нет.
- [x] DRAFT/READY template, authoring shape JSONB, version/expectedTemplateVersion и requestId receipts. Список cursor/limit≤50, определение/ключ только M. Шаблоны живут до явного удаления, не очищаются по24h run retention.
- [x] POST A/quizzes допускает ровно один источник definition либо templateId+expectedTemplateVersion. READY template той же room копируется атомарно в независимый run с новыми question/option UUID; edit/delete template не меняет READY/RUNNING/COMPLETED run.
- [x] Тесты: общий template в следующем call той же room, foreign room403/404, participant запрет ключа, два moderators редактируют одну version, delete при запущенном run, idempotent retry, no template cascade при cleanup activation. Gate E3 включает библиотеку, это не future enhancement.

### E4. Ручной жизненный цикл и версии

Цель: один общий ход вопросов с проверенными moderator commands. Зависимости:E2/E3.

- [x] Реализовать `START`, `CLOSE_QUESTION`, `NEXT_QUESTION`, `FINISH` в QuizService с expectedControlVersion/questionId.
- [x] START атомарно открывает первый вопрос, снимает edit permission; NEXT возможен после CLOSED, после последнего завершает Quiz; FINISH закрывает OPEN и завершает в любой момент RUNNING.
- [x] Разделить controlVersion/stateVersion, safe error outcome и receipt повторов; чужие question/options не допускаются.
- [x] Сохранить openedAt/closedAt/closeReason/endReason; NOT_OPENED при раннем finish не считаются отвеченными/закрытыми вопросами.
- [x] Повторный запуск: новый quizId после терминального, «К панели» не очищает чужой завершённый экран и не перезапускает старую Quiz.

Компоненты: lifecycle policies, command DTO/controller, repositories. REQ:006,010,015,017,022,029,031,032,037. Тесты: полная таблица переходов, два moderator commands с одной version, retry same/different body, START twice, finish против next, новый Quiz после completed. Gate: в БД максимум1 OPEN, запрещённые переходы дают определённый409 и актуальную безопасную версию. Результат: MANUAL runtime без сети realtime.

### E5. Приём ответов, идемпотентность и конкурентность

Цель: корректно учитывать последний принятый ответ каждого участника. Зависимости:E4 и стабильный subject/host verify E2.

- [x] Создать `AnswerService`/AnswerController; subject только из principal, IDs проверяются в activation/quiz/question scope.
- [x] В короткой транзакции lock activation→quiz→question/answer; receipt check раньше state guard, decisionTime после lock, expectedAnswerRevision.
- [x] Реализовать first submit/replace allowChange, запрет no-change, множество optionIds, nonempty/single guard; запись answer+selections+receipt+versions атомарна.
- [x] Cohort включает identified speakers и moderators; late join admission до insert Answer под lock, leave не уменьшает численность. Тот же проверенный аккаунт/персональная ссылка на другом устройстве восстанавливает subject/answer. Moderator проходит те же answerRevision/allowChange guards, сохраняя права key/stats.
- [x] Определить hash mismatch409, duplicate ACK после close/finish, bounded retries только для технических ошибок и того же requestId; никакого ACK до commit.
- [x] Для state rejection после deadline catch-up вернуть DomainResult, не откатывая автоматический переход; интеграция timer в E8.

Компоненты: answer/cohort repositories, policies, receipt service, DTO. REQ:004,005,011,012,016,021,023,028,031–033,036,038. Тесты: simultaneous N users, two tabs same revision, duplicate after lost ACK, replaced selections remove old votes, wrong option's question, answer vs close/finish, lock timeout/retry. Gate: one accepted row per subject/question, counts не растут от дубликатов, невалидные/отклонённые ответы не меняют распределение. Результат: надёжный ответ с реальными identity.

### E6. Безопасные снимки, агрегаты и итоги

Цель: дать frontend достаточные данные без раскрытия скрытого. Зависимости:E5.

- [x] Реализовать `QuizQueryService` и GET A/state, Q/results, read-only REPEATABLE READ для согласованной версии/агрегатов.
- [x] Выделить Participant/Moderator DTO; не отдавать domain entities/полное QuizDefinition участнику. DRAFT/READY безопасны; future questions/keys исключены. M получает global stateVersion, P — viewVersion(controlVersion,own current answerRevision), без roster counts/freshness; проверить, что по версиям нельзя считать чужие ответы.
- [x] Implement expected/answered/pending и optionCounts; correct/partial/ungraded stats по утверждённым формулам, only accepted answers. No-key даёт null correctness.
- [x] Implement ownAnswer/revision, allowedActions, closeReason, serverTime/deadlines, feedbackHistory последних5 закрытых вопросов с historyPage и GET Q/feedback-history cursor/limit≤20 для более ранних страниц для AFTER_QUESTION при auto-next/reconnect, включая text/choiceType/options для понимания старых IDs без локального кэша; own answers без чужих данных.
- [x] Принятые reveal policies: AFTER_QUESTION только после общего close (даже allowChange=false), AFTER_QUIZ только COMPLETED, NEVER скрывает обычному участнику key/grade/score. Moderator сохраняет привилегированный доступ и own answer; CANCELLED не раскрывает новые ключи.
- [x] Итоги per-question и общие counters, NOT_OPENED/UNANSWERED отдельно; personal grade/percentage по согласованному Q-04/Q-06; moderator получает keys только в своей проекции.

Компоненты: query repository/SQL, projection builders/DTO, results controllers. REQ:003,011–017,020,022,026,030,035,038–040. Тесты: raw HTTP payload assertions по каждому role/reveal/state, repeatable-read race, multiple counts>answered, no-key, partial/skip/early finish, late join cohort и history after missed hints. Gate: все поля текущего UI имеют договорённый DTO, correct не присутствует в запрещённом payload; реальные агрегаты воспроизводимы по БД. Результат: REST vertical slice с приватными итогами.

### E7. SSE и интеграционный MANUAL MVP

Цель: синхронизировать реальные независимые UI без дополнительной инфраструктуры. Зависимости:E6.

- [x] Создать EventController/NotificationHub/StreamSession, fetch SSE invalidation envelope. Subscribe-before-sync, heartbeat/expiry/reauth, bounded queues/coalescing, cleanup/error close.
- [x] Публиковать только afterCommit; не отправлять keys/selection/identity/результаты в multicast. M получает все hints activation, P только общие переходы и собственные answer changes с viewVersion/per-stream sequence. События — hints, не durable event log; reconnect всегда GET snapshot.
- [x] В frontend создать api.ts/stream client/useQuizSession (имена уточняются при реализации): bearer credentials:'omit', no-store, timeout/AbortSignal, SSE chunk parser, requestId retries; version ordering по quizId/stateVersion для M и quizId/viewVersion для P. Не применять старый ACK к другому вопросу; при смене role/scopes/context сбрасывать generation, serverTime обновлять независимо от business version.
- [x] Production adapter обязательно использует frontend-sdk: init/getLaunchParams для UI, новый getLaunchContext для grant, повтор этого метода для refresh, destroy при unmount. Без поддержки secure protocol — явная ошибка, а не fallback на query role. Нет отдельного postMessage credential bridge quiz. sessionStorage/full-key/transition не authority, demo отделён; actual role проверяется backend.
- [x] Подключить Setup/Moderator/Participant к authoring/commands/answers/state/results, actual Stats, pending/error/retry, selection reconciliation. Continue не вызывает самостоятельный next.
- [x] Setup показывает общую room library, сохраняет manual/import template, позволяет выбрать/редактировать/удалить/export; выбор создаёт snapshot run. Moderator UI содержит собственную AnswerForm и командную панель одновременно, без второго subject/удвоения голосов. Anonymous видит понятный запрет Quiz и путь входа с аккаунтом/персональной ссылкой.
- [x] Реализовать reconnect/visibility sync, periodic GET5s, fallback polling1s+backoff при SSE outage; refresh launch token через frontend-sdk.getLaunchContext(). Проверить SDK call.id=runtimeCallId=Room.sid и отдельный roomId=room.name; identity не подменяет подтверждённый subject.
- [x] Провести manual-mode E2E двумя независимыми browser contexts через текущий sandbox и proxy, затем несколько call/activation.

Компоненты: realtime package, frontend SDK adapter/hooks/models, host integration. REQ:003,011,012,015,016,020–024,030,034,035,038; TECH-01/02. Тесты: real HTTP streaming/reconnect/auth expiry, lost hint/stale responses, Origin:null, SDK refresh/dispose и platform event→Java SDK→host reconcile, call isolation. Gate **MVP**: доверенный moderator/participant ведут MANUAL с обоими реальными SDK, корректными live counts/итогами и измеренным≤1s в согласованной среде. Timers/recovery/operational gates остаются обязательными.

### E8. Серверные таймеры и гонки на границе срока

Цель: завершение/auto-next определяет сервер. Зависимости:E7.

- [x] Создать TimeSource с production PostgreSQL clock_timestamp и управляемым test временем; не брать транзакционный now до lock wait.
- [x] Реализовать GLOBAL deadline с самого START; CLOSE не приостанавливает, NEXT не сбрасывает; deadline завершает даже при CLOSED.
- [x] Implement QUESTION deadline per open, автоматический close+next/end в одной transaction; manual close снимает deadline, NEXT начинает новый.
- [x] Создать DeadlineWorker250ms с due indexes, bounded batches и lock order; повтор job и stale scheduler task безопасны. Request path catch-up применяет тот же алгоритм перед guards/read.
- [x] Поддержать накопленные deadline transitions по исходной шкале и причины TIME_EXPIRED; feedbackHistory предотвращает потерю разрешённой информации после auto-next.
- [x] UI показывает countdown с serverTime/RTT offset, disables pending expired submit предварительно только для UX; authoritative409 обрабатывает сервер. Client tick не меняет phase/index.

Компоненты: DeadlineWorker, domain transition rules, query snapshot timestamps, UI timer. REQ:007–009,015,020,022,027,032,040. Тесты: t−1/t/t+1, answer waiting on lock past deadline, scheduler vs command/finish, multiple missed periods, last timer, total timer in CLOSED, allowChange simultaneous timeout, wall clock differences clients. Gate: ни один поздний новый ответ не принят, QUESTION автоматически переходит независимо от browser/moderator presence. Результат: все три режима PDF.

### E9. Recovery, lifecycle, очистка и наблюдаемость

Цель: корректно переживать restart/outages и не копить ресурсы. Зависимости:E8.

- [x] Startup: singleton fence, Flyway, load nonterminal activation/quiz, decrypt activation credentials, восстановить SDK subscriptions вне transactions, catch-up deadlines и reconcile current call/activation в Meet. onConnected всегда инициирует полный roster из-за отсутствия replay; stale dependency→degraded, не новая пустая Quiz.
- [x] Проверить SDK terminal failure/retry exhaustion, закрытие/повторное создание client с bounded backoff, отсутствие двойных subscriptions/control retry; закрыть Subscription/PluginClient на call end/stop/shutdown. При недоступном encryption key — явный blocked recovery без потери PG truth; проверить key rotation и restore backup с отдельным key provisioning.
- [x] Confirmed call/activation ended→STOPPED/CANCELLED: атомарно закрыть OPEN с причиной, зафиксировать cohort, снять deadlines, увеличить версии; answers/receipts сохраняются на retention, unknown host state не означает cancel. Переиспользовать существующие Meet/Manager deactivate и Quiz receiver E2; добавить recovery tests повторов/late activate/STOPPED tombstone и остановки во время SDK startup. Не реализовывать новый stop endpoint платформы.
- [x] Выход moderator не останавливает таймер, другой current moderator может продолжить; MANUAL остаётся ждать, UI объясняет это.
- [x] Implement retention run/answers/receipts24h после подтверждённого call end, без шаблонов; orphan policy, batched deletion в общем lock order, без удаления active неизвестного call по возрасту.
- [x] Metrics/logging/error policy: accepted/rejected/duplicate и context IDs без answer/key/grant/activationSecret; deadline lag, host/roster stale, SDK connected/degraded/retry count/terminal failures, stream leaks, DB waits; readiness/graceful shutdown.
- [x] Ограничить active calls, body, stream/queue/executor/pool/token buckets, cleanup памяти. Fail503 при DB/host outage; никаких «временных» ACK/очереди ответов в RAM.
- [x] Документировать backup/restore, RPO/RTO, runbook stuck/degraded activation, fences и восстановление после потери DB.

Компоненты: recovery coordinator, roster/lifecycle worker, retention service (без удаления templates), metrics/config/runbook. REQ:015–017,023–027,031,032,040. Тесты: process kill до/после commit/до ACK, тот же PG после restart, overdue timers, DB503, Meet503/revocation, host call SID replacement, second instance, cleanup race/receipt retry horizon, shutdown streams. Gate: committed answers восстановлены, no duplicate votes, UI понимает terminal/degraded, нет resource leaks при reconnect. Результат: эксплуатационная надёжность выбранного решения.

### E10. Полная UI интеграция, CI и deployment

Цель: воспроизводимо доставить все согласованные сценарии в настоящий Meet. Зависимости:E9.

- [x] Завершить frontend gaps FE-01–16/CON-01–14: server field errors JSON, authoring draft/ready, actual multiple stats, percentages, time-expired/cancelled, hidden results, reconnect, SDK token refresh и identifier mapping, disabled pending commands, export.
- [x] Проверить соответствие всем Figma screen IDs; поправить copy обязательности ключа/момента reveal/Continue/лимитов по E0, не следовать противоречащему mock молча.
- [x] Создать Dockerfile non-root Java25, immutable GHCR image и отдельный workflow quiz по образцу `.github/workflows`; tests+jar перед image. Публикация branch image проверена; deployment автоматически не запускается.
- [x] Добавить валидный manifest1.1 с frontend/health/private control, frontend/backend sdk-version, media.input/output=[] и непустым `backend.events.available-event-types` строго под SDK filter E2. `backend.actions` не добавлять: sendEvent не нужен. Registry schema1.1 уже поддерживает входящие events и backend.actions; actions не запрашиваются из-за отсутствия необходимости, а не ограничения схемы. Менять Registry не требуется. Validation fixture для versions/events/control URL.
- [x] В deployer выделить database/role/secrets/one replica, StreamAPI target/network/TLS, credential encryption master key/keyId; reverse proxy app prefix/static/CORS, SSE no buffering/timeouts и private control network boundary. Закрыть публичные admin/control пути, не кэшировать API.
- [x] CI получает реальный frontend SDK утверждённой secure версии и Java SDK1.1.0 из GitHub Packages, фиксирует dependencies, выполняет Java25 checks+SDK adapter/contract tests+frontend tests/build+PG integrations. Testcontainers requires Docker; publish reports без sensitive payload.
- [x] Stage smoke через HTTPS: activation create→ACTIVE→iframe launch→quiz→answers→timer→results→reconnect. Browser два пользователя, в том числе server-issued moderator и speaker.

Компоненты: plugin Docker/manifest/workflow, deployer service/NGINX/DB grants, frontend final changes, operational docs. REQ:001–040 по интеграции, все Figma additions. Тесты: schema/manifest, path rewriting, Authorization forwarding, static ES modules with Origin:null, SSE heartbeat through proxy, malicious/unauth callers, packaged JAR startup. Gate: clean stage install без ручного файла SDK/role hacks, endpoints под правильным prefix, no public control bypass. Результат: кандидата можно передавать на полную приёмку; production publish/deploy требует отдельного разрешения будущей задачи.

### E11. Полная приёмка и передача

Цель: доказать покрытие всех требований, закрыть существенные риски. Зависимости:E10.

- [ ] Выполнить AC-001–040 в согласованной среде и сохранить evidence/тест-отчёты, сопоставленные REQ.
- [x] Проверить9 UC, все role/reveal/timer combinations, несколько simultaneous calls, late join/leave/reconnect и другого moderator.
- [ ] Выполнить concurrency/fault/security suites и нагрузочный профиль Q-09; зафиксировать measured capacity/latency/ограничения одной реплики. Не обещать безусловную≤1s при outage.
- [x] Проверить privacy по текущим правам: обычный participant не получает скрытые ключи/чужие ответы, moderator имеет принятый привилегированный доступ. Проверить grant expiry/revocation, идентификацию без anonymous, control ingress и отсутствие secret/answer logs.
- [x] Отдельно принять TECH-01/02: dependency resolution без stubs; реальные Java SDK subscribe/callback/reconnect/close; frontend SDK getLaunchParams/getLaunchContext/refresh/destroy; host protocol compatibility и раздельные roomId=room.name/call.id=Room.sid. Проверить SDK1.1.0 не обходится direct gRPC, frontend SDK не заменяется собственным bridge плагина.
- [x] Проверить clean build, migration upgrade, restart восстановление, backup restore, cleanup и отказ второго экземпляра; актуальность runbook/config defaults.
- [x] Обновить документы: только фактически подтверждённые статусы, закрытые Q с решением/датой, оставшиеся риски. Не считать Medium требования необязательными.
- [ ] Передать reviewable change set с результатами проверок; согласование публикации/production deployment выполнять отдельно в границах будущего разрешения.

Компоненты: acceptance evidence, final docs/runbook, fixes найденных defects. REQ:001–040. Gate: все AC пройдены либо явно согласован изменённый requirement, нет незавершённых security/integration работ и проверок, известны capacity и recovery limits. Результат: готовая к утверждённому запуску реализация, все исходные требования покрыты.


## 3. Матрица трассировки исходных требований

Наборы проверок: DOMAIN (unit), DB (PostgreSQL), API (HTTP/security), RACE (concurrency), STREAM (real HTTP), HOST (platform contract), E2E (browser), FAULT (recovery/outage), PERF (нагрузка). Ниже указаны фактические suites и незакрытая platform acceptance. Последние результаты и commits — в implementation-progress.md.

| REQ / AC | Architecture | Stages | Check | Local evidence | Acceptance |
|---|---|---|---|---|---|
| 001 | Quiz authoring/binding | E2–E3,E10 | API create + E2E manual | AuthoringPostgresTest; browser-integration | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 002 | Question/options/optional key validation | E3,E6 | DOMAIN/DB/API input | DefinitionParserTest; AuthoringPostgresTest | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 003 | Participant safe projection/iframe | E2,E6–E7 | API raw payload + E2E two users | ProjectionPostgresTest; StreamPostgresTest; browser | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 004 | Host subject→Answer | E2,E5 | HOST stable ID + DB ownership | LaunchAuthenticationFilterTest; Meet quiz-host integration; AuthoringPostgresTest | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 005 | allowChange/last accepted/revision | E3,E5 | DOMAIN/RACE replace | AuthoringPostgresTest concurrent revisions | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 006 | START/CLOSE/NEXT/FINISH | E4,E7 | DOMAIN matrix + E2E | AuthoringPostgresTest; browser | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 007 | MANUAL/GLOBAL/QUESTION | E3,E8 | DOMAIN mode config | TimersPostgresTest; browser QUESTION | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 008 | GLOBAL deadline/end | E8 | RACE deadline + DB final counts | TimersPostgresTest GLOBAL closed/boundary | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 009 | QUESTION auto-next/last end | E8 | DOMAIN/FAULT no browser | TimersPostgresTest downtime/last; browser QUESTION | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 010 | Early FINISH | E4,E8 | RACE finish/answer | AuthoringPostgresTest early finish; TimersPostgresTest | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 011 | expected/answered/pending/distribution | E5–E7 | DB/E2E/PERF | ProjectionPostgresTest; browser | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 012 | accepted-only aggregates/replace/reject | E5–E7 | DB/RACE rejection unchanged | AuthoringPostgresTest; ProjectionPostgresTest | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 013 | Moderator per-question/final summary | E6,E10 | API/E2E no-key/early finish | ProjectionPostgresTest; browser final | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 014 | AFTER_QUESTION/AFTER_QUIZ/NEVER | E3,E6,E10 | API payload privacy matrix | ProjectionPostgresTest role/reveal matrix | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 015 | waiting/open/accepted/expired/completed | E4,E6,E8–E10 | E2E closeReason/history | TimersPostgresTest; browser expired history | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 016 | Snapshot ownAnswer/retry | E5–E7,E9 | STREAM/FAULT reconnect | StreamPostgresTest; API retry tests; network-smoke | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 017 | DRAFT/READY/RUNNING/COMPLETED/conditional CANCELLED | E3–E4,E9 | DOMAIN/DB transition invariants | AuthoringPostgresTest; LifecycleMaintenancePostgresTest | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 018 | JSON validate/import | E3,E10 | API invalid/valid + E2E | DefinitionParserTest; contract tests; browser import | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 019 | UI pre-start authoring | E3,E7,E10 | E2E draft/ready/export | AuthoringPostgresTest; editor ID tests; browser library edit | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 020 | ≤1s healthy aggregate target | E6–E7,E10–E11 | PERF commit→browser | platform-load.mjs; real platform + production DOM | PASS: actual1x30/90 samples; upper p95=524ms,max778ms; CI49144115903 |
| 021 | Delivery duplicate cannot inflate | E5 | DB/RACE receipt | AuthoringPostgresTest; LoadPostgresTest replay | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 022 | Common question/timer/versions | E4,E7–E8 | STREAM/E2E multi-user | StreamPostgresTest; TimersPostgresTest; browser | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 023 | Network failure/ACK retained | E5,E7,E9 | FAULT lost ACK/reconnect | API retry tests; network-smoke SIGKILL/restore | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 024 | Concurrent participants/calls | E5,E7,E11 | RACE/PERF scoped locks | AuthoringPostgresTest; LoadPostgresTest10x30 | PASS correctness/isolation: actual10x30,300 stable SSE,900 answers +900 exact replays; AC020 separate |
| 025 | Context-aware lifecycle/answer logs | E1,E9 | FAULT log capture by outcome | QuizAuditTest; transaction/rollback tests | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 026 | Data minimization/no public answer logs | E2,E6,E9 | API/log negative tests | QuizAuditTest; projections; network-smoke log scan | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 027 | Chosen persisted restart recovery | E1,E3,E9 | FAULT process crash same PG | RuntimePostgresTest; network-smoke SIGKILL/restore | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 028 | Trusted identity | E2,E5 | HOST/API forged body/header | LaunchAuthenticationFilterTest; Meet quiz-host integration | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 029 | Current moderator permissions | E2–E4 | API role downgrade/foreign call | SecurityBoundaryTest; LaunchAuthenticationFilterTest; AuthoringSecurityTest | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 030 | No foreign answers/admin aggregates | E6–E7 | API payload + STREAM no secrets | ProjectionPostgresTest; StreamPostgresTest raw API/events | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 031 | Call/activation isolation | E2,E4–E5,E9 | HOST/RACE multi-call | ActivationPostgresTest; AuthoringPostgresTest; LoadPostgresTest | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 032 | Closed/finished/expired answer rejection | E5,E8 | RACE boundary timestamp | TimersPostgresTest blocked/exact deadline; AuthoringPostgresTest answer/close | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 033 | requestId durable dedup | E3,E5 | DB/RACE duplicate/hash mismatch | AuthoringPostgresTest receipts/hash/replay; network-smoke | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 034 | Initialization context/permissions | E2,E7 | HOST/iframe bootstrap | SDK21 tests; Meet bridge tests; browser fixture | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 035 | Safe current question/time/own status | E6–E8 | API/E2E snapshot | ProjectionPostgresTest; browser | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 036 | quizId/questionId/requestId/selection | E5 | API input allowlist/ownership | AuthoringSecurityTest; AuthoringPostgresTest | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 037 | Moderator commands state+rights | E2–E4 | API/RACE stale command | AuthoringPostgresTest moderator race; SecurityBoundaryTest | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 038 | Aggregate updates event+snapshot | E6–E7 | STREAM/PERF/DB expected count | StreamPostgresTest; browser; LoadPostgresTest | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 039 | Final question/global indicators | E6,E10 | API/E2E final results | ProjectionPostgresTest; browser | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |
| 040 | Server-authoritative timer reflected to all | E7–E8 | STREAM/RACE clock skew | TimersPostgresTest; countdown unit; browser QUESTION | PASS: named layered suites + actual platform boundary; evidence implementation-progress.md (13.12) |

Figma дополнения, не приписываемые PDF: single/multiple и partial feedback —E3/E5/E6/E10; import field errors и UTF-8/export —E3/E10;4/5/80%/hidden personal final —E6/E10; Continue —E7/E10; «нет малого лимита вопросов»/ресурсные пределы —E0/E1/E11. Host/SDK reproducibility —E1/E2. TECH-01 (Java SDK)→E1/E2/E9/E10/E11, TECH-02 (frontend SDK)→E1/E2/E7/E10/E11; это явные требования заказчика. Методы secure frontend context ещё предстоит добавить, существующий0.1.0 не подменять mock реализацией production.


## 4. Контроль согласованности перед каждым merge

- [ ] Меняется поведение — обновлены контракт/ADR/Q и соответствующие REQ/AC tests; исходный PDF текст не искажён.
- [ ] Backend DTO и frontend DTO одинаково трактуют IDs/versions/reveal/timestamps/cohort.
- [ ] Любой mutation аутентифицирован, проверяет binding/state, атомарен и повторяем по receipt.
- [ ] Внешние вызовы/SSE sends отсутствуют под DB lock; общий lock order соблюдён.
- [ ] Новые state/данные либо восстанавливаются, либо явно эфемерны; нет второго источника истины.
- [ ] Новая инфраструктура не появляется без ADR с измеренной необходимостью.
- [ ] Проведены подходящие изменению checks; успех build/unit не выдаётся за browser/recovery/security acceptance.

После E11 план закрывается фактическими отметками. Локальные suites не заменяют platform acceptance; незакрытые gates сохраняются в implementation-progress.md.

## 5. Доработки вне плагина и зависимости поставки

Проверенная интеграционная база всех компонентов и ссылки на точные commit — [backend-architecture.md](backend-architecture.md), §2.1 (11.12.2026). DEC-17 разрешает небольшие изменения backend Meet в уже изменявшемся контуре плагинов. OpenVidu/LiveKit core остаётся без изменений; Registry, StreamAPI, Java SDK и Manager source не требуют доработки. Готовые launch params и deactivate переиспользуются.

EXT-01/02/03/05/06 поставлены; EXT-04/07 проверены на существующих компонентах. Таблица сохраняет исходную разбивку работ. Текущие generic facts, plugin/audience binding и activation-based object authorization определены согласованной универсальной архитектурой; старые упоминания identified-only roster/global anonymous denial в исходном EXT-03 к Meet не применяются. Quiz самостоятельно ограничивает admission. Точные source/artifact pins и результаты находятся в implementation-progress.md и integration-pins.json. Имеющаяся инфраструктура не заменена новым стеком.

| ID / компонент / необходимость | Где доработать | Конкретный результат и этап | Проверка завершения |
|---|---|---|---|
| EXT-01 — `frontend-sdk`, обязательно | `src/types.ts`, `messages.ts`, `validation.ts`, `bridge.ts`, `sdk.ts`, `index.ts`; `test/{sdk,bridge,validation}.test.ts`, README/build/package metadata | E1/E2: сохранить getLaunchParams и имеющийся parent-source check; добавить versioned getLaunchContext/runtime validation, trusted host origin/nonce/MessagePort/activation binding, refresh и cleanup. В актуальном dev нет grant/role/activation API. Выпустить совместимую новую сборку, закрепить package name/build version/source commit. Не добавлять quiz-specific HTTP client. | Legacy callers совместимы; неверный parent/source/origin/nonce, другой iframe/activation, timeout/unsupported host отклоняются; parse валидирует новые поля; refresh/destroy не оставляют listeners/tokens. Legacy wildcard не переносит credential. |
| EXT-02 — Meet frontend, обязательно | `openvidu-meet/meet-ce/frontend/projects/shared-meet-components/src/lib/domains/meeting/components/plugin-iframe-window/plugin-iframe-window.component.ts`, расширяемый plugin SDK host adapter и specs | E2: расширить уже существующий `onMessage`/PluginGetLaunchParams; сохранить source/current member/current SID проверки и call.id=Room.sid. Добавить новый SDK context protocol; grant получать existing room-member client, связать iframe/activation/call, origin/nonce/MessageChannel, refresh/disposal. Основной токен/activationSecret не передавать. | Реальный frontend-sdk получает прежние params и новый secure context; sibling iframe не крадёт context; wrong activation/current SID rejected; close/role change/grant expiry обрабатываются. Повторная реализация готового legacy bridge не требуется. |
| EXT-03 — Meet backend/typing, небольшое расширение обязательно и разрешено DEC-17 | `openvidu-meet/meet-ce/backend/src/routes/plugin-activation.routes.ts`, `controllers/plugin-activation.controller.ts`, `services/plugin-activation.service.ts`; соседние service-auth verify/roster handlers/tests; existing auth.middleware/request-session/revocation/room-member services | E2: добавить launch-context issuance→scoped opaque grant256-bit/TTL5min/hash в existing Redis; private verify/current role/revocation и full identified roster/version. Account/personal link stable subject, explicit roomId/callId. Переиспользовать текущие room-member проверки. Готовые activate/deactivate, общую auth и OpenVidu/LiveKit core не переписывать; отдельный offline host UI не нужен. Историческая допустимость изменений подтверждена baseline §2.1. | Invalid/expired/revoked/foreign grant rejected; global anonymous denied; same account/link reconnect восстанавливает subject; основной token/LiveKit signing secret не выдан plugin. Diff ограничен plugin integration и tests; существующие activation/deactivation/auth tests проходят. |
| EXT-04 — Plugin Manager, изменение исходников запрещено scope первого этапа | existing `api/ActivationApi.kt`, `api/ActivationResource.kt`, `worker/deactivation/DefaultDeactivationProcessor.kt`, `activation/HttpPluginActivationNotifier.kt`, `domain/Activation.kt` под `src/main/kotlin/ru/itmo/pluginmanager/` | E2/E9: переиспользовать готовые activate/deactivate, secret/route/TLS. `POST /v1/activations/{id}/deactivate` уже существует;202 — принятая остановка, STOPPED подтверждать poll. Quiz реализует существующий control payload, включая отсутствие requestId в stop. Защита пути доставки — EXT-05, без нового mTLS/stop/resume API. | Actual Manager активирует и останавливает Quiz без code diff; retries/stop-before-activate/startup race не возрождают activation; публичный caller не достигает control. Проверить текущий dev image на стенде, не считать непоглощённые native-image patches частью baseline. |
| EXT-05 — deployer/NGINX/secrets, обязательно | новый quiz service по структуре deployer/apps/calls/attendance; deployer/apps/calls/nginx/configs/nginx.conf.tmpl; PostgreSQL provisioning/secrets/CI vars | Java25/one replica, собственная PG database/role, HTTPS control с private routing/ACL без изменения Manager, service credential quiz→Meet, StreamAPI TLS/network, encryption key/keyId. SSE no buffering/timeouts и static/API Origin:null. Existing Redis обслуживает Meet grants, Quiz не получает Redis credentials/client. | Control недоступен публично/из iframe, existing Manager достигает его по HTTPS; SDK connected; grant verify/refresh и restart работают; templates не очищаются run retention. |
| EXT-06 — SDK artifact supply/CI, обязательно | `.github/workflows/` новый quiz workflow и reusable workflow при необходимости; frontend-sdk release/publish pipeline; GitHub Packages permissions для Java SDK | E1/E10: fixed Java SDK1.1.0 и новая frontend SDK secure сборка с точными package name/build version/source commit; npm SDK build требует `--sdk-version`, при публикации также `--package-name`. Обеспечить package credentials/сборку SDK из закреплённого commit, совместимость transitive gRPC/protobuf с Boot BOM. | Clean runner без заранее подготовленных каталогов SDK скачивает/собирает оба настоящих SDK; lockfiles/артефакты воспроизводимы; test reports проверяют adapter+host contract. |
| EXT-07 — `plugin-registry` и `streamapi`, **изменение исходников не требуется** | существующая schema `plugin-registry/src/main/resources/plugin-manifest/1.1.schema.json`, существующие StreamAPI permissions/events | E10: зарегистрировать валидный manifest с sdk-version и backend.events.available-event-types из Java SDK filter, media=[], без actions (schema уже поддерживает их, но Quiz не использует). Разрешить доступ activation к этим event types текущим механизмом Manager/StreamAPI. Это данные/конфигурация, не обязательная правка schema/proto. | Schema1.1 принимает manifest; SDK подписка получает только разрешённые platform events; extra media/actions не запрашиваются. Если тест выявит дефект, отдельный issue с доказательством, а не заранее запланированный rewrite SDK/StreamAPI. |

Порядок внешней поставки: принятые DEC→EXT-01/03→EXT-02→pinned artifacts EXT-06; EXT-05 даёт private control/StreamAPI/service connectivity. EXT-04 — проверка совместимости неизменённого Manager, не задача его доработки. Затем E2/E7 integration/E9 recovery. Mocks допустимы только в тестах, оба production SDK обязательны.

**Java SDK менять не требуется:** публичных builder/activation/subscribeEvents/listener/close достаточно; адаптер, credential store, dedup/reconcile и supervisor создаются в quiz. **Frontend SDK доработать требуется:** существующий API с parent-source check не имеет production launch grant; добавить secure API, сохранив текущие проверки. Ни current SDK, ни planned secure context не заменяют backend role/membership check.

Контроль TECH-01/02:

- [x] Gradle содержит реальный plugin-sdk-java, а production SdkCallEventSource использует его subscribeEvents/callback lifecycle; тест подтверждает platform event→quiz reconciliation.
- [x] Frontend содержит реальный frontend-sdk, а Embedded/production adapter получает context/refresh через его public API и вызывает destroy; отдельного bypass protocol внутри quiz нет.
- [x] Контракт call.id=runtimeCallId=Room.sid, отдельный roomId=room.name и стабильный subject подтверждены actual SDK/Meet contract test; старый вывод о конфликте идентификаторов не используется.
- [x] Все обязательные EXT задачи поставлены/проверены; ограничения доступных SDK отделены от их предлагаемого API.

Ручную проверку выполнять в специально подготовленном тестовом звонке через конфигурацию среды и тестовые аккаунты. Адреса и credentials передаются средствами управления секретами, не хранятся в проектной документации. Ручная проверка не заменяет контрактные тесты и не доказывает соответствие развёрнутой версии исследованным исходникам.

## 6. Зафиксированный scope старта

Блокеры продуктового/архитектурного выбора закрыты в DEC-01–DEC-18. Не возвращаться к вопросам PostgreSQL/реплик, прав moderators, identified reconnect, reveal/grading, deadline catch-up, room library и retention без нового изменения требований. Реальные host/SDK, сеть, функциональные и security-сценарии проверены. Оставшиеся gates E11 перечислены в актуальном checkpoint; не подменять их прежними fixture/clock-offset результатами.

Дополнения заказчика покрываются так: общая room library —E3/E7/E9/E10; moderator answer —E5/E6/E7; identified cross-device subject —E2/E5/E7; opaque Meet auth без Manager diff —E2/EXT-01/02/03/05; шаблон до удаления и независимый run24h —E3/E9; нагрузка10×30 и limits —E1/E3/E11. В MVP библиотека и безопасная авторизация обязательны, timers/recovery завершаются E8/E9 до полной приёмки.

### Autonomous implementation checkpoint

See `implementation-progress.md` for current cross-repository pins and evidence. Java security, activation persistence, actual SDK subscriptions/roster and private control listener are implemented. The listener remains disabled until private ingress is provisioned. E3-E5 backend slices (authoring/library/manual commands/answers) pass local unit and actual PostgreSQL tests, including concurrency. E2 platform/network acceptance and remote Java CI remain pending; E6/E7 are in progress. Original stage acceptance checkboxes remain open until their complete criteria are verified.

Backend implementation checkmarks E3-E6 describe the implemented, locally tested slices. Stage acceptance remains subject to the original test matrices and open platform E2 gates; no E7 MVP/platform acceptance is asserted.

E7 local acceptance checkpoint: real HTTPS sandbox browser fixture + real REST/SSE/PostgreSQL and published frontend SDK passed; JSON snapshot/event contracts checked against actual responses. All Java/PG checks and packaging passed;20 frontend tests passed after stale-response/auth-denial fixes. Full platform/Manager-exclusive topology gates remain open. Scope now continues through E8-E11 per user authorization; no production deployment.

E8 implementation/local verification: TimeSource samples PostgreSQL after row locks; shared catch-up covers commands/answers/queries/roster/250ms worker. Controlled-time PostgreSQL tests cover exact deadlines, waiting answers, overdue periods, GLOBAL closed, manual pause, duplicate/concurrent worker and manual close. Full check+bootJar and21 frontend tests PASS. Timed real-platform browser acceptance remains part of E10/E11.

E9 saved implementation slice: independent lifecycle/retention with PostgreSQL tests, bounded recovery through callback DB failures, key/SDK diagnostic state, START guard, quotas/rate limits, metrics and operations runbook. Local check+bootJar PASS and final timer503 replay regression PASS. Infrastructure503 is not stored as a permanent receipt; a retry with the same requestId can succeed after recovery. Process-kill/backup restore and deployed resilience/load gates remain open.

E11 additional evidence: expanded browser role downgrade/revocation/delayed library/polling fallback and
portable export PASS. Actual300 stream hint readers/privacy PASS; populated V4->V5 migration retained
answer/selection/encrypted credential bytes/keyId. Full platform and full-chain load gates remain OPEN.
