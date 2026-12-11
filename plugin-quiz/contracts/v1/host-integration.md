# Host integration v1 — E0, 11.12.2026

Это нормативные контракты для E2/EXT-01–03 и E9. Серверные Meet endpoints реализованы в ветке
`feature/42/quiz-host-backend`; поставка на стенд и frontend/Quiz части E2 ещё не выполнены.
См. [отчёт EXT-03](../../docs/e2-meet-report.md).
Browser OpenAPI, JSON schemas, examples и `policies.json` версионируются вместе.
`backend-architecture.md` §6 задаёт транзакционные и projection guards, которые JSON Schema
не может выразить: корректность индексов, принадлежность UUID, reveal и текущее право.

## Идентичность и SDK

`roomId = room.name`; `callId = runtimeCallId = Room.sid = launchParams.call.id`;
`launchParams.session.id = participant.identity`. Subject выдаёт только Meet: устойчивый
account/user либо identified personal room member, scoped к call. Общий anonymous запрещён.
Два устройства с тем же подтверждённым доступом получают один subject/Answer.
Moderator одновременно отвечает и имеет привилегированный доступ к ключам/статистике.

Java dependency — `pluginsdk:plugin-sdk:1.1.0`, source/tag/proto revision в `integration-pins.json`.
SDK builder имеет target, activation, metadata, plaintext; setter CA/timeout отсутствуют.
TLS использует JVM truststore, custom CA добавляется оператором в truststore через JVM settings.
Typed `tls-ca-file` проверяет файл; само по себе это поле не изменяет truststore SDK.
Connect timeout 4s — бюджет ожидания onConnected приложения в E2, не setter SDK.
Participant events не содержат role/стабильный subject и не дают полного roster/replay.
Для E2 используются EventListener, StreamFailure, Subscription.close и PluginClient.close;
в SDK также есть SubscriptionEnd. Новых SDK методов не требуется.

Frontend E1 использует настоящий legacy SDK из pinned artifact; getLaunchContext отсутствует.
Его расширение E2 сохраняет getLaunchParams/source check и добавляет протокол:

1. Доверенный host origin поступает из конфигурации, не из сообщения iframe.
2. `PluginGetLaunchContext`, `schemaVersion:1`, случайные requestId и nonce (256 bit),
   ожидаемая activationId; отправка только parent по точному targetOrigin.
3. Parent проверяет source конкретного iframe, origin по конфигурации sandbox (opaque `null`
   не удостоверяет caller), nonce, current room/SID/activation и передаёт ответ через выделенный
   MessagePort. Port передаётся при handshake, nonce/requestId/activation связывают ответ.
4. `PluginGetLaunchContextResult` содержит schemaVersion/requestId/nonce/data по
   `host.schema.json#/$defs/launch`. Ошибка — `PluginGetLaunchContextError` с безопасным code.
   Неверные source/origin/nonce/version/binding отвергаются; wildcard legacy не переносит grant.
5. Повторный getLaunchContext обновляет grant; destroy закрывает ports/listeners/pending calls.
   Unsupported host — явная ошибка без legacy credential fallback.

Уточнение wire types EXT-01: requestId и nonce — независимые random256-bit base64url43.
Request содержит ровно type/schemaVersion/requestId/nonce/activationId; result —
type/schemaVersion/requestId/nonce/data; error — type/schemaVersion/requestId/nonce/error,
где error содержит только code из INVALID_REQUEST, LAUNCH_CONTEXT_NOT_READY,
QUIZ_IDENTIFICATION_REQUIRED, ACCESS_DENIED, HOST_UNAVAILABLE, без свободного message.
SDK parser проверяет shape и correlation с ожидаемым request, включая activationId в result.data;
это не проверка доверия source/origin, подлинности grant, текущих прав или срока по часам.
Эти транспортные и авторизационные проверки остаются обязательными следующими частями E2.

## Meet HTTP (реализовать E2)

| Endpoint | Authentication и request | Response |
|---|---|---|
| POST `/internal-api/v1/rooms/{roomId}/plugin-activations/{activationId}/launch-context` | Existing x-room-member-token; body отсутствует. Existing revocation/permission epoch/member checks + current Room.sid + ACTIVE activation + identified | SDK launch shape; server mapping callId→runtimeCallId. 256-bit opaque base64url grant, TTL ≤5min и TTL исходной сессии, в Redis Meet только SHA-256 hash+TTL |
| POST `/internal-api/v1/plugins/quiz/context/verify` | Private service `X-Quiz-Service-Key`; `{accessToken,activationId}` | `host.schema.json#/$defs/principal`; current role, membership, call, activation и revocation проверяются **каждый раз**; тело не задаёт subject/роль |
| GET `/internal-api/v1/plugins/quiz/rooms/{roomId}/calls/{callId}/roster` | Service key; active call binding, без browser grant | `host.schema.json#/$defs/roster`; полный eligible speakers+moderators, version монотонен в рамках call, capturedAt серверный. SDK события только инициируют запрос |
| GET `/internal-api/v1/plugins/quiz/calls/{callId}/lifecycle?roomId=…` | Service key; roomId optional; **не требует активной activation, browser grant, SDK subscription или присутствующего участника** | `host.schema.json#/$defs/lifecycle`; authoritative ACTIVE/ENDED для bound SID. Отсутствие room/call после успешной authority lookup или другой current SID означает ENDED; timeout/ошибка доступа/недоступность — 503, не ENDED |

Service key случайный ≥256 bit, отдельный от admin API key Meet, constant-time compare,
scope только verify/roster/lifecycle; secret не возвращается iframe. Все ответы no-store.
Invalid/expired grant→401; unidentified/current membership lost→403; foreign binding→404;
Meet/Redis unavailable→503, без положительного cache. TLS hostname/CA verification обязательна.
Lifecycle — минимальное уточнение EXT-03 внутри plugin integration, без Manager/core changes.

## Версия roster (уточнение EXT-03)

`version` — целое 1…9007199254740991, атомарно резервируется **до** чтения roster в
существующей MongoDB Meet (коллекция `QuizRosterVersion`, majority write concern, ключ SID).
Это порядок попыток наблюдения, а не количество изменений участников. Пропуски допустимы.
Consumer применяет snapshot только при `version > lastAppliedVersion` для того же callId;
capturedAt — начало сборки (консервативная freshness), не ключ сортировки и не историческое время join.
Параллельный медленный запрос сохраняет ранее выданную меньшую version. Snapshot —
наблюдение LiveKit и актуальных прав за интервал запроса, не транзакционный census.
Рестарт Meet, потеря/восстановление Redis не сбрасывают счётчик. Ошибка MongoDB →503.
Записи счётчиков не имеют TTL: удалять/откатывать их при живых или сохраняемых consumers нельзя.
Восстановление MongoDB из старой резервной копии требует остановки выдачи и восстановления
high-water marks из consumers либо завершения соответствующих calls; автоматический reset запрещён.
Новая инфраструктура и новая epoch в wire contract не нужны; JSON shape сохранён.

## Cohort: только наблюдаемое подтверждённое участие

Платформа не гарантирует доставку join/leave до дедлайна и не имеет historical roster/replay.
Поэтому DEC-04 реализуется **по admission в БД**, а не по недоказуемому wall-clock времени join:

- При OPEN копируется последний persisted полный подтверждённый roster; в него могут входить
  недавно вышедшие, чей выход ещё не наблюдался. Роли не берутся из SDK/initialContext.
- Пока вопрос OPEN, монотонный полный roster (poll 1s/onConnected/event trigger) добавляет subject
  под activation lock; leave не удаляет уже admitted subject. Более старая version не применяется.
- Свежий host verify ответа может добавить eligible subject атомарно с принятием ответа,
  опередив roster. После ожидания lock сначала catch-up и `decisionTime < deadline`.
- Close фиксирует накопленный cohort. Snapshot/event, обработанный после close, **не добавляет**
  людей задним числом даже с capturedAt до close. Join перед close без успевшего poll/принятого
  ответа может не попасть в expectedCount. Увеличение счётчика по одному позднему SDK join запрещено.
- При downtime не синтезируется историческое присутствие. Уже OPEN сохраняет persisted cohort;
  полностью пропущенные интервалы QUESTION получают последний persisted eligible roster до
  downtime как наблюдаемый seed, одинаковый для каждого пропущенного вопроса. Новый roster
  не применяется ретроспективно. Catch-up фиксирует `cohortBasis=RECOVERY_LAST_KNOWN` и timestamp
  seed; для ещё открытого текущего вопроса новый roster добавляется после catch-up.
- Поле freshness/basis показывается только moderator. expected/answered/pending всегда
  согласованы, accepted answer всегда имеет admission. Это статистика наблюдаемого состава,
  точный исторический census платформа не обещает. Нового журнала событий платформы не требуется.

Тесты E5/E8/E9: join за мгновение до close без poll; ответ до poll; delayed join/leave после
close; перестановка version; leave до OPEN с delayed roster; restart с несколькими просроченными
вопросами и новым участником; accepted answer и cohort сохраняются, historical backfill отсутствует.

## Retention после deactivate

Stop закрывает Java SDK сразу, но **не прекращает durable lifecycle reconciliation**.
E9 worker каждые 60s батчами выбирает все activation с `call_end_confirmed_at IS NULL`, включая
STOPPED/tombstone; после рестарта повторяет обход. При неизвестном roomId (stop-before-activate)
Meet использует existing LiveKitService listRooms и ищет точный Room.sid в полном результате.
Отсутствие roomId не повод навсегда исключить запись из выборки; lookup с аутентифицированным
callId обязан возвращать ACTIVE/ENDED либо retryable503. В полном успешном ответе Room.sid
отсутствует — ENDED с roomId=null/endedAt=null; частичный/ошибочный ответ не является подтверждением.
Исторический timestamp конца и исторический roster из текущей платформы не предполагаются.

Первое достоверное ENDED сохраняется навсегда: actual endedAt если доступен, иначе
firstConfirmedEndedAt (время наблюдения, не выдуманный конец). Retention anchor — actual endedAt
или first confirmation. Purge run/answers/receipts/credential/activation через24h после anchor,
templates не затрагиваются. Если actual timestamp неизвестен, хранение может быть дольше24h
от физического окончания на время простоя/обнаружения, но не меньше24h. Это ограничение точности
наблюдения, не другая продуктовая политика. При здоровом lifecycle endpoint задержка обнаружения ≤60s
плюс batch lag. Outage оставляет данные и метрику oldest-unconfirmed age/alert, не ложный purge.
После восстановления сети worker обязательно догоняет все STOPPED записи без возрастного фильтра.
Отдельного age-only purge живых/неизвестных calls нет. Невозможно гарантировать конечный срок
при бесконечно недоступной authority; runbook требует устранения алерта и сверки backlog.

Тесты E9: stop→SDK closed→call end→worker persists anchor→24h purge; process restart;
stop-before-activate с roomId=null; room deleted/new SID; lifecycle503 не становится ENDED;
recovery после outage; library survives. Реализация worker/schema выполняется E2/E3/E9.

## Control: идентификация именно Plugin Manager

Manager `HttpPluginActivationNotifier` проверяет серверный HTTPS, не посылает клиентский
сертификат, service header или signature. ActivationSecret в первом activate ещё не является
внешним доказательством caller (атакующий мог бы выбрать собственную новую activation/secret).
Поэтому default-deny сеть — обязательная часть доверия DEC-10, а не только скрытый URL:

- Отдельный control ingress/listener в изолированной сети. Единственный разрешённый source —
  workload Plugin Manager (выделенный network attachment/identity либо фиксированный адрес
  на сегменте без других workloads), ACL default deny для остальных, включая внутренние сервисы.
- Control ingress→Quiz также отдельный сегмент: только ingress и Quiz; Quiz port не публикуется
  на host/public/shared service network. Общий frontend ingress может проксировать только явный
  allowlist static/API/health, все варианты `/control` и обходы переписывания запрещены.
- При Docker Compose отдельная сеть сама по себе не даёт Manager-exclusive идентичности:
  нужны изоляция membership/control-proxy, fixed-source ACL и ограничение права attach networks.
  На общей сети с SNAT, где нельзя различить Manager, такая конфигурация gate **не проходит**.
- X-Forwarded-For/X-Manager и подобные browser-supplied headers не удостоверяют source.
  Ни один общий ingress не получает право пересылать произвольный `/control`.
- Негативные проверки E10 из public, opaque iframe, произвольного внутреннего workload,
  прямого backend port и shared ingress; позитивная — unchanged Manager HTTPS + retries/stop.

E1 закрывает **все** бизнес/control/static endpoints; публикация UI и контрольный endpoint
откроются только с реальными E2 security filters и проверенной EXT-05 сетью. Сетевые настройки
существующего deployer здесь не меняются и не считаются проверенными.

## Проверки девяти UC и поставка

UC-01/02 authoring/import→quizzes/definition/validate; UC-03 управление→commands;
UC-04 answer→answers/own revision/events/state; UC-05 timers→deadlines/catch-up;
UC-06 reconnect→SDK subject/state/receipts; UC-07 итоги/reveal→results/history;
UC-08 crash→PostgreSQL/fence/recovery; UC-09 calls→path binding/изолированные locks.
Room library имеет отдельные endpoints,
moderator Answer использует тот же answers, identified reconnect тот же server subject.

PR с E0/E1 поставляет contracts/build/runtime/SDK artifact/CI. Следующий PR E2: EXT-01/03,
затем EXT-02 + новые package pins EXT-06, реальный Quiz auth/control adapter. E3 domain tables,
E9 retention worker; EXT-05 сетевой/secrets provisioning и E10 реальные ingress checks.
Manager/Registry/StreamAPI/Java SDK/core source не изменяются.

E10 ingress prerequisite: Meet MEET_QUIZ_SERVICE_ALLOWED_SOURCES must contain exact literal TCP peer IPs of the dedicated service TLS proxy. Source checks use socket.remoteAddress and never forwarded headers. A service key without a source allowlist fails closed. Public room-member launch is unaffected. Public proxy deny rules and network isolation/TLS still require deployment verification; the application ACL alone is not network-isolation evidence.

Manager activation compatibility: `initialContext` is an optional seed and may be absent or null
(existing Manager default); both normalize to an empty seed. It is never browser authority.
Private topology exercised with actual Manager612e028 application activate/deactivate, Quiz and
validated TLS; Registry/Meet/StreamAPI peers in that exercise are fixtures, not full platform acceptance.
