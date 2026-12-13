> User scope decision13.12.2026: AC020 requires one call with30 participants and aggregate latency <=1s.10x30 is supplementary capacity evidence, not a release gate. No further performance optimization for300 participants. This supersedes older profile statements in this document; business/security requirements remain unchanged.

# Минимальный план завершения интеграции Quiz

Целевая архитектура в целом согласована; план сокращён по уточнению заказчика. Потребителей secure launch v1 нет, старые данные интеграции разрешено удалить. **Сейчас изменяется только документация; реализация, очистка данных и публикация не начаты.** Основания — [ревью](platform-integration-review.md); контракты — [архитектура](generic-plugin-integration-architecture.md) с точечными упрощениями §3–4.

## Обязательный scope

Убрать Quiz policy/hardcode из production Meet и общего SDK, закрыть object authorization roster/lifecycle, перенести quiz:* и eligibility в Quiz, обновить consumers/configuration и закончить исходную приёмку Quiz. E0/E1, продуктовые требования и бизнес-архитектура не пересматриваются. Переиспользовать существующие services, clients и тесты; без provider/framework layers.

## 1. Контракт и frontend SDK

**Компоненты:** plugins `contracts/v1/host*` и связанные host fixtures; frontend-sdk `types.ts`, `secure-launch.ts`, `secure-bridge.ts`, exports/tests. Ветка SDK `feature/42/secure-launch-contract`, PR #3.

**Изменения:** заменить Quiz permissions/error/path whitelist platform facts и pluginId; secure payload `schemaVersion:2` без поддержки v1 и negotiation. Сохранить flat SDK options, добавив expected pluginId; методы и transport не переписывать. API base поступает только от проверенного host: SDK проверяет форму HTTPS URL и binding, Meet — разрешённый destination. Отдельный каталог API allowlists в SDK не нужен. Обновить существующие host schema/OpenAPI/examples на одном месте, без второй ветки реализации/контрактов. Definition/control/business API остаются прежними.

**Тесты:** адаптировать parser/transport/legacy suite; добавить другой pluginId/API prefix, plugin/activation/destination mismatch и отказ Quiz-specific payload/error. Сохранить origin/source/correlation/expiry/refresh/destroy проверки.

**Готово:** SDK production свободен от Quiz; `init()/getLaunchParams()/destroy()` legacy совместимы, `getLaunchContext()` выдаёт новый контракт. Один exact SDK artifact закреплён для Meet и Quiz. Публикация — только при будущей реализации.

## 2. Meet: адаптировать существующий срез и исправить object authorization

**Компоненты:** `QuizContextService`, `QuizServiceAuthService`, `QuizRosterVersionService`, `quiz-context.routes.ts`, `requireActiveQuiz`, environment/DI/server wiring; `PluginIframeWindowComponent` и tests. Ветка `feature/42/quiz-host-backend`, PR #21. Зависимость: контракт этапа 1.

**Изменения:**

- Преобразовать существующие services/routes в generic integration; убрать plugin/path/config/error hardcode и role→quiz:* mapping. Возвращать подтверждённые identity/current role/canonical platform permissions, включая anonymous assurance. Бизнес-допуск проверяет Quiz. Сохранить TokenService, shared access helper, epochs/revocation и LiveKit checks без оптимизационного переписывания.
- Минимальная конфигурация на pluginId: один API base, service key, socket-source ACL и scopes. Без копирования версий/manifests/frontend URLs: их уже получает `PluginActivationService` через Manager. API — HTTPS на origin зарегистрированного frontend; несколько версионных targets/cross-origin API сейчас не требуются. Валидировать существующим zod, без нового config framework.
- В существующий opaque Redis grant добавить pluginId/audience; проверять service principal и activation/call/session/subject, current access и Manager ACTIVE. Сохранить hash/TTL, TLS/ACL; запретить общий ключ всех плагинов и positive auth cache.
- Private roster/lifecycle адресовать по activationId. При каждом запросе проверить scope и `credential.pluginId === Manager.activation.pluginId`, callId получать от Manager. Roster требует ACTIVE; lifecycle допускает STOPPED без user grant/SDK/активной registration. Использовать existing GET activation, работающий после route cleanup. 404/503 не означает ENDED; fallback на caller-provided callId запрещён.
- В roster выдавать минимальные платформенные sessions/facts, перенести Quiz eligibility в Quiz. Сохранить version reservation/freshness/SID guards. Переименование не обнуляет counters сохраняемых calls; простой переход на новые тестовые calls описан в §5.
- В iframe снять `pluginId === 'quiz'`, сверять context с registration/plugin/call/session, обновить DTO и SDK. Сохранить MessageChannel, opaque origin/source, generation/cleanup; исправить уже обнаруженный lint изменяемого файла.

**Тесты:** переиспользовать auth/host/iframe suites. Добавить валидный credential B против grant/roster/lifecycle активации A, подмену activation/SID и отсутствие scope; own lifecycle после STOPPED/route cleanup и stop-before-activate; 404/503 без ложного ENDED. Сохранить revocation/role downgrade, malformed requests/dependency failures, sibling/navigation и legacy проверки. Второй pluginId проверяет клиент этапа 4.

**Готово:** production Meet независим от Quiz; конфигурация другого pluginId достаточна; чужие активации/звонки недоступны; private endpoints fail-closed. Backend/frontend checks и lint проходят. Upstream components не меняются.

## 3. Quiz: локальная policy и адаптация integration boundary

**Компоненты:** `MeetContextClient`, `LaunchPrincipal`/`LaunchAuthenticationFilter`, `RosterReconciler`, `CallLifecycleMaintenance`, frontend `api.ts`/bootstrap/session adapter, SDK dependency и host fixtures. Ветка `feature/42/plugin-quiz-backend`, PR #11. Зависимость: этапы 1–2.

**Изменения:** преобразовать platform DTO в прежний principal с локальными quiz:* обычной policy-функцией/классом: identified account/personal-member + meetingJoin + speaker/moderator; manage только moderator. Ту же eligibility применить перед существующим roster dedup/cohort. Для anonymous — собственная ошибка Quiz. Roster/lifecycle client передаёт activationId и сверяет response binding с PG; после stop продолжает прежний retention poll. Изменить service header и SDK в существующих clients. Frontend сохраняет credentials:'omit', no-store, redirect:'error', refresh/UI cleanup/SSE.

**Тесты:** обновить существующие auth/client/roster/SSE fixtures; проверить mapping/anonymous denial/moderator answer, foreign bindings и lifecycle после stop. Запустить существующие unit/PG security, concurrency, deadline, privacy, recovery/retention и frontend/browser suites; добавлять только проверки изменённых границ.

**Готово:** бизнес-права и eligibility находятся в Quiz; current authority проверяет role/revoke. Business API, PostgreSQL V1–V5, receipt/admission/timer semantics и прежняя функциональность сохранены. E0/E1 и бизнес-слои не переработаны.

## 4. Deployer и оставшаяся приёмка Quiz

**Компоненты:** Quiz Meet overlay/config/secrets, service TLS proxy/NGINX private deny, существующие integration/image/SDK pins и runbook. Ветка `feature/42/quiz-deployment`, PR #110. Зависимость: этапы 1–3; использовать прежние сети/listeners/CA/DB provisioning.

**Изменения:** заменить `MEET_QUIZ_SERVICE_*` универсальным config mount с отдельным secret на pluginId; обновить service routes/private deny/pins, удалить старый service path. Сохранить Manager-exclusive control ACL, socket-source checks, TLS CA/hostname и отсутствие direct/public обхода. Private prefix закрыт независимо от UI flag. Lifecycle credential сохраняется до обработки своих stopped activations. Не добавлять sidecars/инфраструктурные сервисы и не менять DB/encryption provisioning.

**Тесты:** existing network-smoke с обновлёнными contracts/routes; real Manager control/private deny/TLS и целевой legacy attendance launch/participants/report/deactivate smoke. На имеющемся isolated stage закончить открытые Quiz gates: реальная authority цепочка, два браузера, role revoke/refresh, stop/call end/retention; существующие recovery/load проверки 10×30 и commit→aggregate ≤1s. Не создавать отдельную программу модернизации/приёмки всей платформы.

**Минимальный клиент расширяемости:** маленький static клиент `integration-probe` в существующем host/browser fixture, публичный SDK, другой pluginId/API prefix, отдельный credential/config entry. Echo/verify обработчик и Manager activations — в существующем test harness. На одинаковой сборке Meet/SDK получить/обновить context; поменять grants/credentials/activationIds A/B и проверить отказ, включая общий origin/разные paths. Не создавать самостоятельный backend/control/Java SDK subscription/deployment второго плагина. Реальные Manager ownership/lifecycle cases уже проверяются для Quiz на стенде.

**Готово:** source scan с просмотром совпадений подтверждает отсутствие Quiz-зависимостей в production Meet/SDK; synthetic клиент не требует source edits; foreign grants/calls/activations изолированы; attendance и Quiz работают; credentials не попадают в URL/wildcard postMessage/storage/logs. Существующие security/concurrency/recovery/browser/load gates пройдены в пределах исходных требований, pins соответствуют артефактам. Новые tests — только contracts/security/extensibility, остальные suite переиспользуются.

## 5. Простой переход и порядок поставки

Потребителей secure v1 нет: заменить контракт и consumers одним согласованным обновлением. Не нужны dual support, drain на 24h, subject mapping, counter transfer и migration tooling. В будущем выполнении допускается очистка **только старых данных Quiz/его grant и observation state** на точно определённой среде без сохраняемых consumers/calls. Не удалять attendance, общие Redis/Mongo collections, комнаты/активации других плагинов, платформенные БД или пользовательские изменения. Если counter общий для SID — использовать новые calls, не сбрасывать запись живого call. Это упрощает переход, а не изменяет штатный retention новых Quiz runs.

Порядок: SDK artifact → Meet и Quiz на одинаковый package/hash → deployment config/private deny/pins → согласованный запуск пары → существующая приёмка Quiz. Продолжить текущие ветки/PR #3, #21, #11, #110; без параллельных реализаций. Attendance не требует нового SDK artifact. Нормативную host документацию/pins актуализировать по фактической реализации. В этой задаче ни очистка данных, ни публикация, ни merge/deployment не выполняются.

## Условные изменения и отложенные улучшения

| Категория | Действие / условие |
|---|---|
| Только при необходимости | Настроить недостающие stage secrets/CA/network attachments по existing overlays; менять рабочие ACL/TLS лишь если topology не обеспечивает требуемую изоляцию |
| Только при существенном дефекте | Исправить блокирующий Quiz приёмку дефект; SQL snapshot/load оптимизировать только при подтверждённом нарушении требования, без ослабления verify. Для дефекта запрещённого upstream component представить evidence и минимальное предложение отдельно, не менять его код |
| Техдолг | Auth-call dedup/сокращение повторных Redis/Mongo/LiveKit обращений, batching/in-flight coalescing, query redesign, новые метрики/benchmark framework сверх существующего load plan |
| Техдолг | Несколько targets на plugin/version, hot reload, одновременно активные rotation credentials, отдельный permission exposure catalogue. При необходимой смене ключа достаточно согласованной замены config/client с кратким fail-closed перерывом |
| Исключено | Live-v1 migration/rollback machinery, универсальный fixture framework, полноценный второй плагин, новая инфраструктура/IAM/gateway, multi-replica и модернизация платформы |

Обоснование отказа: `PluginActivationService.prepare/activate/status` уже получает selection/Registry/frontend URL от Manager; повторный каталог не нужен. `QuizContextService` и SDK `SecureBridge` уже реализуют access checks/hash+TTL/MessageChannel — их нужно адаптировать. `RosterReconciler` уже выполняет dedup/admission, `CallLifecycleMaintenance` — независимый stop retention. Отсутствие v1 consumers и разрешённая очистка снимают миграционную совместимость, но не проверки новых grants/counters и не retention после перехода.

## Что сохраняется и насколько сокращён scope

| Репозиторий | Осталось / сокращение относительно предыдущего плана |
|---|---|
| frontend-sdk | Только DTO/parser/binding и flat option pluginId; transport/legacy сохраняются. Убраны nested options redesign, дублирующий API allowlist и version negotiation/compatibility. Небольшой локальный diff |
| openvidu-meet | Основной обязательный объём остаётся: existing service/route/iframe adaptation, per-plugin auth/object ownership. Убраны versioned target catalogue, сложная rotation, counter migration, auth-call оптимизация и новый config layer. Backend/frontend объединены в один этап |
| plugins | Только integration clients/policy/fixtures и SDK pins; без subject/data migration tooling и отдельного synthetic backend. PostgreSQL V1–V5, business API/domain, library/grading/reveal, timers/receipts/SSE/recovery/retention алгоритмы сохраняются |
| deployer | Mount минимального config, service routes/deny и pins. Existing control/TLS/network/DB/encryption provisioning сохраняется; убраны version catalogue, migration/rotation orchestration и отдельный deployment второго плагина |
| Manager, Registry, StreamAPI, Java SDK, OpenVidu/LiveKit core | **Ноль изменений исходников и новых релизов SDK/core.** Existing activation/control/status/manifest/events используются как есть |
| Attendance | **Ноль изменений кода/API/dependencies**, только целевой regression smoke |

Вместо семи этапов P0–P6 — четыре рабочих этапа, без глобального rebaseline и миграционного проекта. Ориентир **6–10 инженерных дней вместо 11–18**, при готовом стенде и без новых существенных дефектов. Сокращение за счёт исключённой миграции, каталогов и probe backend, а не безопасности/Quiz приёмки. Проценты строк кода до реализации не оцениваются.
