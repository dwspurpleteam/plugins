# Архитектура бэкенда плагина викторин

Обновление E2: серверный Meet EXT-03 реализован отдельно; весь E2 ещё не завершён.
Implementation pin, проверки и оставшиеся gates — [e2-meet-report.md](e2-meet-report.md).

Пути `plugin-quiz/...`, `plugin-attendance/...` и `.github/...` отсчитываются от корня репозитория `plugins`. Записи вида `frontend-sdk/src/...` или `openvidu-meet/meet-ce/...` обозначают имя внешнего репозитория-компонента и путь внутри него; взаимное расположение репозиториев не предполагается. Сокращения `frontend/...` и `backend/...` относятся к каталогу `plugin-quiz`.

Статус: согласованные решения; интеграционная база перепроверена 11.12.2026. E0 и E1 выполнены; clean CI и оставшиеся ограничения в [e0-e1-report.md](e0-e1-report.md). Исходные требования полностью приведены в [requirements.md](requirements.md); UI и Figma: [frontend-analysis.md](frontend-analysis.md); порядок работ: [implementation-plan.md](implementation-plan.md); решения, требующие согласования: [open-questions.md](open-questions.md).

Уточнение заказчика: **backend обязательно использует `plugin-sdk-java`, frontend обязательно использует `frontend-sdk`**. Прежний вариант без Java SDK заменён. Область применения и обязательные доработки вне плагина приведены в §12 и разделе5 плана. Это ограничения TECH-01/TECH-02 задания, а не новые пункты исходного PDF.

## 1. Статус источников и границы решения

Нормативный источник требований — самодостаточный [requirements.md](requirements.md); исходный PDF для реализации не требуется. REQ-001–REQ-040 сохраняют соответствие исходным FR/NFR/SEC/API. Figma изучена через официальный MCP: обе страницы `10:2` (участник) и `19:115` (модератор), все экраны их контейнеров `10:3`, `19:116`, тексты, состояния и нарисованные связи. `get_interaction_context` вернул 0 interactions для обоих контейнеров: последовательности представлены стрелками, это не исполняемый прототип. TypeScript и `backend-contract.md` рассматриваются как фактическая реализация демо и предложение соответственно, не подменяющие реестр требований.

Далее **АР** означает архитектурное предложение. Оно не становится исходным требованием без согласования. Решения согласованы с заказчиком и зафиксированы в [реестре решений](open-questions.md), §6. Блокеров выбора для начала реализации нет; host/SDK integration, миграции и deployment checks являются работами плана, а не поводом повторно согласовывать принятые правила.

Плагин отвечает за подготовку викторины, её правила, единый ход вопросов, приём ответов, агрегаты, личную обратную связь и восстановление подтверждённого состояния. Meet отвечает за личность, текущую роль, членство в звонке и его жизненный цикл; Plugin Manager — за активацию версии плагина; Registry — за манифесты; OpenVidu/LiveKit — за сам звонок. Плагин не управляет медиа, не создаёт пользовательские аккаунты, не меняет роли Meet и не строит публичный рейтинг.

## 2. Существующая система и совместимость

Система состоит из самостоятельных репозиториев-компонентов с отдельными сборками. Общая родительская директория и единая корневая сборка для реализации плагина не требуются.

| Подсистема | Состояние исходников и что использовать |
|---|---|
| `plugin-attendance/backend` | Java 25, Boot 4.1.1, Gradle Kotlin DSL/wrapper 9.8.1; один bootJar со статикой React. Образец структуры, конфигурации, ProblemDetail, lifecycle и CI; не библиотека для зависимости quiz. |
| `plugin-registry` | Java 25, Boot 4.1.1, PostgreSQL, Flyway, JPA; `build.gradle`, `src/main/resources/plugin-manifest/1.1.schema.json`. Переиспользовать формат манифеста и подход миграций, JPA не обязателен. |
| `plugin-manager-service` | Kotlin 2.4.10, Quarkus 3.40.1, jOOQ/PostgreSQL/Flyway, Redis; `gradle/libs.versions.toml`. Это управляющий сервис, не Spring-модуль для встраивания. |
| `plugin-sdk-java` | `pluginsdk:plugin-sdk:1.1.0`, Java release 21, gRPC 1.84.0/protobuf 4.34.2. `PluginClient.java` требует `.activation(id, secret)`; README местами устарел. Secret удостоверяет backend, не пользователя. |
| `openvidu-meet/meet-ce` | Backend Node/Express 5.2.1/TypeScript 6.0.3; frontend Angular 22.2/LiveKit 2.22.3. Room-member middleware уже проверяет токен, revocation и роль; использовать для нового launch-контракта. |
| `streamapi` | Go, gRPC, LiveKit, NATS внутри платформы. SDK event stream без replay. Плагину не нужен собственный клиент NATS. |
| `deployer` | PostgreSQL `17.7-alpine`, Docker/GHCR, NGINX, GitSail. Собственная БД/роль quiz в существующем PostgreSQL, без доступа к таблицам Manager/Meet. |

Важные пути для следующего агента:

- Сборка: `plugin-attendance/backend/build.gradle.kts`, `gradle/libs.versions.toml`, `.github/workflows/gradle-plugin.yml`, `plugin-attendance/Dockerfile`.
- Активация: `openvidu-meet/meet-ce/backend/src/services/plugin-activation.service.ts`, `controllers/plugin-activation.controller.ts`, `routes/plugin-activation.routes.ts`; Manager `src/main/kotlin/ru/itmo/pluginmanager/worker/activation/DefaultActivationProcessor.kt` и `activation/HttpPluginActivationNotifier.kt`.
- Права: Meet `middlewares/auth.middleware.ts`, `services/request-session.service.ts`, `services/participant-token-revocation.service.ts`; роли `openvidu-meet/meet-ce/typings/src/database/room-member.entity.ts` (`moderator`, `speaker`).
- Контроль плагина: attendance `backend/src/main/java/ru/itmo/plugins/attendance/web/ControlController.java`, `service/activation/ActivationCommand.java`.
- SDK/события: `plugin-sdk-java/src/main/java/pluginsdk/PluginClient.java`, `CallEvent.java`; `streamapi/internal/app/actions/server.go`, `events/ports/grpc/server.go`.
- Host iframe/LiveKit: `openvidu-meet/meet-ce/frontend/projects/shared-meet-components/src/lib/domains/meeting/` — `plugin-iframe-window.component.*` и `services/plugin-events.service.ts` (полный путь компонента указан в frontend-analysis).
- Ingress: `deployer/apps/calls/nginx/configs/nginx.conf.tmpl`, `deployer/docs/attendance-deployment.md`.

Идентификаторы строго различаются: `roomId` — имя комнаты Meet/LiveKit; `callId` — LiveKit `Room.sid` (`RM_…`), меняется при новом звонке; `activationId` — UUID активации плагина; `quizId` — UUID одного прохождения; `participantIdentity` — LiveKit identity, не display name. Стабильный `subjectId` для reconnect должен подтвердить Meet (Q-02). В одной активации последовательно возможно несколько quiz; одновременно — максимум одна нетерминальная quiz. Разные call/activation полностью изолированы.

В проверенной ветке Meet `dev` уже работает `PluginGetLaunchParams`: host проверяет конкретный iframe, текущий room/member context и возвращает call/user/session через `frontend-sdk`. `frontend-sdk/src/bridge.ts` уже проверяет `event.source === window.parent`. Это готовая основа UI bootstrap, но в ней нет grant/activation/current permissions и серверного доказательства личности для Quiz. `initialContext.participants` остаётся частичным снимком, не актуальной базой прав; `CallEvent` не содержит role/name, replay отсутствует. Java SDK используется для платформенных participant/call events. `PluginEventsService` принимает `plugin.event.v1`, но не пересылает события iframe, frontend SDK не имеет подписки на такие события. Registry schema1.1 уже допускает `backend.actions`; расширение схемы не требуется. REST/SSE выбраны для business API, role-filtered snapshots и восстановления после reconnect; исходящие SDK actions для этого не нужны.

Актуальный контракт согласован: `LaunchParams.call.id === Room.sid === backend callId`, `session.id === participant.identity`; `roomId === room.name` — отдельный идентификатор. Текущий Meet получает callId через `room.getSid()`, а README frontend SDK уже описывает SID. Ранее отмеченное расхождение `call.id=room.name` отсутствует в проверенной интеграционной базе. Новый `getLaunchContext()` добавит явные roomId/runtimeCallId/activation/проверяемый grant, сохраняя нынешнюю семантику `getLaunchParams`. LiveKit identity может повторяться при reconnect и не заменяет подтверждённый Meet subject.

### 2.1. Проверенная интеграционная база — 11.12.2026

Удалённые branch heads и релиз Java SDK проверены через GitHub; соответствующие исходники изучены по точным commit. Выбраны интеграционные ветки, согласованные с `deployer/main`, а не автоматически default branch или самая новая непоглощённая feature branch. Эти ссылки обозначают исходники и deployment configuration; фактические версии работающей среды и browser E2E этим не подтверждены.

| Репозиторий | Ветка / точный commit | Что уже есть и как учитывать |
|---|---|---|
| `openvidu-meet` | `dev`, [bd8ec280bca5ba5057fad1d8ec77a347a783e7f2](https://github.com/dwspurpleteam/openvidu-meet/commit/bd8ec280bca5ba5057fad1d8ec77a347a783e7f2) | Host `PluginGetLaunchParams`, room-member auth и moderator-gated activate/deactivate. Расширить существующий plugin integration; не создавать его заново. |
| `frontend-sdk` | `dev`, [bc56d30759459cf86d1ba6854939bb951ad22c4c](https://github.com/dwspurpleteam/frontend-sdk/commit/bc56d30759459cf86d1ba6854939bb951ad22c4c) | Parent-source check уже есть; call.id — SID. Нет getLaunchContext/grant/origin-bound credential protocol. Package metadata всё ещё0.1.0, одного этого номера недостаточно для выбора сборки. |
| `plugin-manager-service` | `dev`, [612e028c43dcb23dad85f1f470306d19565dd0b9](https://github.com/dwspurpleteam/plugin-manager-service/commit/612e028c43dcb23dad85f1f470306d19565dd0b9) | Есть deactivate endpoint, STOPPING/STOPPED, доставка `operation:deactivate` на control URL; учитывать фактический payload без requestId. Код Manager не менять. |
| `plugin-registry` | `dev`, [e70178151379e010d970d21a882c207998bdad10](https://github.com/dwspurpleteam/plugin-registry/commit/e70178151379e010d970d21a882c207998bdad10) | Schema1.1 поддерживает events и actions, включая пустой actions. Изменения Registry для Quiz не нужны. |
| `streamapi` | `main`, [06fae98daa073fc72dc5202d8d37ba08036f7aaa](https://github.com/dwspurpleteam/streamapi/commit/06fae98daa073fc72dc5202d8d37ba08036f7aaa) | Activation-scoped gRPC events/actions уже реализованы; replay/current roles не предоставляются. Изменения не нужны. |
| `plugin-sdk-java` | `main`, релиз `v1.1.0`, [823626869f944bbc52072401452e7275ca13211e](https://github.com/dwspurpleteam/plugin-sdk-java/commit/823626869f944bbc52072401452e7275ca13211e) | Обязательный PluginClient с activation credentials и subscribeEvents; проверить wire compatibility с закреплённым StreamAPI в E1/E2. |
| `plugins`: attendance и CI | `main`, [8c6a86c7decece64778d5187e125b12b69b4e1b8](https://github.com/dwspurpleteam/plugins/commit/8c6a86c7decece64778d5187e125b12b69b4e1b8) | Образец Java25/Boot4.1.1/Gradle9.8.1, SDK и packaging; его домен не импортировать. |
| `plugins`: Quiz frontend | `feat/quiz-frontend`, [dade5f49abd4f950b390c30f24f50ff6baa379ef](https://github.com/dwspurpleteam/plugins/commit/dade5f49abd4f950b390c30f24f50ff6baa379ef) | Исследованное UI демо, ещё не в main; сохранить его компоненты при объединении с актуальной сборкой/CI. |
| `deployer` | `main`, [329eae0a284fe53e593b52590453495d023989c1](https://github.com/dwspurpleteam/deployer/commit/329eae0a284fe53e593b52590453495d023989c1) | Image pins Meet/Manager/Registry/StreamAPI/attendance соответствуют строкам выше; PostgreSQL17.7-alpine. Для Quiz добавить service/database/secrets/private control routing. |

Backend Meet уже дорабатывался в контуре плагинов: [2e99c9b9, активация / PR11](https://github.com/dwspurpleteam/openvidu-meet/commit/2e99c9b9), [e289c45e, исправления / PR12](https://github.com/dwspurpleteam/openvidu-meet/commit/e289c45e), [93f0feed, деактивация / PR15](https://github.com/dwspurpleteam/openvidu-meet/commit/93f0feed). Поэтому согласованное исключение допускает **небольшие изменения backend Meet только для plugin launch-context/verify/roster**, с переиспользованием room-member auth. OpenVidu/LiveKit core и протокол медиа не изменяются; Manager, Registry, StreamAPI и Java SDK также не требуют изменения исходников. Уже готовые activate/deactivate не реализуются повторно.

В актуальном Meet существует `POST /internal-api/v1/rooms/{roomId}/plugin-activations/{activationId}/deactivate` с проверками moderator и принадлежности activation; Manager предоставляет `POST /v1/activations/{activationId}/deactivate` (`{requestedBy}`). Начальный202/`success:false` означает принятую остановку, не её завершение: последующий state/poll подтверждает STOPPED. В Quiz требуется совместимый получатель этой уже существующей команды (§6), а не новый stop API платформы.

Перед реализацией E0/E1 повторно сверяет remote heads и используемые deployment pins. Обновление относительно этой таблицы оформляется изменением baseline и contract checks, а не неявной сменой веток. Непоглощённый `fix/native-image-reflection` Manager не входит в эту базу: его наличие не доказывает работоспособность native image из dev, что проверяется на стенде без переноса чужих патчей в Quiz.

## 3. Архитектурный подход и стек

**АР-01: один Spring Boot сервис, один Gradle backend module, одна реплика.** Пакеты по ответственности, без микросервисов внутри викторины, CQRS framework, actor framework и event sourcing. Stateless HTTP + PostgreSQL-транзакции делают правила явными. В оперативной памяти quiz только подписки/очереди; потеря памяти не уничтожает игру или библиотеку. Opaque grants живут в имеющемся Redis Meet как часть платформенной авторизации.

| Компонент | Выбор и версия/политика |
|---|---|
| Runtime/build | Java 25 toolchain; Gradle wrapper 9.8.1, Kotlin DSL и version catalog как attendance. Preview features не нужны. |
| Framework | Spring Boot **4.1.1** как в attendance/registry; версии Spring Framework/Security/Jackson/JUnit брать из его BOM. Baseline для реализации —4.1.1; compatibility/security checks выполняются в E1. Изменение patch при выявленном дефекте оформляется отдельным техническим review; другие проекты автоматически не обновляются. |
| HTTP | `spring-boot-starter-webmvc`, встроенный Tomcat, REST JSON, `SseEmitter`. WebFlux/STOMP не нужны. |
| Security | `spring-boot-starter-security`, SecurityFilterChain и небольшой LaunchAuthenticationFilter/MeetContextClient для bearer opaque grant. Отдельные OAuth/JWT/JWKS/JOSE зависимости не требуются; актуальную проверку выполняет Meet. |
| Validation/JSON | `spring-boot-starter-validation`; Jackson 3 (`tools.jackson`), как Boot 4/attendance. Не смешивать случайно с Jackson 2 API. |
| Persistence | `spring-boot-starter-jdbc`, `JdbcClient`/`NamedParameterJdbcTemplate`, HikariCP; PostgreSQL **17**, `org.postgresql:postgresql` по BOM. Явный SQL удобен для блокировок и агрегатов. JPA/jOOQ/codegen не требуются при таком объёме. |
| Migrations | `spring-boot-starter-flyway`, `org.flywaydb:flyway-database-postgresql` по BOM; SQL migrations. |
| Operations | `spring-boot-starter-actuator`, Micrometer; Prometheus registry только если подключается существующий сборщик. |
| Tests | `spring-boot-starter-test`, `spring-security-test`, Testcontainers PostgreSQL/JUnit по совместимому BOM, MockMvc, Java HttpClient для реального streaming, Awaitility из test stack. PostgreSQL 17 вместо H2. |
| Frontend packaging/SDK | Gradle Node plugin7.1.0, Node24.22.1 из attendance; npm ci/test/build и dist в bootJar. **Обязательный frontend-sdk** из baseline §2.1; package metadata0.1.0 не различает ветки/сборки. В E1/EXT-06 закрепить точные package name, build version и source commit; production требует совместимого выпуска с новым безопасным launch context EXT-01. |
| Backend platform SDK | **Обязательная** зависимость `pluginsdk:plugin-sdk:1.1.0` из GitHub Packages как attendance; `PluginClient.builder(target).activation(id,secret).build()`, `subscribeEvents`, `EventListener`, `Subscription.close`, `PluginClient.close`. Платформенные события — через SDK, без прямых сгенерированных gRPC stubs в production коде плагина. Media и sendEvent без отдельной необходимости не используются. |

Версии выше зафиксированы по исходникам соответствующих компонентов, а не названы «последними». Проверка внешней совместимости 10.12.2026: [Spring Boot 4.1 system requirements](https://docs.spring.io/spring-boot/4.1/system-requirements.html) подтверждает Java 25 и Gradle 9 для линии 4.1 (страница уже показывает 4.1.3); [Gradle compatibility](https://docs.gradle.org/current/userguide/compatibility.html) указывает Java 25 начиная с Gradle 9.1. [Spring MVC async](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html) описывает SSE; Конкретную совместимость всех разрешённых зависимостей закрепить lockfile и CI на Java25, не вручную подбирать версии каждого starter.

Предлагаемые пакеты под `ru.itmo.plugins.quiz`:

```text
PluginQuizApplication
configuration/    typed properties, security, CORS, executor, datasource
web/              QuizController, AnswerController, EventController, ControlController, ApiErrors, dto/
application/      QuizService, TemplateService, AnswerService, QuizQueryService, RosterService, DeadlineWorker
domain/           QuizTemplate, Quiz, Question, Rules, QuizState, AnswerPolicy, GradingPolicy, DomainResult
persistence/      TemplateRepository, QuizRepository, AnswerRepository, ReceiptRepository (JDBC)
platform/         MeetContextClient, LaunchPrincipal, ActivationService, SdkCallEventSource, ActivationSubscriptionRegistry, ActivationCredentialStore
realtime/         NotificationHub, StreamSession
```

Domain — обычная Java, без Servlet/SQL/SDK. Application организует транзакции и права; repository выполняет SQL. Не создавать общий generic Repository/BaseService или интерфейс для каждого класса. Интерфейсы оправданы у внешнего Meet-клиента и источника времени для тестов; domain правила не дублировать в controller.

```mermaid
flowchart LR
  M[Meet backend: identity, membership, call] -->|launch grant через host bridge| H[Meet frontend]
  H -->|MessageChannel через frontend-sdk| UI[Quiz iframe React]
  UI -->|REST bearer JSON| API[Spring MVC API]
  UI -->|SSE fetch bearer| HUB[NotificationHub]
  API --> APP[Application services + domain policies]
  APP -->|короткие JDBC transactions: templates and runs| PG[(PostgreSQL 17)]
  M -->|grant hash and TTL only| MR[(Existing Meet Redis)]
  APP -->|membership / roster service auth| M
  W[DeadlineWorker] --> APP
  APP -->|after commit: invalidate| HUB
  PM[Plugin Manager] -->|private control + health| ACT[ActivationService]
  ACT --> PG
  SA[StreamAPI] -->|gRPC events через plugin-sdk-java| SDK[SdkCallEventSource]
  ACT -->|activation credentials / subscribe| SDK
  SDK -->|reconcile triggers / connection status| APP
  R[Registry] -->|manifest 1.1| PM
```

## 4. Домен и конечный автомат

**АР-02: Quiz — один проход с неизменяемым после старта определением; QuizTemplate — сохраняемый шаблон общей библиотеки комнаты.** Шаблоны создаются/редактируются/удаляются только модераторами в активном звонке, сохраняются между звонками до явного удаления. В одной комнате библиотека общая, между комнатами изолирована; личной/глобальной библиотеки нет. При выборе шаблона создаётся независимый Quiz с новыми question/option UUID и копией правил/ключей. Изменение или удаление шаблона не меняет уже созданный проход. В одной activation несколько Quiz возможны последовательно, библиотека содержит много DRAFT/READY независимо от единственного нетерминального Quiz.

Сущности:

- `Activation`: связь UUID активации с callId/roomId, pluginVersion, lifecycle STARTING/ACTIVE/STOPPED и SDK connection status; не QuizState. STARTING — подготовка подписки до успешного control ACK.
- `Quiz`: title, state, timerMode, seconds, allowChange, revealPolicy, currentQuestionId, timestamps, deadlines, versions.
- `QuizTemplate`: определение DRAFT/READY общей библиотеки roomId, version для concurrent edits; живёт до явного удаления, не привязан FK к activation/call.
- `Question`: позиция, text, SINGLE/MULTIPLE, options/correct flags, NOT_OPENED/OPEN/CLOSED, openedAt, closedAt, closeReason. NOT_OPENED — техническое имя состояния ожидания (WAITING в аналитической схеме requirements).
- `QuestionParticipant`: состав ожидаемых отвечающих для конкретного вопроса; факт eligibility для статистики, не credential.
- `Answer`: один актуальный принятый ответ на `(questionId,subjectId)`, revision, acceptedAt, набор optionId. Историю всех редактирований хранить не требуется.
- `CommandReceipt`: результат обработки requestId с hash тела; защита от повторного исполнения.

`NO_QUIZ` — UI-состояние пустой активации, не строка Quiz. DRAFT содержит ещё неполное определение; серверное сохранение черновика — АР для REQ-017/019, а не обязательный autosave каждого нажатия. READY означает строгую валидацию и возможность старта. RUNNING имеет ровно один текущий вопрос, который OPEN или CLOSED. COMPLETED терминален. Optional CANCELLED используется только для прекращения активации/звонка, не вместо обычного раннего finish (Q-07). Переход CANCELLED в одной транзакции закрывает OPEN с причиной CALL_ENDED/ACTIVATION_STOPPED, фиксирует cohort, снимает оба дедлайна и увеличивает controlVersion/stateVersion; NOT_OPENED остаются нетронутыми.

```mermaid
stateDiagram-v2
  [*] --> DRAFT: create
  DRAFT --> DRAFT: edit / valid partial structure
  DRAFT --> READY: ready + full validation
  READY --> READY: edit definition + full validation
  READY --> RUNNING: start / open first
  state RUNNING {
    [*] --> OPEN
    OPEN --> CLOSED: moderator close
    CLOSED --> OPEN: next / next question
    OPEN --> OPEN: question deadline / open next
  }
  RUNNING --> COMPLETED: finish / global deadline / last deadline / next after last
  DRAFT --> CANCELLED: activation ends
  READY --> CANCELLED: activation ends
  RUNNING --> CANCELLED: call or activation ends
  COMPLETED --> [*]
  CANCELLED --> [*]
```

Вложенный OPEN→OPEN означает закрытие предыдущего и открытие следующего **разных** Question атомарно; повторное открытие того же вопроса запрещено. Пропущенные при раннем завершении вопросы остаются NOT_OPENED; не изображать их как «завершённые».

Правила времени (REQ-007–009):

- MANUAL: дедлайнов нет, только moderator close/next/finish.
- GLOBAL: `quizDeadline = startTime + seconds`; закрытие вопроса не останавливает общий таймер. Next открывает следующий до того же deadline. Истечение завершает Quiz, включая состояние CLOSED.
- QUESTION: при открытии каждого вопроса `questionDeadline = openedAt + seconds`. Истечение автоматически закрывает и открывает следующий в одной транзакции; последний завершает Quiz. Ручное close снимает дедлайн вопроса, ожидание next не ограничено таймером вопроса.
- Дедлайн исключающий: принятие только при `decisionTime < deadline`. Время клиента и момент клика не используются.
- После простоя QUESTION догоняется по исходной шкале: несколько истёкших вопросов могут быть закрыты без ответов. Новый deadline выводится из прежнего deadline, а не из времени рестарта; иначе сбой продлевает викторину. Это принятое решение Q-05/DEC-08. MANUAL/CLOSED остаётся ждать модератора.

Бизнес-инварианты:

1. Только подтверждённый текущий moderator данной activation/call управляет игрой; только подтверждённый участник этой activation/call отвечает. Клиент не передаёт субъект ответа.
2. READY/RUNNING содержит ≥1 вопрос; у вопроса ≥2 непустых options; SINGLE — максимум один correct; MULTIPLE — любое подмножество correct. Пустой correct допустим по PDF. Варианты/вопросы имеют server UUID и уникальную позицию, индекс импорта не является глобальным ID.
3. Непустой ответ SINGLE содержит один optionId, MULTIPLE — уникальное подмножество вариантов текущего вопроса. Изменение полностью заменяет набор; учитывается последний **принятый** ответ, не последний пришедший пакет.
4. Answer допустим только в RUNNING/OPEN и до deadline; no-change запрещает второй новый request с другим ответом. Повтор того же request возвращает receipt.
5. Ни accepted/closed/finish, ни ответы не изменяются после терминального перехода, кроме повторного чтения receipt. Старое questionId никогда не направляется на текущий вопрос.
6. Все агрегаты вычисляются из актуальных Answer; при multiple сумма голосов по options может быть больше answeredCount. Корректность — равенство множеств. PARTIAL для непустого пересечения при неточном совпадении — принятое правило, без дробных баллов (Q-04).
7. Отсутствие ключа даёт UNGRADED и null correctCount/percentage, не «все неверно». Проценты по всем открывавшимся проверяемым вопросам, округление до целого по обычному half-up; без проверяемых вопросов — null. NOT_OPENED исключить из знаменателя. Пропуск открытого вопроса — UNANSWERED, не CORRECT. Q-04/06 (принято).
8. AFTER_QUESTION раскрывает ключ **после общего закрытия**, даже если allowChange=false. AFTER_QUIZ — после COMPLETED. NEVER не отдаёт ключ/grade/личный score обычному участнику без модераторских прав; факт собственного ответа видим. Moderator сохраняет привилегированный доступ к ключу/агрегатам и может отвечать. CANCELLED не раскрывает новые ключи: вопросы, закрытые именно с причиной CALL_ENDED/ACTIVATION_STOPPED, не получают feedback; уже разрешённая обратная связь прежних закрытых вопросов может сохраниться (Q-07).

**АР-03, Q-03 — принято: ожидаемые участники.** При открытии копируется подтверждённый Meet roster всех identified speakers и moderators; служебные и общие анонимные identities исключены. Cohort в течение OPEN пополняется поздними участниками, не уменьшается при выходе и фиксируется после CLOSED. AnswerService после host verify атомарно добавляет eligible subject до insert Answer, если ответ опередил roster poll. Reconnect с тем же аккаунтом/персональной ссылкой восстанавливает прежний subject и ответ, не удваивая численность. expectedCount=cohort size, answeredCount=count distinct subjects with Answer, pending=expected-answered. Принятый ответ вышедшего сохраняется. Модератор отвечает на общих правилах и сохраняет ключ/статистику. Host snapshots применяются монотонно по version; observedAt/stale показывают свежесть, но не дают прав.

## 5. Данные и выбор хранилища

**АР-04 — принято: PostgreSQL является единственным источником истины шаблонов, проходов и подтверждённых ответов; одна реплика backend.** REQ-027 исходно допускает RAM/fail-stop, но заказчик выбрал полное восстановление после process restart. Альтернативы ниже сохранены как обоснование, не как открытый выбор. RAM хранит только transport handles/dirty flags, не business truth. Существующий Redis Meet применяется только самим Meet для временных opaque grants, не подключается к quiz и не хранит вопросы/ответы.

| Вариант | Согласованность/конкурентность | Сбой/масштабирование | Цена и вывод |
|---|---|---|---|
| Только RAM | Один lock на activation, простые быстрые операции | Потеря игры и принятых ответов при рестарте; NFR08 только через явное прекращение | Рассмотрен и не выбран; заказчик принял PostgreSQL/recovery |
| Только PostgreSQL + эфемерные SSE | Row lock, unique/FK, единая транзакция ответа и receipt | Восстановление ack после process crash; ограничения SSE одной репликой; durable backup нужен при отказе диска | Выбран; достаточно для исходного объёма |
| RAM state + PostgreSQL snapshots | Требуются согласование двух представлений и политика flush | Риск потери ответов между flush, сложное восстановление | Отвергнут: нет измеренного bottleneck |
| Redis/брокер/распределённая FSM | Добавляют протокол синхронизации, не заменяют domain rules | Имеют смысл лишь при требовании нескольких реплик/нагрузке | Не вводятся. Наличие Redis/NATS внутри платформы не является необходимостью quiz |

| Данные | Источник истины / срок жизни |
|---|---|
| Identity, role, active call membership | Meet, повторная server-side проверка; локальный roster не источник разрешений |
| Шаблоны room library | PostgreSQL, до явного удаления moderator; не удаляются вместе с activation/run |
| Activation binding, Quiz, вопросы/ключи/правила, текущий вопрос, deadlines | PostgreSQL; восстановить после process restart |
| Принятые ответы и receipts | PostgreSQL; ACK после commit; восстановить вместе со state |
| Cohort вопроса | PostgreSQL; сформирован из Meet, после закрытия неизменяем |
| Агрегаты и grades | Вычисляются из Answer + definition, не отдельное truth/cache |
| SDK activation credential | PostgreSQL, ciphertext AES-GCM с keyId/nonce; master key через secrets mechanism вне БД, не в UI/логах; нужен для восстановления subscribeEvents после process restart |
| SSE и SDK stream handles, dirty flags, connection seq | RAM; SDK resubscribe по сохранённой activation, SSE восстанавливается через GET state |
| Редактор до явного save, выбранный файл | UI RAM; потеря несохранённого черновика допустима, сообщается интерфейсом |
| Raw import file, debug event history | Не сохраняются; normalized definition достаточно для export |

### 5.1. Предлагаемая схема

Все ID UUID, кроме platform string IDs (ограниченная длина); время timestamptz/UTC; версии bigint≥0. Собственная БД `plugin_quiz`, роль приложения без DDL в production; миграции отдельной ролью.

| Таблица | Основные поля и ограничения |
|---|---|
| `activation` | PK id; plugin_id, call_id, room_id nullable до trusted host resolve, plugin_version/registry_id nullable только для STOPPED tombstone до первого activate; immutable_control_hash полного activate (nullable для STOPPED tombstone) и secret_fingerprint для проверки общего binding; status STARTING/ACTIVE/STOPPED; sdk_status CONNECTING/CONNECTED/DEGRADED/STOPPED; activation_secret_ciphertext, secret_nonce, secret_key_id (nullable для STOPPED tombstone); created_at, stopped_at; roster_observed_at, roster_version; unique(id,call_id). Повтор control не меняет binding. roomId получается от host verify/roster, не из control. Credential шифруется AES-GCM с activationId/callId как AAD, master key вне БД. Secret fingerprint не восстанавливает credential и не попадает в UI/логи. |
| `activation_member` | PK(activation_id,subject_id), participant_identity, current_role, present, observed_at; FK activation. Проекция roster для cohort, не auth. Обновляется из полного host snapshot. |
| `quiz_template` | PK id, room_id NOT NULL (логическая ссылка на Meet), state DRAFT/READY, title, definition_json JSONB (authoring shape), version bigint, created_at/updated_at, created_by/updated_by scoped refs. Индекс(room_id,updated_at DESC,id). Удаляется явно, не FK к activation. |
| `quiz` | PK id, activation_id FK, source_template_id nullable FK→quiz_template ON DELETE SET NULL, source_template_version; title; state; current_question_id nullable; timer_mode; seconds; allow_change; reveal; quiz_deadline; control_version; state_version; created_at, started_at, completed_at, end_reason. Partial UNIQUE(activation_id) WHERE state IN ('DRAFT','READY','RUNNING'). |
| `question` | PK id; quiz_id FK, ordinal, text, choice_type; state; opened_at, closed_at, deadline, close_reason; UNIQUE(quiz_id,ordinal), UNIQUE(quiz_id,id). |
| `question_option` | PK id; question_id FK, ordinal,text,is_correct; UNIQUE(question_id,ordinal), UNIQUE(question_id,id). |
| `question_participant` | PK(question_id,subject_id); admitted_at; FK question. Исторический subject не FK к mutable identity directory. |
| `answer` | PK(question_id,subject_id); revision≥1, accepted_at; FK(question_id,subject_id)→question_participant. UNIQUE(question_id,subject_id,revision) не нужен — revision часть строки. |
| `answer_selection` | PK(question_id,subject_id,option_id); FK(question_id,subject_id)→answer ON DELETE CASCADE; FK(question_id,option_id)→question_option(question_id,id). Исключает option чужого вопроса. |
| `command_receipt` | PK(activation_id,subject_id,request_id); quiz_id nullable для create; kind, payload_hash, outcome_code, http_status, result_json, created_at. FK activation; результат не содержит чужих ответов/ключей. System/control subject — зарезервированный namespace. |

Дополнительные CHECK: enum значения; seconds от 1 до 86400 для timed mode, NULL для MANUAL; OPEN требует opened_at и не имеет closed_at; CLOSED имеет closed_at; COMPLETED/CANCELLED имеют completed_at; current_question_id принадлежит тому же Quiz через составной FK `(id,current_question_id)→question(quiz_id,id)`, nullable до старта. FK добавляется после создания question. В DRAFT допускаются пустой title/text, неполные options, nullable choice_type/timed seconds; SQL CHECK для незаполненного значения допускает NULL, а NOT NULL полного определения обеспечивается при READY приложением под lock. enum/длины/ownership/позиции проверяются даже в DRAFT. Межстрочные инварианты (число options, число correct, один OPEN) проверяются application под lock; partial UNIQUE(question.quiz_id) WHERE state='OPEN' страхует второй открытый вопрос.

Индексы: `quiz(activation_id,created_at DESC)` для списка/последней игры; partial `quiz(quiz_deadline)` WHERE state='RUNNING' AND quiz_deadline IS NOT NULL; partial `question(deadline)` WHERE state='OPEN' AND deadline IS NOT NULL; `question(quiz_id,ordinal)` из UNIQUE; `answer(question_id)` уже префикс PK; `answer_selection(question_id,option_id)` для распределения; `command_receipt(created_at)` и `quiz(completed_at)` для cleanup. Не индексировать каждый столбец заранее.

```mermaid
erDiagram
  QUIZ_TEMPLATE |o--o{ QUIZ : copied_into
  ACTIVATION ||--o{ QUIZ : owns
  ACTIVATION ||--o{ ACTIVATION_MEMBER : roster
  ACTIVATION ||--o{ COMMAND_RECEIPT : deduplicates
  QUIZ ||--|{ QUESTION : orders
  QUESTION ||--|{ QUESTION_OPTION : contains
  QUESTION ||--o{ QUESTION_PARTICIPANT : expects
  QUESTION_PARTICIPANT ||--o| ANSWER : submits
  ANSWER ||--|{ ANSWER_SELECTION : selects
  QUESTION_OPTION ||--o{ ANSWER_SELECTION : references
```

ER показывает валидный READY/run; DRAFT может ещё не иметь Questions/options. Definition edits допустимы только DRAFT/READY без Answer. Ответы хранятся нормализованно, не в JSONB-массиве индексов. `result_json` receipt — маленький технический JSONB, не дубль полного snapshot.

Миграции: E1 добавляет V1__runtime.sql (schema marker без бизнес-таблиц). Следующие V2+ — activation/credential/quiz_template/quiz/question/options, затем roster/cohort/answers/selections и receipts/cleanup indexes в E2/E3. Template definition_json может содержать partial authoring DRAFT, но READY и создание run требуют полной валидации. Удаление activation/run никогда не удаляет room library. Создание run из template блокирует/проверяет template.version и копирует определение в нормализованные question/option rows с новыми IDs в одной transaction; после snapshot template lock освобождается. Изменение/удаление template не меняет копию run. На чистой БД и на upgrade применять Flyway validate+migrate. Миграции необратимо не редактировать после выпуска. Удаление quiz каскадно удаляет её вопросы/ответы; activation и receipts удаляются общей retention транзакцией/батчами после прекращения срока повторов.

### 5.2. Транзакции и чтение

Запись: READ COMMITTED; `SELECT activation FOR UPDATE`, затем целевой QuizTemplate (если операция с шаблоном/его snapshot), затем текущая/целевая Quiz, затем Question/Answer. Это общий порядок для control, editor, answer, deadline, roster-cohort updates и cleanup. Все изменения одной activation сериализуются кратко; разные activation не блокируют друг друга. Внешний HTTP (включая проверку opaque grant), SDK connect/callback wait и SSE send выполняются **вне** lock/transaction. SDK callbacks ставят bounded/coalesced reconcile work, не выполняют долгие операции на SDK потоке. Текущие роли проверяются до транзакции, истечение grant повторно проверяется после ожидания lock. Изменение роли между host check и commit имеет небольшой неизбежный TOCTOU интервал; требование мгновенной линейной revocation потребует host coordinated grant, Q-01.

Под lock: загрузить receipt; получить авторитетное decisionTime через PostgreSQL `clock_timestamp()` **после** ожидания lock (не transaction `now()`); выполнить накопившиеся deadline transitions; проверить guard и expected version; изменить данные/версии/receipt; commit; затем отправить hint. Повтор ACK возвращает сохранённый outcome, даже после закрытия вопроса, но только после свежей проверки доступа. Если deadline progression приводит к domain rejection, изменения deadline всё равно коммитятся: сервис возвращает DomainResult, а HTTP exception строится после транзакции. Не бросать исключение, откатывающее автоматическое закрытие.

Чтение snapshot/summary — короткая read-only REPEATABLE READ transaction, чтобы version, Answer и агрегаты относились к одному снимку. Для GET перед чтением вызывается короткая catch-up transaction при истёкшем deadline; она следует тому же lock order. Не держать read transaction на протяжении SSE. Для больших сводок per-question detail отдаётся отдельно; UI не обязан получать весь ключ всех будущих вопросов участнику.

## 6. HTTP контракты

**АР-05: REST для команд и снимков; SSE для уведомлений об изменении.** Base URL в браузере вычислять из `import.meta.env.BASE_URL`/проверенного launch base, например `/apps/plugin-quiz/api/v1`, а не `location.origin` opaque iframe. В сервисе prefix `/api/v1`; NGINX срезает `/apps/plugin-quiz/` как attendance. Все browser endpoints требуют bearer и binding на path activationId; ответы `Cache-Control: no-store`. UUID/UTC ISO8601 в wire; ordinal для UI 1-based, `correct` в совместимом import 0-based.

Обозначения: A=`/activations/{activationId}`, Q=`A/quizzes/{quizId}`, L=`A/library/templates`; P=подтверждённый identified участник текущего call (speaker или moderator), M=его moderator с правами управления; служебные права отдельно. Все browser операции, изменяющие состояние, имеют `requestId:UUID`; validate без сохранения его не требует. Hash включает method/path/каноническое тело, но не token/requestId. Body errors не создают частичную Quiz/Template. Template operations также требуют активный call/activation; отдельной страницы подготовки вне звонка нет. Неизвестные/чужие ресурсы возвращают одинаковый 404 после аутентификации. 401 credential, 403 роль, 409 состояние/версии/idempotency conflict, 422 семантическая валидация, 413 размер, 429 лимит, 503 Meet/DB unavailable; retryable и current version в ProblemDetail при допустимости раскрытия.

### 6.1. DTO и права проекций

`ImportDefinitionInput` совместим с текущим JSON:

```json
{"title":"Web-платформы","questions":[{"text":"Что такое API?","multiple":false,"options":["Интерфейс","Формат"],"correct":[0]}],"rules":{"mode":"question","seconds":60,"allowChange":true,"reveal":"final"}}
```

Преобразование mode: manual→MANUAL, total→GLOBAL, question→QUESTION; reveal: question→AFTER_QUESTION, final→AFTER_QUIZ, never→NEVER. Export возвращает тот же legacy формат + необязательный `schemaVersion:1`; input без schemaVersion трактуется как1, неподдерживаемая версия —422. В manual входной seconds допускается по совместимости, но не влияет и нормализуется; export использует 60 как legacy placeholder. Пустой/отсутствующий correct означает UNGRADED. Unknown поля не становятся domain state; выдавать validation warning. Неверный JSON syntax —400 с line/column без body echo.

Отдельный `AuthoringDefinitionInput`: `{title?,questions:[{id?,text?,choiceType?,options:[{id?,text?,correct?:boolean}]}],rules?:{timerMode?,seconds?,allowChange?,revealPolicy?}}`. В DRAFT questions/options могут быть пустыми, text/title отсутствовать; enum/type/size/ownership всегда проверяются. Отсутствие rules даёт defaults demo MANUAL/allowChange=true/AFTER_QUIZ, явное незаполненное поле хранится как неполное до READY. На create новые IDs генерирует сервер, supplied IDs запрещены; на PUT только IDs данного Quiz/Question сохраняются, отсутствующие создаются, отсутствующие в новом полном документе удаляются. В одной команде нельзя переносить ID между вопросами. READY требует полного определения и не допускает сохранения partial. GET definition возвращает именно authoring shape с IDs, а export — переносимый import shape без IDs. POST create различает `format:'import-v1'|'authoring-v1'` (по умолчанию import-v1); import принимается только валидный и saveAs=READY, DRAFT предназначен authoring. Это исключает неоднозначность массивов строк/объектов и не меняет формат существующего файла.

`StateSnapshot`:

```text
activationId, callId, quizId|null, serverTime, controlVersion,
stateVersion (только M), viewVersion{controlVersion,answerRevision} (P),
role, allowedActions[], quiz{title,state,totalQuestions,timerMode,revealPolicy,allowChange},
currentQuestion{id,ordinal,text,choiceType,options[{id,text}],state,openedAt,deadline,closeReason}|null,
quizDeadline|null, ownAnswer{questionId,optionIds,revision,acceptedAt}|null,
feedback{status,correctOptionIds}|null, personalResult|null,
feedbackHistory[{questionId,ordinal,text,choiceType,options[{id,text}],closeReason,ownAnswer,feedback}], historyPage{hasMore,nextBeforeOrdinal},
moderatorStats|null, roster{observedAt,stale} (только M),
platformStatus{sdkStatus,reconcilePending,diagnosticCode?} (только M), terminalReason|null
```

NO_QUIZ: quiz=null, версии берутся из activation-level представления (0 до первой игры); после появления quiz версии scoped по quizId. DRAFT/READY participant получает только безопасные title/state/count и ожидание, без questions/keys. Moderator editor получает definition отдельным GET. `feedback` отсутствует до разрешённой фазы; при NEVER отсутствует в обычной participant-проекции; moderator projection сохраняет привилегии. `ownAnswer` только собственный. `feedbackHistory` содержит только ранее открытые и уже CLOSED вопросы: safe closeReason/ownAnswer доступны, вложенный feedback с ключом/grade появляется только согласно reveal. Это обеспечивает AFTER_QUESTION и UI «время истекло» при auto-next, catch-up нескольких periods и reconnect; NOT_OPENED/future keys туда не попадают. Snapshot содержит последние5 CLOSED вопросов, чтобы не пересылать до1000 полных вопросов при каждом live update; historyPage сообщает hasMore/nextBeforeOrdinal. Более ранняя разрешённая история читается GET Q/feedback-history по cursor, без локального cache и без новых продуктовых правил. Moderator snapshot может содержать key текущего вопроса и counts; не содержит персональную таблицу ответов, потому что она не требуется. `personalResult` после COMPLETED для обычного участника при разрешённом reveal: counts CORRECT/PARTIAL/INCORRECT/UNANSWERED/UNGRADED и проверяемый denominator; детализация только ранее открытых вопросов. `allowedActions` помогает UI, но не заменяет server guards.

Обычному участнику без moderator permission не передаётся глобальный `stateVersion`, поскольку его изменения позволяют косвенно считать чужие отправки. Для P `viewVersion` — пара `(controlVersion, revision собственного ответа текущего questionId, либо0)`; сравнение лексикографическое в пределах quizId, без новых счётчиков/таблиц. При next растёт первая часть. ACK применяется только к своему questionId; поздний receipt не меняет текущий вопрос. При смене role/scopes/context UI сбрасывает generation/projection, чтобы одинаковая пара не скрыла смену allowedActions. serverTime/expiry обновляются и при равной business version; roster freshness/состав нужны только M и в P DTO опускаются. Для M порядок snapshot определяется stateVersion.

`ModeratorStats`: expectedCount, answeredCount, pendingCount, correctCount|null, partialCount|null, incorrectCount|null, ungradedCount, optionCounts[{optionId,count}], openedQuestionCount, closedQuestionCount. `answeredCount` — люди, `optionCounts` — отметки. Summary по умолчанию содержит компактные per-question counts без распределения каждого варианта всех вопросов; detail по questionId выдаёт optionCounts. Summary показывает per-question counts и общую долю exact-correct по проверяемым возможностям `(subject,opened question)`; не делить число голосов на число участников. Формулы Q-03/04/06 приняты заказчиком; UI integration проверяет их выполнение.

### 6.2. Операции

| Метод / путь | Назначение, вход и выход | Права, валидация, побочные эффекты/ошибки |
|---|---|---|
| GET A/state | Текущая нетерминальная или последняя завершённая Quiz; role-filtered StateSnapshot, собственный принятый ответ. Query quizId разрешён для оставленного экрана старой игры в пределах activation. | P/M; проверить call/activation; deadline catch-up перед чтением; 404 activation. |
| GET A/events | `text/event-stream`; первоначальный sync.required, затем state.changed/heartbeat. | P/M; bearer через fetch, без query token; реавторизация, детали ниже. |
| POST A/quiz/validate | `{definition}` → `{valid,errors[{path,code,message}],warnings,normalizedDefinition?}`. Проверка import до сохранения. | M; strict full validation, лимиты; не пишет Quiz/READY, 200 valid=false для семантических ошибок, syntax400/size413. Normalized definition только moderator. |
| POST A/quizzes | `{requestId,format?,definition?,templateId?,expectedTemplateVersion?,saveAs:'DRAFT'|'READY'}` →201 `{quizId,controlVersion,stateVersion,state}`. Ровно один источник: definition (import-v1/authoring-v1) либо templateId+expectedTemplateVersion из той же room library. Template должен READY, копируется в новый READY run. Direct definition READY требует full validation, DRAFT только authoring. | M; partial unique активной Quiz;409 ACTIVE_QUIZ_EXISTS,422; создаёт server IDs и receipt. |
| GET Q/definition | Полное определение с question/option UUID и текущими версиями, для восстановления editor. | M;404 foreign quiz; никакого participant доступа к raw entity. |
| PUT Q/definition | `{requestId,expectedControlVersion,definition:AuthoringDefinitionInput}` → версии/state. Полная замена документа в DRAFT/READY; READY повторно валидируется целиком. | M;409 QUIZ_ALREADY_STARTED/VERSION_CONFLICT; сохраняет IDs своего определения, неизвестный/чужой supplied ID→422; без ID создаёт новые; Answer ещё нет. |
| POST Q/ready | `{requestId,expectedControlVersion}` → READY/version. | M; полная проверка DRAFT;422 field errors; READY идемпотентен с тем же receipt. |
| GET Q/export | UTF-8 JSON definition, `Content-Disposition:attachment` с безопасным ASCII filename и filename*; контент без answers/credentials. | M; READY/RUNNING/COMPLETED разрешены, DRAFT→409 NOT_READY; не меняет state/version. |
| GET L | Список шаблонов roomId из проверенного контекста, cursor/limit≤50, title/state/version/updatedAt без definition/ключей. | Только M в активном call; библиотека общая для комнаты, чужая room404. |
| POST L | `{requestId,definition,format,saveAs:DRAFT|READY}` →201 templateId/version/state. UI manual/import сохраняет шаблон библиотеки. | M; те же partial/full validators и size limits; receipt в scope текущей activation, library data не привязаны к её retention. |
| GET L/{templateId} | Authoring definition с template version и внутренними authoring IDs. | M/current call/same room; обычный participant не получает template/keys. |
| PUT L/{templateId} | `{requestId,expectedTemplateVersion,definition,saveAs}` →новая template.version. | M; optimistic guard;409 при stale version,422 invalid; активный run не меняется. |
| POST L/{templateId}/delete | `{requestId,expectedTemplateVersion}` →receipt/deleted. POST сохраняет единый JSON requestId контракт без DELETE body. | M; current same room;409 version; удаление независимо от snapshot run, существующий source_template_id обнуляется без потери run copy. |
| GET L/{templateId}/export | Legacy JSON definition UTF-8 без runtime IDs/ответов. | M, READY only; no state/version side effects. |
| POST A/commands | `{requestId,quizId,type:'START'|'CLOSE_QUESTION'|'NEXT_QUESTION'|'FINISH',questionId?,expectedControlVersion}` → `{requestId,outcome,quizId,controlVersion,stateVersion}`. Затем GET state. | M; START READY→RUNNING, first open; CLOSE RUNNING/OPEN→CLOSED; NEXT RUNNING/CLOSED→next OPEN или COMPLETED после последнего; FINISH RUNNING→COMPLETED, early reason. Wrong question/version409; старый requestId+новое тело409. При START/next cohort из roster; при finish закрывает текущий OPEN, снимает deadlines. |
| POST A/answers | `{requestId,quizId,questionId,optionIds,expectedAnswerRevision}` → `{requestId,questionId,acceptedOptionIds,answerRevision,acceptedAt,viewVersion}`. Для первого revision=0. | P, включая M; identity из проверенного host principal; ownership/size/type/nonempty options; allowChange;409 ANSWER_LOCKED/QUESTION_CLOSED/ANSWER_VERSION_CONFLICT/QUIZ_NOT_RUNNING; атомарно заменяет selection, обновляет receipt, внутренний stateVersion и агрегаты при чтении. Даже при rejection deadline может продвинуться. |
| GET Q/feedback-history | `{beforeOrdinal?,limit≤20}` →page закрытых ранее открытых вопросов с text/options/ownAnswer/разрешённым feedback; порядок по ordinal DESC, cursor exclusive. Доступно во время RUNNING и после COMPLETED внутри call. | P/M; same binding/current rights; reveal/NEVER и CANCELLED guard применяются как в state; NOT_OPENED/future keys исключены. |
| GET Q/results | Role-filtered summary; M сводка, P только своё разрешённое состояние/результат. Query questionId для per-question detail. | P/M; quiz terminal;409 RESULTS_NOT_AVAILABLE до завершения; NEVER участнику возвращает hidden=true без scores/keys; CANCELLED reason без новых ключей. |

Служебные операции не browser API:

| Вызов | Контракт и правила |
|---|---|
| GET `/actuator/health` | Manager healthcheck, без business data. Readiness зависит от БД/миграций/единственного процесса; внешний Meet outage показывать как degraded, не завершать игры. Остальной actuator закрыт. |
| POST `/control` | Совместимый activate payload `schemaVersion:'1.0',activationId,pluginId:'quiz',pluginVersion,registryId,callId,activationSecret,initialContext`. Отсутствие operation=activate. Private authenticated ingress; idempotent binding. Commit STARTING+encrypted credential, вне transaction открыть SDK client/subscription, дождаться onConnected; затем под lock повторно проверить status/generation, commit ACTIVE и вернуть200 `{activationId,callId,status:'ACTIVE'}` в пределах4s при manager timeout5s. При timeout503 без ложного ACTIVE; повтор с тем же binding продолжает/повторяет startup без дублирующей подписки. Secret никогда не отдаётся UI/логам. Initial roster — только partial seed. После прежнего успешного ACK временный SDK disconnect отражается sdk_status=DEGRADED, а не сбросом Quiz. |
| POST `/control`, operation deactivate | **Уже существующий Manager payload**: `{schemaVersion:"1.0",operation:"deactivate",activationId,callId,pluginId,requestedBy,activationSecret}`. Поля requestId/pluginVersion/registryId в нём отсутствуют: не требовать их. Private ingress; constant-time проверка secret fingerprint и общего binding activationId/pluginId/callId. Идемпотентность по `(activationId,operation)` с неизменным binding. В транзакции STOPPED и текущая нетерминальная Quiz→CANCELLED(ACTIVATION_STOPPED), сохранить ответы/receipt, после commit отправить activation.ended и закрыть SDK/SSE ресурсы, вернуть200 `{activationId,callId,status:"STOPPED"}`. При deactivate до activate сохранить STOPPED tombstone с общим binding; поздний activate получает409 ACTIVATION_STOPPED и не оживляет activation. Дубликат deactivate возвращает200. Callback/startup/recovery сверяют generation и STOPPED перед записью ACTIVE, предотвращая гонку stop/start. |

### 6.3. Транспорт событий и восстановление

SSE — **invalidation hints**, бизнес-результат задаётся REST/БД. Клиент отправляет команды HTTP, подтверждённый snapshot получает GET. Не передавать через общий канал ответы, correct flags, статистику или персональные результаты. Это упрощает изоляцию и исключает утечку при ошибке multicast.

Envelope для M (для P заменяется поле версии, как описано в таблице ниже):

```json
{"schemaVersion":1,"eventId":"connection-id:42","type":"state.changed","activationId":"uuid","quizId":"uuid","stateVersion":42,"controlVersion":5,"reason":"ANSWER_ACCEPTED","serverTime":"2026-12-10T10:00:00Z"}
```

| Событие | Инициатор → получатели / обработка |
|---|---|
| `sync.required` | EventController при connect/reconnect → один клиент. Немедленно GET state; при новом quizId сбросить локальные selections/версии. |
| `state.changed` | afterCommit create/edit/ready/start/close/next/finish/deadline/answer/cohort change → M данной activation. P получает только общие control transitions и изменения **собственного** ответа; чужой answer/cohort change ему не рассылается. В envelope для P вместо global stateVersion — viewVersion; eventId — локальный per-stream seq, не общий счётчик. Объединять burst в один GET. Reason не содержит identity/selection. |
| `activation.ended` | Lifecycle reconciliation/control → activation subscribers; GET terminal state и прекратить команды. |
| `heartbeat` | StreamSession каждые15s → один клиент; serverTime, без domain transition. |
| `access.revoked` | Повторная проверка membership/token → один stream, затем close; никаких business payload. Клиент заново получает launch context либо показывает выход. |

Hub держит не список всех событий, а dirty flag/максимальную известную версию на activation для M и targeted dirty flag на subject для P, ограниченную очередь (например ≤8 hints) на stream; отправка вне DB lock через ограниченный executor. Coalesce до100ms. Медленный клиент отключается и делает resync. При разных afterCommit callbacks порядок hints может отличаться от commit; **полный порядок доменных событий не обещается**, строго упорядочены только принятые переходы в БД. M применяет snapshots с возрастающей stateVersion, P — viewVersion, в пределах quizId и request generation; устаревшие HTTP responses отбрасываются.

SSE с bearer: `fetch` + ReadableStream/AbortController, parser SSE (поддержка chunk boundaries, CRLF, multiple data lines). Native EventSource не умеет произвольный Authorization header, токен в URL запрещён. Connect регистрирует subscriber **до** sync.required: изменение между connect и GET не теряется; periodic GET сверяет truth даже при crash между commit и notify. Бизнес replay по Last-Event-ID не поддерживается; любой reconnect = свежий snapshot. Last-Event-ID не трактуется как квитанция обработки ответа.

При healthy stream целевой commit→moderator aggregate ≤1s (REQ-020): coalesce≤100ms + snapshot/query/network в оставшемся бюджете. Контрольный GET каждые5s и при visibilitychange; при оборванном SSE — fallback polling раз в1s с backoff при ошибках. Polling — режим деградации, не гарантия абсолютной задержки≤1s при сетевом сбое. Метрики и нагрузочный тест проверяют p95/p99 и согласованный профиль (Q-09). Redis Pub/Sub/outbox не нужны, поскольку потерянный hint исправляется snapshot; гарантия «каждое событие доставлено» не даётся.

## 7. Конкурентность и гарантии

**АР-06: DB locks + durable receipts + раздельные версии.** [PostgreSQL explicit locking](https://www.postgresql.org/docs/17/explicit-locking.html) — первичный справочник выбранного механизма.

- `controlVersion` изменяется при edit/ready/start/close/next/finish/deadline; ответы не инвалидируют moderator command. При automatic переходе версия увеличивается, устаревший close получает409.
- Внутренний `stateVersion` изменяется при любом изменении проекции, включая ответы/состав; общий revision moderator snapshot. Участник получает только viewVersion своего представления (§6.1).
- `answerRevision` увеличивается только у собственного Answer; две вкладки не могут молча затереть друг друга. New request с stale expected revision→409. Клиент не должен автоматически менять revision и повторять старое намерение.
- Receipt scope `(activationId,subjectId,requestId)`; одинаковое тело→тот же outcome, другое→409 IDEMPOTENCY_CONFLICT. Проверка receipt предшествует state guard. Срок receipt не короче срока хранения quiz; после удаления activation повторы→410/404, не новая игра. Детерминированные domain отказы можно сохранять receipt; invalid JSON/unauthenticated/503 до transaction не сохраняются.

| Конкурентный/аварийный сценарий | Гарантия |
|---|---|
| Одновременные ответы разных людей | Коротко сериализованы на activation lock, оба учтены ровно по одной строке; суммы по актуальному набору selections. Нагрузочный тест проверяет допустимость такой сериализации. |
| Дубликат после потерянного HTTP ACK | Receipt и ответ committed вместе; повтор возвращает прежний ACK без новой записи/голоса. |
| Два изменения ответа одного человека | expectedAnswerRevision делает победителя явным; проигравший409 и GET своего ответа. |
| Ответ против close/finish | Кто получил lock и прошёл decisionTime/guard первым, тот определяет порядок; ответ до close включён, после close отвергнут. Не обещать принятие по времени клика/начала HTTP. |
| Ответ ровно на deadline | time≥deadline сначала закрывает/продвигает; ответ старому questionId→409. Даже если scheduler задержан, поздний ответ не принимается. |
| Два moderator close/next | Receipt устраняет дубликат; разные requestId с одной expectedControlVersion дают один успех и409 второму; нет двойного пропуска вопроса. |
| Client lost hint / reconnect | GET свежего snapshot с ownAnswer; версия/quizId не позволяют откатить UI. Старый локальный selection не отправлять в следующий вопрос. |
| Позднее подключение | Новому участнику текущий OPEN и оставшееся время; cohort пополняется, закрытые вопросы не переоткрываются; пропущенное не восполняется автоматически. |
| Выход/reconnect участника | Ответы сохранены, cohort не уменьшается; identity подтверждает Meet; изменение user display name ничего не меняет. |
| Выход модератора | MANUAL/CLOSED ждёт любого другого подтверждённого moderator той же call; timed deadlines продолжаются. Автоматический выбор ведущего/пауза не добавляются. |
| Завершение звонка/остановка activation | Reconcile по host authority; CANCELLED с причиной, дальнейшие ответы запрещены. Если host недоступен — 503 для команд, а не ложный факт окончания. |
| Несколько quiz в разных звонках | Разные locks и ACL scope; общий пул с лимитами и fairness; нет глобального synchronized на весь сервис. |
| Process crash до commit | Нет ACK/изменения; retry безопасен. |
| Crash после commit до hint/ACK | Данные/receipt сохранены; reconnect/GET/retry восстанавливают. |
| БД недоступна | Нет optimistic success/буфера ответов в RAM;503, UI сохраняет неподтверждённый выбор с предложением повтора в ещё открытом вопросе. |
| Сервер восстановился | Поднять persisted activation/quiz, расшифровать credential, восстановить SDK subscriptions вне transactions и сверить полный roster/current call с Meet; catch-up deadlines. SDK не даёт replay, поэтому onConnected требует reconciliation. Если Meet недоступен, requests fail-closed503; SDK unavailable→sdk_status=DEGRADED с recovery retries. Readiness определяется DB/singleton и запуском локального recovery, не бессрочным ожиданием внешней сети; API показывает degraded без удаления игры. Ошибка ключа шифрования явно блокирует подписку/новый START этой activation, не создаёт пустую игру и не подменяет identity. |

DeadlineWorker: раз в250ms находит due IDs по индексам, обрабатывает каждую activation отдельной короткой transaction в общем lock order; после lock перечитывает guard/deadline, повтор job безопасен. Не держит JVM ScheduledFuture на каждый вопрос. При большом backlog ограниченный batch/время цикла, lag измеряется. Request catch-up использует тот же domain алгоритм. `TimeSource` в tests управляем, production читает clock_timestamp; absolute UTC + системная синхронизация времени БД, client countdown корректирует offset по serverTime и RTT, никогда не решает принятие.

**Одна реплика — явное ограничение.** Row locks защитят данные от случайного второго процесса, но RAM hub не уведомит клиентов на другом узле, scheduler/cleanup нагрузка удвоятся. Deployment replicas=1, без overlapping rolling update; дополнительно session-level PostgreSQL advisory lock на выделенном соединении с фиксированным application key: второй процесс не проходит readiness/не начинает jobs и API. При утрате lock connection процесс прекращает readiness/приём и завершает streams. Это ограждение ошибки запуска, не distributed leader election. Будущая горизонтальная масштабируемость потребует отдельного решения delivery/coordinator, сейчас не проектируется.

```mermaid
sequenceDiagram
  participant U as Участник
  participant API as Answer API
  participant M as Meet
  participant DB as PostgreSQL
  participant SSE as Hub
  U->>API: answer(requestId, questionId, expectedAnswerRevision)
  API->>M: проверить текущий subject/call/activation
  M-->>API: authenticated context
  API->>DB: BEGIN, lock activation/quiz, read receipt
  API->>DB: decisionTime, catch-up, guards, replace answer+selection
  API->>DB: receipt + versions, COMMIT
  API-->>U: принятый ответ/revision
  API->>SSE: invalidate после commit
  SSE-->>U: state.changed
  U->>API: GET state
  API-->>U: собственная безопасная проекция
```

```mermaid
sequenceDiagram
  participant W as DeadlineWorker
  participant DB as PostgreSQL
  participant U as Поздний ответ
  W->>DB: lock activation, close due Q, open next, commit
  U->>DB: lock той же activation, read receipt/time
  DB-->>U: старый Q уже CLOSED
  U->>DB: записать rejection receipt, commit
  Note over W,U: Если ответ получил lock раньше, всё равно проверяется decisionTime < deadline
```

## 8. Безопасность и новый контракт с Meet

**АР-07/Q-01 — принято: существующая авторизация Meet + scoped opaque grant, Plugin Manager без изменений.**

Проверено по `openvidu-meet/meet-ce/backend/src/middlewares/auth.middleware.ts`, `services/token.service.ts`, `services/request-session.service.ts`, `services/room-member.service.ts` и `services/plugin-activation.service.ts`: room-member token приходит в `x-room-member-token`, сервер уже проверяет подпись, room/member/user permission timestamps, revocation и текущую LiveKit identity/role. TokenService использует LiveKit API secret; этот secret и основной room-member token не передаются quiz. Подпись UI LaunchParams и initialContext не заменяют эту проверку.

1. Meet frontend с существующим room-member credential вызывает новый `POST /internal-api/v1/rooms/{roomId}/plugin-activations/{activationId}/launch-context`. Host переиспользует существующие room-member проверки и дополнительно проверяет current Room.sid, ACTIVE activation и identified доступ (аккаунт либо персональный identified_guest member). Общий anonymous доступ получает403 QUIZ_IDENTIFICATION_REQUIRED, даже если разрешён сам звонок.
2. Meet выпускает случайный256-bit opaque bearer grant TTL5min, scoped к pluginId=quiz/roomId/callId/activationId/stable subjectId. В существующем Redis Meet хранится SHA-256 hash token→контекст и expiry, не raw token. Запись включает проверенный источник личности/memberId/userId и отметку исходного room-member permissions epoch; роль не замораживается как пожизненное разрешение. TTL не превышает действительность исходной room-member сессии. Это временная авторизационная запись Meet, не новое хранилище quiz/не новый Redis service.
3. Frontend SDK получает grant и UI-контекст новым versioned `getLaunchContext()` через проверенный parent/source/origin/nonce/MessagePort. Legacy getLaunchParams остаётся UI API. Основной токен Meet остаётся у parent; accessToken хранится только в памяти iframe, не в URL/storage/logs. Ответ содержит expiresAt/roomId/runtimeCallId/activationId/subjectId/permissions/apiBaseUrl; subject и роль нельзя установить из body клиента.
4. Каждый browser REST request quiz проходит LaunchAuthenticationFilter: bearer передаётся service-authenticated `POST /internal-api/v1/plugins/quiz/context/verify` в Meet. Meet проверяет hash/TTL, binding, current membership/current call, role, revocation и актуальность исходного permission epoch теми же правилами платформы; возвращает active/current principal/permissions/expiry. Невалидный grant→401, отсутствие identified/current access→403, неверный binding→404/403 без чужих данных, недоступность Meet/его Redis→503. Quiz не декодирует JWT и не использует клиентскую role как authority. Service verify/roster защищены отдельным scoped credential `X-Quiz-Service-Key` и приватным ingress; constant-time сравнение random secret, не общий администраторский API key Meet. Ключ действует только на verify/roster, не даёт browser/room-admin права и не выдаётся iframe.
5. SSE проверяет grant на connect, повторно не реже15s и до expiresAt; отправляет только hints. Snapshot/команды проверяются заново. Refresh — повторный frontend-sdk.getLaunchContext() с актуальной room-member сессией parent; при revoke/нет полномочий выдача запрещена. Потеря временных Redis grants требует повторного bootstrap и не теряет шаблоны/ответы из PostgreSQL. Связанный subject определяется сервером из устойчивого memberId/userId и scoped к call; подтверждённый вход на другом устройстве восстанавливает то же участие. По имени/IP/непроверенному externalId не объединять.
6. Host roster endpoint возвращает roomId/current call/capturedAt/монотонный version и identified eligible subjects обоих ролей. Вызов из quiz — с отдельной service аутентификацией; initialContext остаётся seed. SDK events инициируют full reconcile, periodic1s служит safety net. После call end доступ к stored results закрывается; безопасный410 сообщает причину прекращения. Readiness quiz не зависит от бессрочного ожидания Meet; временный outage даёт503/degraded.

Library API использует ту же active activation/call авторизацию. Только current moderator комнаты читает определения/ключи и изменяет её общую библиотеку; отдельные аккаунты/аутентификационный сервер quiz и подготовка без активного звонка не вводятся.

Прочие меры:

- CORS только на `/api/v1/**` и static assets, необходимые sandbox modules: explicit `Origin:null` и локальные dev origins; allow methods GET/POST/PUT/OPTIONS, Authorization/Content-Type; credentials=false, Vary:Origin. Opaque origins других sandbox indistinguishable, поэтому CORS не авторизация; ни cookie, ни bearer в URL/localStorage/sessionStorage. OPTIONS не требует grant, реальные операции требуют. `/control`, actuator/admin не имеют browser CORS.
- Iframe сохраняет sandbox allow-scripts allow-downloads без allow-same-origin; storage demo отключить в production. Host не выдаёт plugin общий room-member token. CSP API/static, frame-ancestors допустимых Meet hosts, connect-src только нужных endpoints; quiz тексты plain text, без HTML/Markdown execution.
- Plugin Manager **не изменяется**. `/control` закрыт private routing/сетевыми ACL/ingress без обхода публичным app prefix/портом; используется existing HTTPS control URL и TLS server verification. mTLS client/изменения HttpPluginActivationNotifier не нужны. URL проходит Registry public-https-uri.
- ActivationSecret из control удостоверяет backend в plugin-sdk-java, не user, и никогда не идёт в UI, exception, metrics, access logs. Для restart хранится только зашифрованный credential; keyId/rotation/master key через deployer secrets, доступ к которому отдельно от backup БД. Raw grant/answer bodies/correct keys не логировать. SDK metadata allowlist не допускает переопределения Authorization/x-call-id.
- Запрещены client score/role/userId/acceptedAt/deadline как авторитетные поля; allowlist DTO и ownership checks обязательны. Приняты настраиваемые limits: portable JSON file1MiB UTF-8,≤1000 вопросов,≤100 вариантов/вопрос, title200/text4000/option1000 символов, timer1–86400s. Application HTTP/body limit учитывает envelope/authoring UUID overhead и не отменяет file limit. Стартовый нагрузочный gate —10 calls×30 participants, включая moderators, target commit→aggregate UI≤1s при healthy network/dependencies. Это проверяемый профиль одной реплики; увеличение — после измерения.
- Per-principal rate limit и max SSE connections (например2/subject, max global) в памяти, не Redis; роли/activation scope входят в ключ. Ошибки не раскрывают существование чужой activation; 409 для своего состояния с безопасной версией. Ограничения не должны блокировать нормальный burst simultaneous answers по согласованному профилю.

## 9. Тестирование

Ниже — стратегия будущей реализации; запуск полноценного проекта не заявляется. Frontend model tests фактически проверены в аудите, status см. frontend-analysis.

| Уровень | Обязательные проверки / инструменты |
|---|---|
| Domain unit | Матрица state×command×timer; allowChange true/false; exact/partial/no-key grading; reveal после закрытия/финала/never; ранний finish/NOT_OPENED; дедлайн t−1/t/t+1; catch-up нескольких periods. JUnit, управляемое время, без Spring. |
| PostgreSQL integration | Testcontainers PostgreSQL17, реальные Flyway migrations/FK/check/partial unique; atomic answer+receipt; REPEATABLE READ snapshot; rollback/crash boundaries; cleanup; не H2 mocks. |
| API/security | MockMvc + security-test: каждая role×operation, forged/missing/expired opaque grant, wrong scope/binding, unidentified subject, foreign call/activation/question/options, revoked membership, host503, ProblemDetail, CORS Origin:null/preflight, no credentials leakage. |
| Concurrency | Barrier/latch без случайных sleep: N одновременных subjects, дубликат request, idempotency hash mismatch, две вкладки/revision, answer vs close/next/finish/deadline; invariants counts, one OPEN, one answer, no late accept. Реальная БД/несколько соединений. |
| SSE | Реальный random-port server + HttpClient streaming: connect then change, initial sync, stale/reordered hints, coalescing, own projection GET, expired/revoked access, slow consumer, chunk parser, lost notify recovery, resource release после disconnect. MockMvc одного недостаточно для backpressure. |
| Host/SDK contract | Meet/quiz/frontend-sdk contract tests legacy params/new launch context, room.name vs Room.sid, claims/introspection/roster/control; role downgrade, reconnect, malicious sibling iframe. Backend SDK tests через in-process/локальный gRPC fixture как attendance: credentials/filter/callback/reconnect/close, без прямых production stubs. Dev fake Meet/SDK source только test profile. |
| E2E | Два browser contexts participant + moderator, отдельные clients; import invalid/valid, manual creation/export roundtrip, все timers/reveal policies, change answer, late join/reconnect, finish, second quiz in activation; без demo sessionStorage truth. |
| Recovery/operations | Убить process после commit/до ACK, поднять с той же БД, проверить receipt/ownAnswer/deadlines; DB outage, Meet outage, 2nd instance fencing, migration upgrade, proxy SSE timeouts, retention, no secret logs. |
| Нагрузка | Принятый профиль10 одновременных звонков×30 identified participants, в том числе moderators; burst submit/replace+aggregate updates, target≤1s при healthy dependencies. Измерять p95/p99, lock wait/pool/host verify latency, не обещать этот SLA при outages. |

Связь с REQ: domain REQ-001–019; API REQ-034–040; производительность/надёжность REQ-020–027; security REQ-028–033. Подробные тесты и критерии этапов — implementation-plan.

## 10. Эксплуатация и развёртывание

Конфигурация typed QuizProperties: PostgreSQL; host verify/roster/launch endpoints и service credential; StreamAPI target/TLS/truststore/metadata/startup budget; activation credential encryption key/keyId; allowed hosts/apiBase; limits; worker250ms; roster refresh1s; SSE heartbeat/reauth15s; run retention24h после конца call; private control ingress. Отдельных issuer/JWKS/launch signing keys нет. Secrets только через deployer; fake principal/source отсутствует в production.

Один bootJar со static frontend в Docker Java25 JRE, non-root, internal port8081, health/readiness endpoints. Reverse proxy `/apps/plugin-quiz/` сохраняет suffix и Authorization, отключает buffering для events, timeout больше heartbeat (например60s), не кэширует API, не открывает `/control` публично. Манифест1.1: plugin-id quiz, pinned plugin/frontend SDK/backend SDK versions, frontend.url-web, backend health/control, initial-state participants; media.input/output=[]; `backend.events.available-event-types` содержит непустой минимальный список из §12. `backend.actions` не добавлять: sendEvent не нужен. Registry schema1.1 уже поддерживает входящие platform events, её расширение для этого не требуется. Новый service имеет отдельную database/role в существующем PostgreSQL, сетевой/TLS доступ к StreamAPI, encryption master key; нет нового Redis/брокера.

Особенность baseline ingress (§2.1): `deployer/apps/calls/nginx/configs/nginx.conf.tmpl` проксирует `/v1/activations...` в Plugin Manager, а `/apps/plugin-attendance/` целиком в attendance. Само наличие HTTPS и образца app-prefix не доказывает приватность control. В EXT-05 не копировать для Quiz широкий маршрут без запрета `/apps/plugin-quiz/control` и других обходов; проверить доступность снаружи и достижимость control из Manager. Существующий Manager API route не использовать как browser bootstrap/доказательство пользовательских прав: Quiz по-прежнему проверяет Meet grant. Это наблюдение о шаблоне конфигурации, не результат проверки доступности работающего ingress.

Запуск после реализации: PostgreSQL17, StreamAPI и доверенная среда Meet с согласованными контрактами. Из `plugin-quiz/backend` выполнить `./gradlew bootRun`; `./gradlew check bootJar` запускает проверки и собирает приложение, включая npm ci/test/build. SDK поставляются через закреплённые artifacts: frontend SDK — согласованный secure выпуск либо отдельный CI шаг сборки из точного commit, Java SDK — `pluginsdk:plugin-sdk:1.1.0` с credentials GitHub Packages. Взаимное расположение исходников SDK и плагина не является условием сборки. gRPC native access на Java25 настраивается как в attendance.

Логи structured: correlationId/requestId, activationId/callId/quizId/questionId, outcome, duration/lock wait; subject — псевдоним при необходимости. Не логировать body, grant/secret/correct/selection. Ошибки HTTP через ProblemDetail `{type,title,status,detail,code,requestId,fieldErrors,currentControlVersion?}`, без stack trace клиенту; full stack на сервере без чувствительных данных. Доменные409 не ERROR stack на каждый случай.

Метрики без высококардинальных ID labels: active quizzes/streams, accepted/rejected/duplicate by code, command latency, DB pool/lock waits, deadline lag, hint→snapshot latency, host failures/roster age, disconnect/slow consumer, cleanup count; health readiness DB+singleton. Алерты: due lag>1s устойчиво, рост503/lock timeout, stale roster, connection leak. Конкретные thresholds Q-09. Runtime shutdown: снять readiness, прекратить новые mutations, дождаться коротких transactions, close SSE, остановить workers/pool. БД не очищается на shutdown.

Очистка: RAM streams освобождаются при close/error/watchdog, token buckets по TTL; terminal activations/Quiz/Answers/Receipts удаляются батчами через24h после подтверждённого конца call (не просто после FINISH, если звонок ещё идёт). Нетерминальные игры не удаляются молча по возрасту; неизвестный host status→degraded. Шаблоны комнаты не попадают в run cleanup и живут до явного удаления current moderator. PostgreSQL backup/restore и fsync/synchronous_commit не отключаются; RPO при потере всей БД и DR — эксплуатационные gates, не обещание zero loss.

## 11. Существенные решения и альтернативы

| ADR | Проблема / варианты | Выбор, последствия и риск |
|---|---|---|
| АР-01 | Как совместить новый Java25 backend с платформой: встраивание в Quarkus Manager / отдельный сервис / набор микросервисов | Один Boot backend как attendance. Хорошая изоляция и простая сборка; ещё один deployable, зависит от доступности host contracts. |
| АР-02 | Шаблоны между звонками и независимый проход | Общая room library QuizTemplate(DRAFT/READY), редактирование только current moderators в звонке; каждый Quiz хранит собственную immutable after START копию. Нет межкомнатной/личной библиотеки. |
| АР-03 | Cohort и права отвечающих | Identified speakers+moderators, late admission до close, leave не уменьшает cohort; moderator отвечает и сохраняет ключ/статистику. |
| АР-04 | Надёжность и хранение | Приняты PG recovery/one replica, template до явного удаления, run/answers24h после конца call. Existing Redis Meet только для grant hash/TTL, не Quiz cache или business truth. |
| АР-05 | Business realtime и platform SDK решают разные задачи | REST+fetch SSE для Quiz; обязательный Java SDK subscribeEvents для platform events и обязательный frontend SDK для запуска. sendEvent→LiveKit для Quiz отложен: требует iframe relay/нового browser API и не даёт replay; actions уже разрешены schema1.1. Это не отказ от SDK; WS/STOMP/broker избыточны. |
| АР-06 | Конкурентность: JVM locks / optimistic retry / DB serialize per activation | DB row locks + receipts + control/answer/state versions. Простые атомарные инварианты; большой call сериализует ответы, предел проверяет нагрузочный тест. |
| АР-07 | Пользовательская авторизация с существующей платформой | Meet room-member validation→scoped opaque grant→service verify на каждый request; grant state в существующем Redis Meet, Quiz truth в PG. Без отдельного JWT/JWKS и без изменения Manager. |
| АР-08 | Рестарт/несколько реплик | PG persisted state, deadline catch-up, singleton advisory fence. Предсказуемое восстановление; нет HA/zero-downtime rolling, это не распределённая архитектура. |
| АР-09 | Обязательное взаимодействие через SDK | Java SDK получает platform events; frontend SDK получает UI/secure launch context после согласованного расширения. Нужны encrypted activation credentials и SDK lifecycle recovery. SDK не подменяет проверку роли пользователя или постоянное хранилище Quiz. |

Открытые вопросы и конфликты не разрешены молча; при изменении решения синхронно обновить requirements supplemental proposals, frontend-analysis, архитектуру и этапы плана. Проверка покрытия всех40 исходных требований и Figma дополнений приведена в implementation-plan.

## 12. Обязательное использование SDK и границы доработок

### 12.1. Backend: plugin-sdk-java

`SdkCallEventSource` использует публичные классы `pluginsdk.PluginClient`, `EventFilter`, `EventListener`, `Subscription`, `SubscriptionEnd`/`StreamFailure`. Это выбранный путь будущей production реализации, а не зависимость только для build. Существующий adapter attendance (`service/streamapi/StreamApiEventSource.java`) — образец; его domain не импортируется.

Минимальный список подписки/манифеста: `participant.joined`, `participant.left`, `participant.connection_aborted`, `participant.reconnecting`, `participant.reconnected`, `participant.kicked`, `call.ended`. Медиа/chat не нужны. Вызов `subscribeEvents` получает именно runtime `callId=Room.sid` и activation-scoped credentials, filter без participant restriction для состава всего call. На одну activation registry держит один SDK client/Subscription и startup future, закрывая/заменяя их атомарно в RAM; разные активации не делят credentials.

| Callback / событие | Действие quiz |
|---|---|
| `onConnected` (первое и после reconnect) | Фиксировать sdk_status CONNECTED, завершить startup future; запросить полный host roster/current call. Первое ACTIVE ACK только после connection, но connection не доказывает актуальность roster. |
| participant joined/left/kicked/reconnecting/reconnected/connection_aborted | Проверить event.callId/activation binding; coalesce запрос reconciliation. Без role в event не назначать moderator/eligibility по одному событию; сохраняются server verify и roster. Не удалять принятый ответ/закрытый cohort на leave. |
| `call.ended` | Приоритетная host сверка; при подтверждении закрыть activation/Quiz по Q-07. При недоступном host — пометка pending end/degraded и запрет нового START до сверки, без ложного подтверждения окончания. |
| `onDisconnected` | DEGRADED/roster stale; дать SDK выполнить собственный reconnect/backoff. Не создавать параллельную подписку на каждом callback. Таймеры/PG truth продолжают работать, авторизация всё равно через host verify. |
| `onFailed`/terminal `completion()` | Закрыть client/Subscription ровно один раз; supervisor с bounded exponential backoff+jitter восстанавливает только нужную non-stopped activation, без retry storm. REMOTE_COMPLETED не равно доказанному call ended. |
| stop/retention/shutdown | Cancel recovery work, закрыть Subscription и PluginClient; ciphertext удалить по общей политике после stop/retention, master key не хранить в таблице. |

Обработка повторов/порядка: SDK event.id помогает bounded RAM dedup, но не является гарантией exactly-once. События инициируют идемпотентную сверку, не увеличивают счётчик ожидаемых/ответивших напрямую. Запоздалые snapshots не применяются по host version. Periodic roster poll1s остаётся safety net против пропущенных SDK events, а также средством проверки ролей; новый брокер/хранилище не нужен. При перегрузке callback queue сворачивается до dirty flag и последующей полной сверки, а не теряет подтверждённые Answer.

Recovery credential: при доверенном activate зашифровать activationSecret AES-GCM с уникальным nonce/AAD binding; `secret_key_id` выбирает key из secrets configuration. При process restart расшифровать и восстановить подписку, затем полный reconcile из-за отсутствия replay. Нельзя рассчитывать, что Manager повторит уже успешный control после каждого рестарта. Ротация master key — прочитать старый keyId, перешифровать новым под lock и сохранить атомарно; до окончания migration старые keys доступны. Отсутствующий/неверный key даёт явный diagnostic без ciphertext/plaintext в логах и blocked SDK recovery; не менять сам secret локально. Отдельный manager endpoint получения credentials не требуется.

Наблюдение для проверки совместимости E1/E2: `plugin-sdk-java/build.gradle.kts` релиза1.1.0 закрепляет proto source StreamAPI на commit `975f319fdc8e4dc3e1c4d6ff40a4950449ef3c6d`, а выбранный server/image baseline — `06fae98daa073fc72dc5202d8d37ba08036f7aaa` (§2.1). Это разные ревизии источников, не доказанная несовместимость: проверить реальные subscribe/auth/filter/callback сценарии выбранной пары. Не обновлять proto вручную внутри Quiz и не заменять SDK прямыми stubs. Исходная сборка SDK получает proto через raw GitHub; при CI сборке из source нужен соответствующий сетевой доступ, готовый Maven artifact остаётся выбранным production dependency.

Изменения `plugin-sdk-java`/StreamAPI **не требуются** для выбранных вызовов: methods/events уже есть. Требуются только подключение dependency/adapter в quiz и конфигурация доступа. SDK не предоставляет current user permissions, full roster/replay или browser auth — не приписывать ему эти возможности.

Текущий `PluginClient.Builder` предоставляет `plaintext()`, `activation(...)`, `metadata(...)`, `build()`; по умолчанию использует TLS через ManagedChannelBuilder. Отдельных setter для CA/client certificate/connect timeout в нём нет. CA provisioning выполняется доверенной цепочкой/JVM truststore и проверяется integration test; startup4s — application-level ожидание callback, не выдуманный SDK builder method. Plaintext допустим только в согласованной защищённой dev/internal среде. Защита Manager→control выполняется private ingress/ACL без изменения Manager и не относится к SDK→StreamAPI.

### 12.2. Frontend: frontend-sdk

В baseline §2.1 повторно изучены `frontend-sdk/src/{sdk,bridge,types,messages,validation,index}.ts`, README/package/test. API имеет только `init(options)`, `getLaunchParams()`, `destroy()`, correlation requestId, timeout и shape validation. `Bridge.onMessage` **уже проверяет** `event.source === window.parent`; origin не проверяется, legacy targetOrigin — `*`. `parseLaunchParams` возвращает allowlist legacy полей: добавление token в старый reply не создаёт auth API. SDK пока не имеет HTTP client, event subscription, role, activationId или проверяемого launch grant. Metadata0.1.0 не является точным идентификатором исследованной сборки.

Для production предлагается **версионированное расширение этого же SDK**, а не обход собственного SDK:

- Сохранить `getLaunchParams()` для UI и совместимости; через него получать call/user/session для отображения. Результат никогда не удостоверяет пользователя перед backend.
- Добавить `getLaunchContext()` (новый предлагаемый метод, в0.1.0 отсутствует) и соответствующие request/result/error сообщения с `schemaVersion:1` и runtime validator. Результат: `{launchParams,activationId,roomId,runtimeCallId,subjectId,permissions,apiBaseUrl,accessToken,expiresAt}`. UI permissions подсказка; backend проверяет opaque grant через текущий host context. Поля совпадают с host launch-context response через явный mapping `callId→runtimeCallId`.
- `roomId=room.name`, `runtimeCallId=Room.sid=launchParams.call.id`, `launchParams.session.id=participant.identity`; `subjectId` — согласованный стабильный call-scoped субъект, а не произвольный user.id. Backend wire использует callId=runtimeCallId. Test mapping обязателен.
- Новый secure bridge SDK проверяет parent/source/origin и handshake nonce, переключается на MessagePort; legacy wildcard режим не используется для передачи credential. Host origin задаётся доверенной конфигурацией integration, не untrusted message payload.
- На refresh повторить `getLaunchContext()` с новым requestId; истёкший/отозванный grant не заменять параметрами URL/демо. `destroy()` закрывает port/listeners и pending requests. На отсутствие поддержки новой версии — явная UNSUPPORTED_HOST_PROTOCOL, без insecure fallback.
- Quiz `Embedded`/production session использует **экземпляр этого SDK** и его методы; не пишет отдельный direct postMessage credential bridge и не читает DOM атрибут роли. REST/SSE API client остаётся в quiz: данный SDK не заявлен универсальным транспортом бизнес-команд.

Необходимые изменения вне плагина:

1. **`frontend-sdk`**: types/messages/validators/bridge/public methods/tests и README, совместимый выпуск с fixed version. Существующий parent-source check сохранить; origin/nonce/MessagePort и новый credential method ещё предстоит добавить. SDK не должен встраивать quiz-specific domain/API.
2. **Meet frontend**: расширить уже существующий `PluginIframeWindowComponent.onMessage` для нового SDK protocol и secure credential delivery; сохранить legacy getLaunchParams и source/current-context проверки. Добавить activation/origin/nonce binding, token refresh/disposal. Точные файлы — EXT-02; существующий embedded IframeBridgeService решает другую задачу.
3. **Meet backend**: небольшое расширение существующих plugin routes/controllers/services — launch grant/service verify/full roster/current call с переиспользованием room-member auth и revocation. Оно допускается DEC-17, подтверждено историей §2.1; общая авторизация, OpenVidu/LiveKit core, готовые activate/deactivate не переписываются.
4. **Deployer/CI**: private control network/ingress без правки Manager, service credentials quiz→Meet, StreamAPI connectivity, encryption master key и SDK artifact supply. Registry schema1.1 достаточно. Manager code остаётся неизменным.

Полный перечень файлов, зависимостей, проверок и статуса необходимости — [implementation-plan.md, §5](implementation-plan.md#5-доработки-вне-плагина-и-зависимости-поставки). Реальные plugin events через sendEvent→LiveKit→frontend-sdk не добавляются без продуктовой необходимости: это потребует отдельного API frontend SDK и iframe relay; schema1.1 actions уже поддерживает. Текущий scope уже обеспечивает содержательное использование обоих SDK.

## 13. Принятые дополнения и критерий готовности к началу

Согласование Q-01–Q-16 завершено на уровне продуктовых/архитектурных решений, см. open-questions §6. Исходные40 REQ/AC сохранены, принятые уточнения DEC дополняют их. Ранее отвергнутые варианты (anonymous participation, moderator exclusion, RAM fail-stop, no template library, launch JWT/JWKS, изменение Manager для mTLS) не являются выбранным scope.

Библиотека включена в E3/E7/MVP: moderator создаёт/импортирует и сохраняет шаблон общей комнаты, выбирает его в следующем call и создаёт независимый READY run. В текущем caller context требуются account/identified guest и active membership; ACL template определяется room, а не автором. Шаблон не доступен обычному participant и не исчезает через24h; run/Answer/Receipt очищаются через24h после подтверждённого конца call. Остановка activation доставляется существующим Manager deactivate/control; окончание call определяется platform event/host current-call reconciliation. Новый stop API и изменения Manager не требуются.

У модератора один подтверждённый subject и один ответ на вопрос, даже если открыты две вкладки/режима. UI управления дополнен AnswerForm; same answerRevision/idempotency guards, включая no-change. Его привилегированный доступ к ключу/статистике сохраняется и при reveal NEVER; ограничение NEVER применяется к обычной participant-проекции.

Оставшиеся проверки (доступность SDK artifacts, настройка service secrets/сети, миграции, фактическое достижение нагрузки, recovery/ingress tests) являются явными задачами E1–E11. Для начала отдельной реализации не требуется ещё одно продуктовое решение. Код/зависимости/конфигурация в задаче согласования не менялись.

## 14. Уточнения реализации E0/E1 — 11.12.2026

Нормативные versioned контракты: [contracts/v1](../contracts/v1/host-integration.md), включая browser/host OpenAPI, JSON Schema, policies и integration-pins. Remote refs совпали с §2.1; branch HEAD plugins уже содержит ancestry актуального main и Quiz frontend, merge не требовался. Смежные рабочие деревья могут быть на старых ветках и содержать пользовательские изменения; использованы точные git objects, они не изменялись.

- **АР-03 уточнение:** cohort — накопленные подтверждённые admission под lock до close. Join перед close без наблюдения/принятого ответа может не учитываться; delayed события не меняют CLOSED. После downtime исторический roster не реконструируется: persisted seed для пропущенных интервалов, cohort_basis=RECOVERY_LAST_KNOWN/cohort_observed_at; свежий roster только для ещё OPEN после catch-up. Эти поля вне E1, добавить в E3/E8. Детали и тесты — host-integration.md.
- **АР-04 уточнение:** independent lifecycle poll60s обходит в том числе STOPPED/tombstone после закрытия SDK. Service endpoint не требует ACTIVE activation; unknown room разрешается по полному LiveKit listRooms, existing getRoom/listRooms есть в Meet baseline. Confirmed ENDED сохраняет actual endedAt либо first confirmation (ограничение точности); outage не означает конец. Purge24h от anchor, templates сохраняются. Реализация E2/EXT-03/E9, alerts на unconfirmed age обязательны.
- **АР-07 уточнение:** Manager не предъявляет caller certificate/header. Требуется default-deny изоляция именно Manager→control ingress→Quiz, закрытие direct/shared-network обходов. Просто скрытый публичный URL либо общий internal network gate не проходит. E1 все пути кроме health закрыты; сеть EXT-05/E10 пока не реализована.
- **BOM:** SDK исходно gRPC1.84.0/protobuf4.34.2; Boot4.1.1 разрешает gRPC1.83.1/protobuf4.35.1, Guava33.7.2-jre runtime. Versions не force-ятся. Реальный SDK smoke и local gRPC subscribe/filter/event test прошли; events.proto между SDK proto commit и server baseline идентичен. Это не проверка deployed StreamAPI auth/TLS. Protobuf выдаёт Java25 Unsafe deprecation warning, build/test не падают.
- **E1 граница:** domain и activation schema/API отсутствуют; только V1 runtime marker, config, закрытый SecurityFilterChain, infrastructure. Frontend legacy SDK source-pinned, secure release E2; jar включает demo static только после успешного build, HTTP E1 его не открывает. Node/Gradle/BOM версии сохранены, CI clean check обязателен.
- **АР-08:** fence использует DriverManager physical connection вне Hikari, stable key, bounded connect/socket timeout; потеря обнаруживается poll1s + timeout≤2s, readiness и traffic закрываются, автоматического переизбрания нет. jobs/SSE появятся позже и должны следовать этому gate.

Задержку host verify, количество вызовов и snapshot amplification измерять по [плану нагрузки](load-test-plan.md), без auth cache. E0/E1 evidence и оставшиеся gates: [e0-e1-report.md](e0-e1-report.md).
