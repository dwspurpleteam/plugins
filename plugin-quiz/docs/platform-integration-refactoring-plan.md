# План рефакторинга платформенной интеграции Quiz

Статус: **DRAFT, требуется независимое согласование архитектуры, 11.12.2026**. Этот план не запускает реализацию. В текущей задаче создаются только три review-документа. [Ревью](platform-integration-review.md) фиксирует evidence/замечания; [целевая архитектура](generic-plugin-integration-architecture.md) определяет контракты. Действующие `contracts/v1/`, dependencies, deployment и production sources остаются без изменений.

## 1. Scope и сохранение выполненной работы

Цель — удалить бизнес-зависимости Quiz из общих компонентов, исправить service object authorization и доказать расширяемость вторым synthetic pluginId. Новый продуктовый scope, новая persistence модель, multi-replica и переписывание Quiz не входят в работу.

| Сохраняется | Что адаптируется |
|---|---|
| Secure MessageChannel transport, nonce/requestId, strict parent/source/origin, generation, refresh/cleanup | Versioned v2 payload, generic parser/options/host errors, target allowlist и plugin binding |
| Meet TokenService, shared access helper, epochs/revocation, LiveKit/MeetingService | Generic delegate issuer/verify и roster/lifecycle adapter вместо QuizContextService; request-local устранение строго одинаковых access lookups |
| Manager activate/deactivate/retries/status/control contracts; Registry schema 1.1 | Только registration, pinned configuration и contract tests; source не меняется |
| StreamAPI и Java SDK 1.1.0, activation credentials, filter/callback lifecycle | Quiz event triggers получают новый roster DTO через собственный adapter; SDK release не нужен |
| PostgreSQL Quiz migrations V1–V5, ответы/receipts/library, business API/domain, grading/reveal, timers/catch-up | Platform DTO→локальный LaunchPrincipal/quiz authorities, roster filtering внутри Quiz |
| SSE hub/hints/parser, bounded queues, local activation guards/generation/tombstones, encrypted credentials, recovery/retention algorithms | Verify response mapping, policy comparison при reauth, activationId для roster/lifecycle calls; end/error handling остаётся fail-closed |
| Набор security/concurrency/PG/recovery/browser/load tests | Fixtures/contracts меняются, существенные assertions сохраняются; добавляются cross-plugin и реальный full-chain gate |
| Legacy attendance runtime и frontend dependencies | Регрессионная проверка legacy launch/control/reports; насильственная миграция на v2 не нужна |

Нельзя копировать бизнес-код в общий SDK или создавать параллельный `GenericQuiz...` adapter рядом с прежним. Преобразование выполняется в существующих services/clients с последовательным удалением устаревших ветвей.

## 2. Этапы реализации после согласования

### P0. Утвердить границы и воспроизводимую исходную базу

Репозитории: plugins, read-only проверка всех остальных. Зависимость: независимое согласование трёх документов.

Задачи: повторить fetch/head/status/PR check; зафиксировать base и реальные SDK/image pins. Сопоставить consumer artifact build.22.1 с SDK source/runtime pin, не подменять его просто версией package.json. Уточнить реальные stage addresses/certificates/operator ownership конфигурации. Не включать пользовательские attendance changes в patch.

Контракт: после одобрения записать generic v2 schema/OpenAPI и shared fixtures в **существующую** структуру контрактов Quiz как новую версию host integration; portable quiz definition/control/browser business API остаются v1. Пометить secure host v1 prerelease как superseded, а не исправлять историю так, будто он был generic. Структура fixture общая для SDK/Meet/Quiz, сборки независимы, sibling checkout не требуется.

Проверки: Manager exact image GET STOPPED activation после очистки route, ownership fields; Registry dev schema actions и отсутствие browser API field; Java SDK current event shape. Legacy контракты остаются неизменными.

Done: согласованы interfaces/paths/scopes/target model и cold cutover ниже; все commits/artifacts воспроизводимо определены. Если способность existing component опровергнута, представить отдельное минимальное изменение на ревью до зависимого кода. Это не разрешение заранее менять Manager/Registry/SDK.

### P1. Frontend SDK: универсальный v2 контракт

Репозиторий: frontend-sdk, существующая `feature/42/secure-launch-contract`, [PR #3](https://github.com/dwspurpleteam/frontend-sdk/pull/3). Зависимость: P0.

Изменяемые компоненты: `src/types.ts`, `secure-launch.ts`, `secure-bridge.ts`, `sdk.ts`, exports/tests/README. Задачи: заменить QuizPermission и business fields на PlatformFacts/v2, nested secureLaunch options, expected pluginId и exact allowedApiBaseUrls; убрать Quiz error/path validation. Сохранить transport и binding/expiry/reset checks, добавить API destination binding на refresh. Никакого business HTTP клиента.

Контракт/миграция: новый явно различимый prerelease/major secure artifact; `init()` и `getLaunchParams()` legacy compatible. Secure v1 consumer обновляется вместе с Meet/Quiz, нельзя тихо расширить strict v1 shape. Старый tarball immutable и не перепаковывается под тем же номером.

Тесты: legacy SDK suite; generic context двух pluginId с разными API prefixes; source/origin/nonce/requestId/activation/plugin/destination/version mismatch; malformed boolean map, expired/context change; destroy pending/ports/32 request bound; отсутствие credential window replies/wildcard/fallback; URL traversal/redirect-destination rejection в consumer checks.

Done: общий SDK production не содержит Quiz-specific символов/permissions/paths/error codes; v2 tests и build PASS, artifact однозначно идентифицируем. Публикация допускается только в будущей согласованной реализации, в текущей задаче запрещена.

### P2. Meet backend: generic authority adapter и service isolation

Репозиторий: openvidu-meet, существующая `feature/42/quiz-host-backend`, [PR #21](https://github.com/dwspurpleteam/openvidu-meet/pull/21). Зависимость: P0, согласованные DTO P1; backend можно разрабатывать до публикации SDK.

Изменяемые компоненты: `QuizContextService`, `QuizServiceAuthService`, `QuizRosterVersionService`, `quiz-context.routes.ts`, `PluginActivationService.requireActiveQuiz`, environment/DI/server wiring. Преобразовать существующий срез в `PluginContextService`/service principal/config/observation service, удалить прежний route implementation.

Конкретные задачи:

1. Schema-validated file config targets/credentials/scopes/exposed permissions; uniqueness/canonical URLs/secret length/source ACL; no accidental credential logging. Два credentials при rotation, разные plugin identities.
2. Launch с generic v2, selected Manager registry/plugin/version и approved frontend/API target; platform facts с anonymous assurance, без Quiz admission. Hash/TTL остаются Redis; новая namespace/version отделяет старые grants.
3. Generic verify с plugin/audience/kind/activation/call/session/subject binding, current access и Manager ACTIVE. Исключить повторный Redis registration read только после выдачи server-bound grant; request-local dedup одинакового access tuple, не positive cache.
4. Private `/plugin-services/activations/{id}/{roster,lifecycle}`: derive callId через Manager, scope и ownership до чтения LiveKit, roster только ACTIVE, lifecycle после stop. Никаких endpoints с произвольным caller-selected call/room.
5. Generic roster возвращает минимальные платформенные sessions/facts, не Quiz eligible set; сохраняет durable version/freshness guards. Generic errors/no-store/limits/private exposure.
6. Counter migration выполняется offline без reset; физическое имя коллекции меняется только с переносом high-water values и контрольной сверкой. Не добавлять TTL либо новую revision semantics. При неопределённости restore выдача snapshots закрыта.

Изменения контрактов: architecture §5. Legacy meeting/member/activation API и auth middleware остаются совместимыми; secure issuance требует v2 selector. Старые Quiz service paths после coordinated upgrade отсутствуют, public ingress заранее закрывает обе namespaces на период перехода.

Тесты: перенос и расширение существующих Quiz host security tests; wrong service/scope/source/header, role/member/user epochs/revoke, original/current access tuples, no LiveKit participant, room SID replacement, Manager STOPPING/STOPPED/selection mismatch, Redis/Mongo/Manager/LiveKit errors, strict body/duplicate credentials. Cross-plugin same-origin/different-prefix и arbitrary foreign activation roster/lifecycle. Stop-before-activate, Manager route cleanup, offline counter migration и reordered observations. Негативные проверки должны достигать обработчика с **валидным credential другого плагина**, а не останавливаться только на missing token.

Done: production Meet backend независим от Quiz; per-plugin object isolation доказана, reuse прежнего room-member access helper сохранён; нет новых upstream component code changes.

### P3. Meet frontend: общий iframe host

Репозиторий/PR: те же Meet branch/#21. Зависимость: SDK P1 artifact и backend P2.

Компоненты: `PluginIframeWindowComponent`, activation view/host typing/tests, SDK vendor tarball/lockfile/pins. Удалить `pluginId === 'quiz'` и добавлять activation hint всем соответствующим registered activations; допуск secure launch по зарегистрированному iframe и backend-approved generic context. `pluginId` брать из host registration, не из сообщения iframe; сверять с response и expected pluginId. Сохранить generation/current frame/session/SID guards.

Контракт: v2 envelope/HTTP body; legacy launch response не меняется. URL hints не становятся authority. Исправить обнаруженные три lint warnings как часть изменения этого файла.

Тесты: существующий legacy host suite, v2 fixtures из P1; two iframes/sibling spoof, opaque null source, delayed reply после navigation/token/activation/call change, target mismatch, refresh/cleanup. Повторить штатный frontend lint + unit job (текущий failure не игнорируется), targeted browser host E2E.

Done: secure host открывается для synthetic plugin без source edit; оба UI SDK потребителя используют одинаковый новый artifact. Весь production Meet frontend свободен от Quiz-specific policy/config literals.

### P4. Quiz: локальная policy и адаптация integration boundary

Репозиторий: plugins, существующая `feature/42/plugin-quiz-backend`, [PR #11](https://github.com/dwspurpleteam/plugins/pull/11). Зависимость: P1/P2/P3 contracts.

Компоненты: `platform/MeetContextClient`, `LaunchPrincipal`, `LaunchAuthenticationFilter`, `RosterReconciler`, `CallLifecycleMaintenance`, configuration host credential; frontend `api.ts`, bootstrap/session adapter, vendor SDK/lockfile. Добавить обычную локальную `QuizAccessPolicy`, без универсального policy framework.

Задачи: deserialize VerifiedPluginPrincipal, проверить exact configured Quiz pluginId/audience/local activation bindings, вычислить прежние quiz authorities; filtered anonymous → собственная 403 `QUIZ_IDENTIFICATION_REQUIRED`. Фильтрация generic roster/dedup/eligibility переезжает в Quiz, сохраняются admission до close/leave semantics. Roster/lifecycle client принимает activationId; response call/room/plugin IDs проверяются против PG. Unknown room для stop-before-activate остаётся допустимым. Service header меняется на generic Authorization, credentials provisioned отдельно от user grants.

Frontend использует новый public SDK и exact approved API bases из trusted public конфигурации. Прежняя regex в **Quiz** может остаться как его локальная дополнительная защита пути, если не конфликтует с configured target; общий SDK её не содержит. UI права выводятся из Quiz allowedActions/сервера; lifecycle/roster не вызываются iframe. При refresh role/identity/permissions changes очищаются прежние privileged UI generation и stream.

Миграция: бизнес SQL/API и V1–V5 не переписываются. Subject transition — только по процедуре §3 ниже. Сохранить `quiz:*` локально в domain/security tests, это допустимая зависимость конкретного продукта.

Тесты: весь существующий Java unit/PG, activation/recovery/retention/control, privacy/reveal/concurrency/deadline suite. Client contract tests v2/no-store/TLS/redirect, mapping known/unknown roles/false/absent permissions, anonymous rejection, moderator answer. SSE reauth сравнивает вычисленные права и current facts; old/foreign grant отвергается. Browser refresh/downgrade/revocation/polling fallback/library stale response/export; network-smoke fixture обновляется без потери прежних negative controls. Нет внешнего HTTP под SQL lock.

Done: функциональность Quiz и persisted answer/receipt invariants сохранены; platform facts не считаются quiz permissions; бизнес endpoints/schema не изменились без причины.

### P5. Deployer: provisioning и изоляция

Репозиторий: deployer, существующая `feature/42/quiz-deployment`, [PR #110](https://github.com/dwspurpleteam/deployer/pull/110). Зависимость: agreed P2 config; final image pins после P3/P4.

Компоненты: Quiz Meet overlay/network service proxy, trusted generic config mount, secrets/runbook, NGINX deny rules, exact image pins. Production код/данные платформы не получают Quiz-specific branch; plugin-specific routes/networks/vars здесь допустимы.

Задачи: заменить `MEET_QUIZ_SERVICE_*` универсальным config path и credential entries; сохранить per-plugin 256-bit secrets/TCP-source isolation/TLS/CA. Public ingress закрывает весь `/meet/internal-api/v1/plugin-services` и старый Quiz private prefix до удаления старого релиза, включая normalized/case/path bypass. Основной launch endpoint остаётся доступен только с room-member auth. Manager control сеть/ACL и запрет прямых backend ports сохраняются; credentials в iframe/cookie/logs отсутствуют. Не включать UI/app флаг до stage acceptance. DB роли/encryption keys/StreamAPI target не менять по причине generic refactor.

Тесты: template/config schema check и isolated stage topology: real Manager→control, arbitrary internal workload/service→control denied, foreign plugin credential→Meet bound objects denied, shared ingress/direct port/public private routes denied; rotation/revoke и no credential log scan; static opaque CORS без credentials, SSE buffering/timeouts. Проверять реальные TCP peers, не X-Forwarded-For.

Done: reproducible install с config/provisioning второго pluginId без изменений платформенных исходников; overlays действительно установлены в independently managed apps, это не выводится из наличия YAML в Git.

### P6. Совместная приёмка и финальное удаление специализации

Репозитории: все четыре feature branches + pinned unchanged platform images. Зависимость: P1–P5. Нужен изолированный стенд, не production.

Запустить матрицу §4 с реальными Meet/Manager/Registry/Redis/Mongo/LiveKit/StreamAPI и двумя браузерами/несколькими sessions. Перенести existing fixture evidence как нижний уровень; не объявлять его full acceptance. Запустить существующие browser/load/recovery сценарии, обновив только интеграционные boundaries; измерить amplification и latency обоих концов verify. Большой dataset проверяет R-02 отдельно от default профиля.

Done: матрица пройдена, source scan reviewed, неизменность upstream sources доказана Git diff, новые pins соответствуют artifacts; все обязательные CI зелёные. Review документов сам по себе этот этап не закрывает.

## 3. Миграция и порядок поставки

Рекомендуемый переход — **без активных Quiz calls**. Полная production приёмка текущего Quiz ещё не завершена, поэтому не строим параллельный v1/v2 runtime ради неподтверждённых live consumers. До cutover оператор проверяет, есть ли реальные secure-v1 consumers/data; elapsed TTL не доказывает отсутствия сохранённых ответов.

1. Утвердить P0. Подготовить P1 SDK artifact, привязать package name/version/source SHA/hash. Выпустить только в рамках будущей разрешённой реализации; Java SDK 1.1.0 не перевыпускать.
2. P2/P3 Meet и P4 Quiz используют **один exact SDK artifact** (сверка hash), свои lockfiles/vendor tarballs и новые host fixtures. Не ссылаться на соседний checkout или mutable branch tag. Перенести integration pins после фактического artifact build, включая runtime source vs review HEAD.
3. Подготовить P5 config/secrets/routing с выключенным Quiz. Существующие PR продолжить в тех же ветках; переписать их descriptions под финальное generic поведение. Не выполнять merge в текущей задаче. У plugins base `main`, у остальных `dev`; это разные истории, blanket rebase всех на default недопустим.
4. До активации нового релиза остановить выдачу secure-v1 grants/новые Quiz activations. Дождаться завершения/остановки активных Quiz. Legacy attendance не останавливать. До 5min истекают старые grants, но permission revocation по-прежнему проверяется, старые private routes закрываются.
5. Старые finished/stopped Quiz данные оставлять с прежними subject и прежним lifecycle client до их штатной очистки на старом релизе; дождаться **подтверждённого конца соответствующих звонков + 24h**, без age-only purge и удаления templates. Затем cold upgrade. Новые subject v2 не сопоставлять с существующим live run по displayName/identity guess. Room templates не зависят от subject и сохраняются.
6. Если бизнес требует обновления с живыми runs/несовместимым сроком drain, остановить этот вариант перехода и отдельно согласовать явный subject mapping/data migration с авторитетными source IDs. Не добавлять dual auth/старую insecure service route как автоматический fallback. Этот план выбирает drain, а не оставляет решение реализации неопределённым.
7. Перед rename Mongo counter коллекции остановить все writers, перенести значения без reset, проверить count/high-water values, только затем переключить writer. Нельзя создать пустую коллекцию под новым именем при сохраняемых consumers; исходные значения держать для rollback. Новые calls имеют новые SID, но это не оправдание сбрасывать существующие.
8. На isolated stage установить config→Meet v2 host→Quiz v2 consumer и проверить P6. Merge/release порядок после отдельного разрешения: SDK artifact, Meet PR, Quiz PR, deployer pins/config. Применение runtime — config/secrets/private deny до приложений; public Quiz/UI флаг последним. Изменения Manager/Registry/StreamAPI/Java SDK source в цепочке отсутствуют.
9. Rollback: закрыть public Quiz route/выдачу новых grants, остановить новый Quiz, сохранить PG/templates/encryption keys; вернуть согласованную пару Meet+Quiz+SDK+config. Redis namespaces не смешивать. Уже начатый v2 run нельзя автоматически выдать старому v1 subject policy: остановить, сохранить данные и согласовать recovery. Никакого удаления БД/старых ключей для упрощения отката.

До release обновить нормативную host документацию после одобрения, CI/artifact/pins и runbook как единый срез; исторические отчёты пометить датой, не подделывать evidence. Данный review-коммит не изменяет `integration-pins.json` и не означает публикацию нового runtime.

## 4. Обязательная матрица приёмки

| № | Проверка | Минимальное доказательство |
|---|---|---|
| 1 | Production Meet не зависит от Quiz | `rg -n -i 'quiz|X-Quiz|requireActiveQuiz' meet-ce/backend/src meet-ce/frontend/projects meet-ce/typings/src` с исключением только tests/fixtures/docs и обязательным просмотром каждого совпадения. Ни имён классов/permission/error/path/config literals, ни скрытого plugin-specific branch; config samples/deployer данные отдельно |
| 2 | Production SDK не зависит от Quiz | `rg -n -i 'quiz|plugin-quiz' src`; результат пустой. Тестовые plugin IDs допустимы вне production. Generic URL validation проверяется негативными тестами, не просто заменой regex на любую строку |
| 3 | Новый pluginId не требует code edits | Synthetic сценарий ниже на тех же images/artifacts, изменяются только manifest/config/secrets/fixture bundle |
| 4 | Legacy attendance работает | Existing getLaunchParams/source/call SID/session semantics, activate/deactivate, participants/report download/архив smoke; его SDK artifact/API не принудительно обновляются |
| 5 | Quiz сохраняет функциональность | Девять UC и REQ-001–040/принятые DEC; library следующего call, moderator answer, identified reconnect, reveal/timers/graded/no-key, privacy и errors |
| 6 | Нет cross-plugin grant reuse | Valid grant A предъявлен backend B/verify с валидным service B →404; подмена pluginId/audience/context поля не помогает; общий ingress origin и разные API paths |
| 7 | Нет чужих activation/call | Service A → roster/lifecycle B, random activation, подмена пути activation при own grant, новый SID той же комнаты, caller-selected room/call body/query → отказ без данных. Своё lifecycle после STOPPED доступно, свой roster после STOPPED закрыт |
| 8 | Current role/revocation | Moderator downgrade, room roles/member permissions/user role epochs, kick/logout/revoke, session reconnect; REST не выдаёт новые privileges, refresh не возвращает отозванный доступ, SSE hints прекращаются в прежнем ≤15s окне. Проверить grants от старой и новой sessions отдельно |
| 9 | Нет credential/data leaks | Browser network/postMessage/storage/logs/referrer, invalid URL/destination/redirect, wildcard window reply, forged sibling, duplicate headers, public/private routing, TLS CA/hostname failures; secret/admin token/LiveKit secret/foreign roster не раскрываются |
| 10 | Прежние suite сохраняют смысл | Java unit+PG concurrency/deadline/privacy/recovery, actual SDK contract, browser, migration/backup restore/network smoke, полный sustained load. Fixtures не заменяют real platform gate |

### Минимальный synthetic plugin test

Только test fixture `integration-probe`, не второй production продукт. Маленький static iframe использует **публичный** новый frontend SDK: init trusted host/plugin/activation/API allowlist, getLaunchContext, refresh и destroy. Минимальный backend echo `/api/v1/activations/{id}/whoami` принимает user grant, делает generic verify своим per-plugin service credential и возвращает только pluginId/activationId/subjectId/identity/platformRole. Для проверок roster/lifecycle test backend вызывает соответствующие private API; iframe их не получает напрямую.

Зарегистрировать schema1.1 manifest с own frontend/control/health URL и тестовым разрешённым event set; control fixture принимает существующие Manager messages, Java SDK может использовать общий test harness. Provisioning: отдельный secret/scope/target, отличающийся API path, в том числе тест того же HTTPS origin, что Quiz. Исходники Meet/SDK/Manager/Registry/StreamAPI не меняются и не пересобираются между первым и вторым pluginId.

Два плагина в одном call плюс третий чужой call: оба запускаются, получают разные namespaces subjects/grants; two tabs одного account в одном plugin/call имеют общий subject; anonymous получает generic context, Quiz отказывает своей policy, probe может принимать session identity. Поменять grants/service credentials/activationIds местами и проверить отказы. У probe отдельно удалить `call.roster.read`: verify работает, roster→403. После deactivate probe lifecycle разрешён только его сервису, даже после Manager route cleanup; roster запрещён. После окончания call ENDED корректно запускает Quiz retention, 503/404 не запускают purge. Это проверяет реальную extensibility/security, а не переименованный mocked context.

### Полная нагрузка и recovery

Профиль прежний: 10 calls×30 subjects, одна replica. Собирать p50/p95/p99/max и долю commit→moderator aggregate >1s; отдельно submit→ACK, host verify latency/RPS, Manager/LiveKit/Mongo/Redis requests, SSE→snapshot amplification, thread/pool/SQL lock time, reconnect storm. Не трактовать локальные ACK 1.5–3s как доказанный провал именно commit→aggregate ≤1s или как успешную полную приёмку.

Sustained healthy run, expired/revoked/slow dependency, bounded overload, restart/SIGKILL, DB restore, key rotation, lost stop/late activate и stopped lifecycle backlog сохраняют подтверждённые ответы/receipts. Большой 1000×100 snapshot профилировать отдельно; query оптимизация — только по обнаруженному нарушению, без ослабления verify. Не вводить positive auth cache для прохождения load gate.

## 5. Оценка и решения на согласование

Оценка планирования для инженера, знакомого с проектом: P0/контракты 1–2 рабочих дня; SDK 1–2; Meet backend+frontend 4–6; Quiz adapters/policy 2–3; provisioning/stage+regression 3–5. Итого ориентир **11–18 инженерных дней** плюс время независимого review и готовность стенда. Это средний межрепозиторный рефакторинг, основная неопределённость — реальная topology/full-chain нагрузка и фактические live-v1 данные; не переписывание бизнеса Quiz. Этапы не означают разрешение делегировать или параллельно менять общую рабочую копию.

Ключевые решения в предложении выбраны: Meet adapter, opaque v2 grants, config targets, per-plugin service scopes, Manager ownership и post-stop lifecycle, локальная Quiz policy, cold drain cutover. Остаются вопросы **согласования/эксплуатационной проверки**, а не пустые варианты реализации:

- Утвердить минимальный scope изменений Meet/SDK и новые generic contracts вместо прежних Quiz-specific DEC технической части; продуктовые DEC не меняются.
- Подтвердить окно cold cutover и наличие/отсутствие живых secure-v1 consumers; при требовании zero-downtime нужна отдельная доказуемая migration proposal.
- Назначить владельца provisioning target/secret config и предоставить isolated stage topology для P5/P6. Нельзя считать YAML автоматически установленным.
- Подтвердить, что будущая Manager cleanup не удалит activation binding раньше подтверждения конца call consumers. Текущий pinned код его сохраняет, нового upstream изменения сейчас нет.

До независимого согласования выполнение P1–P6, публикация SDK/образов, merge и deployment запрещены текущим scope. Достаточный результат этой задачи — проверенные review-документы и documentation-only commit в существующей plugins ветке.
