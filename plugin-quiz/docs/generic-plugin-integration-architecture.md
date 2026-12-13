> User scope decision13.12.2026: AC020 requires one call with30 participants and aggregate latency <=1s.10x30 is supplementary capacity evidence, not a release gate. No further performance optimization for300 participants. This supersedes older profile statements in this document; business/security requirements remain unchanged.

# Универсальная интеграция плагинов: предлагаемая архитектура

Статус: **архитектура в целом согласована; scope упрощён по уточнению заказчика**. Потребителей secure v1 нет, разрешена очистка старых данных интеграции. Конфигурация и SDK options ниже точечно упрощены; модель авторизации сохраняется. Действующие `contracts/v1/`, DEC и production API этим документом не изменяются, реализация не начата. Основания исследования — [ревью](platform-integration-review.md); актуальный scope — [план](platform-integration-refactoring-plan.md).

## 1. Выбор варианта

| Вариант | Сложность и безопасность | Совместимость / объём |
|---|---|---|
| **A. Generic adapter в существующем Meet, opaque grants, конфигурация каждого плагина** | Сохраняет текущую authority без передачи основных credentials. Нужны object authorization и явный service principal. Без нового сервиса/БД | Рекомендуется. Меняются Meet/SDK/Quiz/deployer, legacy launch сохраняется; Manager/Registry/StreamAPI/Java SDK без code diff |
| B. Перенести current identity/roster/grant issuer в StreamAPI/Manager | Для identity потребуется вызов Meet или копирование room/member/user/revocation модели; существующий event stream не решает snapshot/replay/post-stop | Больше контрактов, gRPC/proto/SDK releases, два trust adapter вместо одного. Сейчас не обоснован |
| C. Локально проверяемые JWT grants | Не устраняют проверку current role/revocation/activation; при offline verification появляется stale authorization. Добавляют signing/JWKS/key rotation | Не дают доказанного выигрыша при требовании current checks. Оpaque grants уже работают |
| D. Gateway/новый IAM/policy engine | Новый control plane и дополнительная точка доверия, без отсутствующей сегодня обязательной возможности | Отклонён как избыточный |

Выбран A. Дополнительный плагин на существующих возможностях добавляется manifest registration, target/scopes/service provisioning и собственным backend/frontend. Ни один общий компонент не получает проверок его pluginId или бизнес-прав. Новая **платформенная** возможность в будущем может потребовать реализации, это не обещание заранее поддержать любую бизнес-функцию.

## 2. Границы ответственности

| Компонент | Ответственность в целевой модели |
|---|---|
| Meet backend | Проверенная identity и её вид, membership/revocation/current role/выбранные платформенные permissions; связь room ↔ текущий SID; secure delegation; минимальный roster/lifecycle adapter к существующим источникам; проверка Manager ownership/state. Не принимает решения Quiz eligibility/manage/cohort |
| Meet frontend | Конкретное зарегистрированное iframe, актуальная activation/call/session, sandbox/source/origin checks, одноразовый MessagePort; получение grant основным room-member client. Не конструирует principal и не выбирает API из iframe request |
| Frontend SDK | Transport, runtime validation, correlation, expected bindings и форма HTTPS destination от проверенного host, refresh через повторный вызов, cleanup. Не проверяет бизнес-права и не содержит HTTP клиента конкретного продукта |
| Manager | Единственная authority plugin activation state/selection/call binding; существующие retries/control/secret/route/manifest capabilities. Не получает пользовательскую IAM-модель |
| Registry | Существующий manifest/version/schema и административная регистрация. Browser API destination не выводится из control URL и не добавляется в schema без необходимости |
| StreamAPI | Существующие scoped backend events/actions/media, Manager checks по activation secret. События — сигнал reconciliation, не current authorization |
| Java SDK | Существующий transport к StreamAPI, activation credential, callbacks/subscribe/close. Не становится identity/HTTP SDK |
| Quiz | Policy `QuizAccessPolicy`, quiz:* authorities, identified-only admission, cohort/dedup/grades/reveal; бизнес API, PG state, receipts, timers/SSE/recovery/retention. Платформенные DTO преобразуются на границе `platform/` |
| Deployer | Минимальная конфигурация API base/service credential/scopes на pluginId, существующие secrets/ACL/TLS/routes/pins, без каталога версий/manifests. Ни credentials, ни их hashes не хранятся в Git |

Почему roster/lifecycle adapter остаётся в Meet: current membership и identity доступны здесь, обычные meeting APIs уже существуют, но не допускают безопасной backend делегации. StreamAPI не предоставляет roster snapshot или post-stop query. Для lifecycle используется существующий LiveKitService без изменения core; Manager задаёт **объект доступа**, LiveKit — состояние звонка. Это узкий adapter двух существующих authority, а не новая система calls в Meet.

```mermaid
flowchart LR
  R[Registry manifest 1.1] --> PM[Plugin Manager]
  PM -->|private HTTPS control| Q[Plugin backend]
  PM -->|activation ownership and state| M[Meet integration adapter]
  LK[LiveKit and existing Meet access stores] --> M
  CFG[Trusted deployment configuration] --> M
  M -->|opaque grant via room-member client| H[Meet iframe host]
  H -->|dedicated MessageChannel| UI[Plugin iframe and frontend SDK]
  UI -->|Authorization bearer to approved API| Q
  Q -->|per-plugin credential and activationId| M
  Q -->|activation secret via Java SDK| SA[StreamAPI]
  SA -->|existing permission checks| PM
  M --> REDIS[(Existing Redis grants)]
  M --> MONGO[(Existing Mongo observation counter)]
  Q --> PG[(Existing plugin PostgreSQL)]
```

## 3. Доверенная конфигурация вместо hardcode

Один `MEET_PLUGIN_INTEGRATION_CONFIG_FILE` указывает на schema-validated конфигурацию. Ни browser request, ни manifest, зарегистрированный без административного одобрения, не могут добавить её entries. Иллюстрация структуры (не готовый deployment файл):

```json
{
  "schemaVersion": 1,
  "plugins": [{
    "pluginId": "quiz",
    "launchEnabled": true,
    "apiBaseUrl": "https://calls.example.test/apps/plugin-quiz/api/v1",
    "serviceKeyFile": "/run/secrets/plugin-quiz-service",
    "allowedSources": ["172.30.43.2"],
    "scopes": ["grant.verify", "call.roster.read", "call.lifecycle.read"]
  }]
}
```

`quiz` в данных deployer допустим. Конфигурация не содержит role→quiz:* mappings. На pluginId одна запись/один ключ; стартовая валидация использует существующий zod. Возвращаются canonical boolean Meet permissions из проверенных metadata; каталог настраиваемых permission projections не нужен (это не персональные данные/credentials). У тестового клиента может быть только `grant.verify` и свой base. Для legacy attendance запись не обязательна. Hot reload и несколько одновременных ключей отложены.

Manager/Registry остаются единственным источником selection и frontend URL: `PluginActivationService.prepare/activate/status` уже получает и проверяет их. Выбранные pluginId/version/registryId сверяются с registration/grant, без второго каталога в integration config. API base берётся из одной операторской записи pluginId; его origin должен совпасть с origin зарегистрированного frontend URL. Версии одного плагина используют один base. Нет записи/невалидный URL — отказ. Backend control/health URL не используется как browser API. Несколько versioned targets и cross-origin API отложены: Quiz они не нужны.

`apiBaseUrl` — canonical абсолютный HTTPS URL, без userinfo/query/fragment, dot segments и неоднозначных encoded separators; без trailing slash. Точный origin **и path prefix** одобрены оператором и проверяются Meet; base включается в audience grant. SDK принимает destination только по защищённому transport проверенного parent, валидирует форму и фиксирует в binding; отдельная копия API allowlist в bundle не нужна. Business client добавляет пути только внутри prefix, сохраняет credentials:'omit', no-store, redirect:'error', запрет traversal/`//host`. Destination из query/request iframe запрещён. Доверенный host выбирает recipient, а не browser input: удаление дублирующей SDK allowlist эту границу не ослабляет.

Изменение base не переносит grants на новый destination: old audience отвергается, требуется destroy/init и новый launch. Cross-plugin audience определяется парой `(pluginId, apiBaseUrl)`, даже при общем ingress origin. Service principal определяется проверенным credential, не заголовком pluginId.

## 4. Универсальный secure context v2

Legacy `LaunchParams` и `getLaunchParams()` сохраняются. Secure v1 потребителей нет: заменить его на `schemaVersion:2` при тех же message names/методе одним согласованным обновлением Meet/SDK/Quiz, без negotiation/параллельных adapters. Старый artifact immutable, новый pin явный. Допустима очистка старых данных интеграции без сохраняемых consumers/calls; миграция subjects/counters и drain не нужны, ограничения очистки — в плане.

Точные предлагаемые публичные TypeScript interfaces:

```ts
export interface LaunchParams { // существующий legacy тип без изменений
  call: { id: string; name: string };
  user: { id: string; displayName: string; photoUrl?: string; isGuest: boolean };
  session: { id: string };
}

export type PlatformIdentityKind = 'account' | 'personal-member' | 'session';

export interface PlatformFacts {
  pluginId: string;
  activationId: string;
  roomId: string;
  runtimeCallId: string;
  session: { id: string }; // LiveKit participant identity; не stable subject
  subjectId: string;
  identity: { kind: PlatformIdentityKind; identified: boolean };
  platformRole: string;
  platformPermissions: Readonly<Record<string, boolean>>;
}

export interface SecureLaunchContext extends PlatformFacts {
  schemaVersion: 2;
  apiBaseUrl: string;
  accessToken: string;
  expiresAt: string;
}

export interface PluginSdkOptions {
  hostOrigin?: string;
  activationId?: string;
  pluginId?: string; // все три обязательны для getLaunchContext; legacy их не требует
  timeoutMs?: number;
  window?: Window;
}

export interface PluginSdk {
  getLaunchParams(): Promise<LaunchParams>;
  getLaunchContext(): Promise<SecureLaunchContext>;
  destroy(): void;
}
export declare function init(options?: PluginSdkOptions): PluginSdk;
```

`getLaunchContext()` всегда запрашивает свежий grant; отдельный `refreshToken()` не нужен. Без hostOrigin/activationId/pluginId работает только legacy. Доверенные hostOrigin/pluginId поставляются bundle/deployment, не URL пользователя. ActivationId может быть URL hint: только сужает ожидаемый ответ, не выдаёт право. После первого ответа SDK фиксирует tuple `(pluginId, activationId, roomId, runtimeCallId, session.id, subjectId, apiBaseUrl)`; смена любого требует destroy/init. Роль/permissions могут обновляться при refresh.

Общий SDK не перечисляет известные pluginId, бизнес permissions или API paths. `platformRole` — bounded string для эволюции платформы; интерпретирует её плагин. Разрешения — bounded map boolean с canonical платформенными именами, неизвестное/отсутствующее не считается выданным. Нельзя использовать индексную сигнатуру как разрешение backend на произвольный permission.

### Trust и необходимость полей

| Поле | Источник / зачем нужно |
|---|---|
| pluginId, activationId | Manager selection + Meet registration. Входные ID только selectors, обязательно проверяются; pluginId добавлен для явной cross-plugin границы |
| roomId | Проверенное имя LiveKit room, совпадающее с Meet room. Нужен для room library scope |
| runtimeCallId | LiveKit Room.sid и Manager callId. Новый звонок той же комнаты получает другой SID |
| session.id | Подписанный token subject и текущий LiveKit participant identity. Нужен для session binding/revocation |
| subjectId | Meet pseudonym из проверенных account userId / personal memberId либо session identity. Не из displayName, IP или browser ID |
| identity.kind / identified | Meet подтверждает способ идентификации. `identified = kind !== 'session'`. Это assurance платформы, а identified-only — policy Quiz |
| platformRole | Текущий authoritative participant metadata после access checks; не роль из browser или stale grant |
| platformPermissions | Canonical boolean Meet permissions из current validated metadata, без каталога projections. Нельзя превращать их в quiz:* в Meet |
| apiBaseUrl | Операторская запись pluginId, проверенная против origin registered frontend; одновременно audience destination |
| accessToken / expiresAt | Meet random grant и server TTL, максимум 300s и expiry исходной room-member сессии |
| schemaVersion | Producer/consumer выбирают v2, неподдерживаемая версия — отказ |
| requestId / nonce | Только transport envelope; независимые random256-bit base64url43, correlation. Не user identity, не сохраняются как authorization claims |

`launchParams` не дублируется в secure v2: call/session/subject уже есть, displayName/photo не нужны для авторизации Quiz. Legacy метод при необходимости возвращает прежний UI context. Grant scope не объявляется пользователем и не содержит quiz:*; для v2 он фиксирован `plugin.api`.

Subject v2: `ps1:` + base64url SHA-256 от канонического JSON массива `["plugin-subject-v1", pluginId, runtimeCallId, kind, stableSourceId]`. Account имеет приоритет над personal-member, как сегодня; session fallback только для anonymous. Namespace плагина/call исключает глобальную идентичность, стабильность действует между сессиями того же account/персонального доступа в данном звонке и между активациями того же плагина. Это pseudonym, не криптографическое доказательство и не обещание анонимности при известном sourceId. SourceId не передаётся плагину. При согласованной очистке старых данных subject mapping не нужен; живые данные сохраняемых consumers не переименовываются.

### MessageChannel

Document navigation gate: event.source identifies a WindowProxy, not its loaded document. Before issuing a grant, the host fetches the exact registered HTML with redirect:error and credentials:omit, validates URL/content type and installs it as sandboxed srcdoc with a random256-bit plugin-document-nonce meta and trusted base URL. SDK includes optional documentNonce in its v2 request. An initial or navigated untrusted document can trigger a trusted bootstrap but receives no credentials and cannot read the previous opaque document proof. Registered HTML and its scripts are trusted code. Cross-origin entry fetch requires CORS for the trusted host; legacy attendance does not invoke this secure bootstrap. This is the minimal document-navigation security gate; see contracts/v1/host-integration.md.

Request: `{type:"PluginGetLaunchContext",schemaVersion:2,requestId,nonce,activationId,documentNonce?}`. Result: `{type:"PluginGetLaunchContextResult",schemaVersion:2,requestId,nonce,data:SecureLaunchContext}`. Error: `{type:"PluginGetLaunchContextError",schemaVersion:2,requestId,nonce,error:{code}}`. Все объекты strict; IDs bounded, activation UUID, accessToken base64url43, даты RFC3339 UTC; map максимум 64 permissions, строки максимум 256, URL максимум 2048. Error не содержит произвольного message. `pluginId` request не нужен: host знает запущенный plugin.

SDK передаёт один MessagePort только `window.parent` с точным HTTPS hostOrigin. Host принимает только source **данного** iframe и при нынешнем sandbox — `origin === "null"`; null без source не удостоверяет caller. Grant отправляется только по этому port. У MessagePort нет origin — доверие возникает из передачи capability проверенному parent. Сохраняются текущие 32 pending/5s timeout, generation checks после async, SID/session/activation comparisons, reset при navigation/load/token/call change и закрытие ports при completion/destroy. Неподдерживаемый secure host не вызывает credential fallback к legacy wildcard.

## 5. HTTP контракты Meet

Общий публичный prefix `/internal-api/v1`; private prefix `/internal-api/v1/plugin-services`. Внешний deployment prefix `/meet` остаётся ingress concern. Все ответы `Cache-Control:no-store`. Private endpoints отсутствуют на public ingress независимо от включения UI. Тело strict JSON, лишние поля/query запрещены, identifiers и body bounded. `422` — некорректный shape, не основание пробовать обходной способ авторизации.

### 5.1 Выдача/refresh

`POST /internal-api/v1/rooms/{roomId}/plugin-activations/{activationId}/launch-context`

Authentication: только `X-Room-Member-Token: Bearer <основной token>` от parent; token в URL запрещён. Request `{ "schemaVersion": 2 }`. Версия фиксирована, без negotiation/поддержки v1 на существующем launch endpoint.

Authorization: проверить token signature/expiry, room membership и revocation/epochs, текущего standard participant, `meetingJoin`, SID, Meet registration и Manager `state === ACTIVE`, exact plugin/version/registry selection, наличие approved target. Anonymous с действительным текущим платформенным доступом может получить context с `identity.kind:"session"`; platform не применяет Quiz admission. Failures identity/access → 403, не создание subject по имени.

Response 200 — `SecureLaunchContext` выше. В Redis хранится только hash token, TTL и server-side запись:

```ts
interface StoredPluginGrant {
  schemaVersion: 2;
  kind: 'plugin-user';
  pluginId: string;
  activationId: string;
  roomId: string;
  runtimeCallId: string;
  pluginVersion: string;
  registryId: string;
  audience: string; // canonical apiBaseUrl
  scopes: readonly ['plugin.api'];
  sessionId: string;
  subjectId: string;
  sourceAccess: { iat: number; userId?: string; memberId?: string };
  expiresAt: number; // epoch milliseconds
}
```

Redis key `plugin:grant:v2:<sha256(token)>`; 32 random bytes, TTL до 300s/expiry source token, raw token не логируется/не сохраняется. Роль/права не замораживаются как authorization authority в записи. Browser копия context предназначена для UI, backend обязан introspect.

Refresh повторяет issuance с **текущим** основным parent token и всеми проверками. Старый grant может жить до своего TTL, но его использование всё равно проходит current checks. Не нужен refresh secret в iframe. Отозванная source сессия не оживает из-за выдачи другой; logout/permission epochs проверяются на каждом verify.

### 5.2 Service authentication для всех private методов

`Authorization: Bearer <per-plugin-service-secret>`; 256-bit random secret, свой для каждого service principal. Секрет сравнивается constant-time по digest; выбирается конфигурационная запись, определяющая pluginId/scopes/allowed socket sources. Не использовать общий key всех плагинов, Meet admin key или Manager activation master key. Scopes известны generic adapter, не зависят от продукта.

TLS CA/hostname validation, private ingress и настоящие socket peer ACL сохраняются; forwarded headers не доказывают source. При shared proxy, обслуживающем несколько плагинов, credential остаётся отдельной границей, сеть не расширяет scope. Смена ключа — согласованная замена config/client с кратким fail-closed перерывом; одновременные rotation credentials отложены. Endpoint не возвращает credentials в диагностике. Существующие ограничения нагрузки сохраняются; отдельный механизм per-service квот не входит в обязательный scope. Invalid secret не даёт metadata oracle.

Альтернатива с activationSecret не выбрана для этого adapter: Manager gRPC сейчас проверяет события/actions только ACTIVE/ACTIVATING и не предоставляет generic ownership verification после STOPPED. Копирование HMAC master key или фиктивная action для проверки были бы опасным обходом. Имеющаяся service credential схема обобщается конфигурационно, а её object scope ограничивается существующим Manager GET.

### 5.3 Проверка user grant

`POST /internal-api/v1/plugin-services/activations/{activationId}/grants/verify`

Authentication: service credential. Scope `grant.verify`. Request `{ "accessToken": "<opaque grant>" }`. Никаких subject/role/permissions/API URL/callId от backend caller в теле.

Authorization последовательно:

1. Валидировать service scope, hash record, kind/version/expiry, exact path activationId и `service.pluginId === grant.pluginId`.
2. По существующему Manager GET подтвердить pluginId/callId/selected version/registry и ACTIVE. Проверить audience равным configured API base данного pluginId; disabled integration/service отказывает.
3. Подтвердить исходные sourceAccess epochs/revocation, текущую session participant identity и её access tuple, что source subject неизменен и есть `meetingJoin`. Проверить текущие participant metadata/роль/permissions. При различии original и current access tuples проверить оба, а не заменить первый вторым; для совпадающего tuple применяется более ранний original/current issued-at.
4. После проверки membership/participant подтвердить текущий Room.sid, равный привязанному Manager callId, и повторно expiry guards. Ошибки зависимостей закрывают доступ; нет positive authorization cache.

Уточнение по реализации13.12: отдельный предварительный Room.sid RPC удалён после измерения нагрузки. Финальная authoritative проверка после чтения доступа сохранена; SID нового звонка не совпадает с прежним. Regression test замены звонка во время чтения participant/access подтверждает отказ. Roster сохраняет собственную проверку SID после observation; его порядок здесь не меняется.

Response 200:

```ts
interface VerifiedPluginPrincipal extends PlatformFacts {
  schemaVersion: 2;
  audience: string;
  scopes: readonly ['plugin.api'];
  expiresAt: string;
  checkedAt: string;
}
```

Plugin backend сверяет все local activation/call/room/plugin/audience bindings и expiry; затем вычисляет собственные бизнес-права. `checkedAt` — время проверки, не permission lease. Principal одного запроса нельзя применять к новым запросам. Между проверкой и локальным SQL commit нет распределённой транзакции; существующие expiry/local activation guards после ожидания lock сохраняются. Request-local reuse одинакового access tuple допустим; межзапросный cache запрещён.

### 5.4 Roster

`GET /internal-api/v1/plugin-services/activations/{activationId}/roster`

Request без body/query. Authentication service credential; scope `call.roster.read`. Сначала Manager GET: exact `service.pluginId === activation.pluginId`, `state === ACTIVE`. CallId берётся **только** от Manager; caller не выбирает call. Затем успешный полный LiveKit room lookup по SID даёт roomId. Version резервируется до чтения participants, после выдачи проверяется неизменность SID. Нельзя просто довериться member token или knowledge of activation UUID.

Response 200:

```ts
interface PlatformRoster {
  schemaVersion: 2;
  pluginId: string;
  activationId: string;
  roomId: string;
  runtimeCallId: string;
  version: number;
  capturedAt: string;
  observedAt: string;
  members: readonly {
    subjectId: string;
    session: { id: string };
    identity: { kind: PlatformIdentityKind; identified: boolean };
    platformRole: string;
    platformPermissions: Readonly<Record<string, boolean>>;
  }[];
}
```

Это полный snapshot **подтверждённых текущих platform members**, включая anonymous, с одной записью на session, максимум 10000; не только identified speakers/moderators Quiz. Service/bot identities исключаются существующим `isStandardParticipant`; недействительный доступ не включается, infrastructure failures не превращаются в empty roster. Неподтверждённые чужие metadata не превращаются в invented role/identity. Account/personal IDs, имена, email, access URLs, media и ответы не выдаются. Только platform facts и canonical boolean permissions, без credentials/профилей.

Сохраняется durable Mongo per-SID counter с majority reservation **до** observation, `1..MAX_SAFE_INTEGER`, gaps допустимы. Не новая БД и не revision количества участников. `capturedAt` — начало participant observation, `observedAt` — конец; snapshot не транзакционный census. Consumer сравнивает version только внутри того же call, применяет `> lastApplied`, freshness оценивает консервативно по capturedAt. Counter при rename/migration не сбрасывается; backup restore требует high-water reconciliation или завершения calls. Автоматический TTL живого counter запрещён. Без доказательства закрытия всех consumers records сохраняются, как сегодня; безопасный pruning — отдельное необязательное улучшение.

Quiz отфильтровывает `identified && role in {speaker,moderator} && meetingJoin`, dedup по subject и применяет прежний admission/cohort policy. Platform не хранит cohort/quiz eligibility/grade; после close новых admission нет. Ответ, проверенный до roster poll, по-прежнему может атомарно добавить своего eligible subject.

### 5.5 Lifecycle, включая после STOPPED

`GET /internal-api/v1/plugin-services/activations/{activationId}/lifecycle`

Request без body/query. Authentication service credential; scope `call.lifecycle.read`. Manager GET обязателен для ownership при **каждом** обращении; допускается любая существующая activation state, включая STOPPED/FAILED. State не означает конец call. Foreign/unknown activation не раскрывается. CallId берётся от Manager, не передаётся пользователем. Ни активного user grant, ни работающей SDK subscription не требуется.

Response 200:

```ts
interface PlatformLifecycle {
  schemaVersion: 2;
  pluginId: string;
  activationId: string;
  runtimeCallId: string;
  roomId: string | null;
  state: 'ACTIVE' | 'ENDED';
  observedAt: string;
  endedAt: string | null;
}
```

Успешный полный `LiveKitService.listRooms()` и наличие точного SID → ACTIVE, отсутствие → ENDED. Проверка одного нового звонка той же комнаты не подменяет SID. В текущей платформе нет гарантированного historical end timestamp: `endedAt:null`, `roomId:null` допустим для отсутствующего звонка, в том числе stop-before-activate. Неполный/ошибочный lookup →503, не ENDED. Результат ограничен одним привязанным call; список всех rooms не покидает Meet.

Existing Manager `JooqMaintenanceStore` удаляет inactive routes и старую history, но сохраняет activation row, содержащий pluginId/callId. Поэтому lifecycle работает после удаления route **без новых Manager API или БД**. Для закреплённого релиза это проверяется contract test. Если Manager 404, это `BINDING_NOT_FOUND`, а не конец звонка: Quiz сохраняет данные и поднимает alert. При Manager outage —503 и retry. Нельзя fallback на caller-provided callId. Будущая очистка activation rows должна сохранять binding до подтверждения конца call consumers; если появится такая cleanup, потребуется отдельное согласование retention handshake. Сейчас изменять Manager для гипотетического cleanup не требуется.

Quiz передаёт activationId в lifecycle, после stop закрывает SDK, продолжает durable poll каждые 60s, сохраняет первый authoritative end anchor; затем прежний 24h purge run/answers/receipts/credential/activation, library не затрагивается. `launchEnabled:false` запрещает новые launch, но не закрывает service lifecycle; credential entry со scope lifecycle сохраняется до подтверждения конца всех соответствующих calls. Привилегия service credential — только минимальные lifecycle facts **собственных** активаций. Бесконечная недоступность authority означает backlog/alert, не age-only удаление.

### 5.6 Ошибки и trust boundaries

Для новых v2 HTTP ответов: `{"code":"...","requestId":"<server correlation UUID>"}`, без credential/dependency details. Existing legacy API errors не меняются.

| HTTP / code | Значение и поведение |
|---|---|
| 401 `AUTHENTICATION_REQUIRED`, `INVALID_SERVICE_CREDENTIAL`, `INVALID_GRANT` | Нет/неверное credential; expired grant. Browser может один раз получить fresh context; service auth failure не лечится user refresh |
| 403 `SCOPE_DENIED`, `ACCESS_DENIED` | Недостаточный service scope либо актуальный пользовательский доступ потерян. Fail closed, очистить privileged UI |
| 404 `BINDING_NOT_FOUND` | Foreign plugin/activation/call/grant либо неактивная activation для verify/roster. Единообразно, без раскрытия владельца. Lifecycle 404 не равно ENDED |
| 409 `CONTEXT_NOT_READY` | Launch activation пока не ACTIVE; bounded retry после обычного status poll |
| 422 `INVALID_REQUEST`, `UNSUPPORTED_PROTOCOL` | Strict shape/version mismatch; не fallback на legacy credential |
| 429 `RATE_LIMITED` | Ограниченный Retry-After, backoff/jitter |
| 503 `AUTHORITY_UNAVAILABLE`, `INTEGRATION_UNAVAILABLE` | Недоступность/невалидный ответ зависимостей либо отсутствующий trusted target; не записывать постоянный business receipt и не делать purge |

MessageChannel error codes: `INVALID_REQUEST`, `UNSUPPORTED_PROTOCOL`, `CONTEXT_NOT_READY`, `ACCESS_DENIED`, `HOST_UNAVAILABLE`. Transport `PluginSdkErrorCode` сохраняет `INVALID_OPTIONS`, `UNSUPPORTED_HOST`, `HOST_RESPONSE_TIMEOUT`, `HOST_ERROR`, `INVALID_RESPONSE`, `SDK_DESTROYED`; hostCode содержит только безопасный generic код. `QUIZ_IDENTIFICATION_REQUIRED` остаётся ошибкой собственного Quiz API после policy, не частью платформы/общего SDK.

Границы доверия: browser→host inputs недоверенные; host→Meet основной token проверяется; plugin backend→Meet service secret удостоверяет только свой plugin и scopes; Meet→Manager private trusted connection подтверждает binding/state; Meet→Mongo/Redis/LiveKit — существующая authority. Private Manager REST не имеет нового пользовательского authentication: сохраняются текущие private network ограничения, public activation/configuration API закрыт. Плагину не выдаются ни Manager internal endpoint credentials, ни доступ напрямую к этим хранилищам.

## 6. Последовательности

```mermaid
sequenceDiagram
  participant H as Meet host
  participant M as Meet backend
  participant PM as Manager
  participant Q as Plugin backend
  participant S as StreamAPI
  participant I as Iframe SDK
  H->>M: Existing moderator activate selection
  M->>PM: Existing register + partial initialContext
  PM->>Q: Existing private HTTPS activate + activationSecret
  Q->>S: Java SDK subscribe (activation secret)
  S->>PM: Existing scoped event permission
  Q-->>PM: Existing control ACK
  H->>M: Existing status poll
  M-->>H: ACTIVE registration and approved iframe URL
  I->>H: v2 request + nonce/requestId + transferred port
  H->>M: Launch-context + current room-member token
  M->>PM: Check selection/state
  Note over M: Current access, participant, SID, configured target; Redis hash/TTL
  M-->>H: Generic context + opaque grant
  H-->>I: Result on correlated dedicated port
  I->>Q: Business request, Authorization grant
  Q->>M: Private verify, per-plugin service credential
  M->>PM: Ownership + ACTIVE
  Note over M: Current membership/role/SID/revocation
  M-->>Q: Verified platform principal
  Note over Q: Local policy and activation binding, then business transaction
```

Refresh повторяет последние launch шаги; expiry/role/permission изменения очищают старые privileged projections, меняют UI generation и закрывают старый stream. SSE connect и каждый REST авторизуются текущим verify; periodic reauth начинает проверку около 8s и прекращает hints не позднее 15s после последнего успешного verify. Ранний старт оставляет время ограниченной очереди проверок; hard deadline не увеличен. При изменении facts stream закрывается, новый snapshot требует нового verify. Сами hints не несут keys/answers; этот механизм сохраняется.

```mermaid
sequenceDiagram
  participant H as Meet moderator
  participant PM as Manager
  participant Q as Quiz
  participant M as Meet adapter
  H->>PM: Via existing Meet deactivate API
  PM->>PM: STOPPING
  PM->>Q: Existing private deactivate
  Q->>Q: STOPPED tombstone, CANCELLED, generation++, commit
  Q->>Q: Close SDK/streams after commit
  Q-->>PM: ACK
  PM->>PM: STOPPED, route may be cleaned
  Q->>M: lifecycle(activationId), service credential
  M->>PM: GET activation; ownership (STOPPED allowed)
  M->>M: Full authoritative SID lookup
  M-->>Q: ACTIVE or ENDED or retryable failure
  Q->>Q: First ENDED anchor; purge after 24h, templates survive
```

При потере stop delivery Manager остаётся STOPPING и новые user verify уже запрещены. Локальный recovery/reconcile должен получить Manager state через отказ текущего доступа/обычную доставку control; запрещено возрождать activation по новому browser запросу. Существующие retry/tombstone guards сохраняются. Lifecycle ENDED также отменяет активные Quiz по прежнему алгоритму.

## 7. Policy внутри Quiz

На границе `platform/MeetContextClient` deserializes `VerifiedPluginPrincipal`; `LaunchAuthenticationFilter` вызывает `QuizAccessPolicy` до формирования Spring authorities. Policy находится в Quiz, frontend лишь отображает разрешённые сервером actions:

```text
base admission = identity.identified
                 && kind in {account, personal-member}
                 && platformPermissions.meetingJoin == true
                 && platformRole in {speaker, moderator}
read, answer = base admission
manage = base admission && platformRole == moderator
```

В результате остаются локальные `quiz:read`, `quiz:answer`, `quiz:manage` и нынешний `LaunchPrincipal` для application layer. Имена/роль/subject из browser не участвуют. `participantPromote`, `meetingRead` или `meetingEnd` не превращаются в quiz:manage по аналогии: существующие продуктовые правила привязаны к текущей роли moderator. В cohort используется та же admission predicate и stable subject; несколько sessions одного subject не создают второй голос. Анонимный пользователь платформенно валиден, но Quiz API отвечает 403 `QUIZ_IDENTIFICATION_REQUIRED`.

## 8. Согласуемый минимальный scope

К утверждению предлагаются: generic v2 secure/HTTP DTO; per-plugin service principals/scopes/targets в Meet config; activation-bound private roster/lifecycle; локальная Quiz policy; coordinated prerelease cutover. Это действительно изменения Meet/frontend SDK и integration adapters, а не косметическое переименование.

Изменений Manager/Registry/StreamAPI/Java SDK/OpenVidu/LiveKit core для выбранного варианта **не требуется**. Необходимые регистрации, credentials, routing, CA и pins — configuration provisioning. Новых сервисов, IAM, databases, brokers, JWT инфраструктуры или универсального policy framework нет. Если contract tests опровергнут конкретную существующую возможность (например, сохранность stopped activation binding на фактическом Manager image), фиксируется отдельный минимальный дефект/предложение на согласование, без небезопасного fallback.
