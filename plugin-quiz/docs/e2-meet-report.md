# E2: серверный Meet EXT-03 — 11.12.2026

**Реализован только серверный срез Meet. Весь E2 не завершён.**
E0/E1 приняты и не дорабатывались. Frontend SDK, Meet frontend, Java auth/control/ActivationService,
SDK subscriptions и бизнес-логика Quiz не изменялись. Deployment не выполнялся.

## Репозитории и сохранённый результат

Meet: [feature/42/quiz-host-backend](https://github.com/dwspurpleteam/openvidu-meet/tree/feature/42/quiz-host-backend),
база `dev@bd8ec280bca5ba5057fad1d8ec77a347a783e7f2` сверена через git fetch и совпала с E0 pins.
Работа велась в отдельном worktree `../openvidu-meet-quiz`. Исходная копия Meet на
`fix/plugin-report-downloads` и пользовательские изменения в `docs/plugin-activation.md` и
`docs/floating-windows-and-plugin-integration.md` оставлены нетронутыми.

Коммиты Meet (отправлены в GitHub):

- [b5b39619](https://github.com/dwspurpleteam/openvidu-meet/commit/b5b3961986301f3bce2f0a7bb89b05d52b3b1705) — endpoints, grants, shared access checks, service credential, roster/lifecycle, тесты и CI.
- [d8eb0681](https://github.com/dwspurpleteam/openvidu-meet/commit/d8eb0681) — исправление quoting health commands контейнеров CI.
- [d1cf1a42](https://github.com/dwspurpleteam/openvidu-meet/commit/d1cf1a42a26dc5d1268d26f49fd08ea28c2cfd8f) — защита TTL boundary и диапазона версии.
- [22a0ad13](https://github.com/dwspurpleteam/openvidu-meet/commit/22a0ad13d236aaf7d950c8c89f7ee05aea8cd031) — консервативная freshness roster и проверка задержанного snapshot; итоговый implementation pin.

Plugins: `feature/42/plugin-quiz-backend`, обновлены host contracts, implementation-plan, architecture,
open-questions и integration-pins; этот отчёт является точкой передачи. Java/frontend source не менялся.
Pin базы E0 сохранён отдельно от нового `implementations.meetQuizHost`; новый образ ещё не собран/не развёрнут.

## Реализация и решения

Подробное описание, конфигурация и воспроизведение тестов:
[Meet docs/quiz-host-integration.md](https://github.com/dwspurpleteam/openvidu-meet/blob/feature/42/quiz-host-backend/docs/quiz-host-integration.md).

- Launch endpoint принимает existing room-member Bearer только из заголовка; query credentials
  запрещены. Используются TokenService/schema и общий с roomMemberTokenValidator helper проверки
  room/member/user epochs и participant revocation. Общая auth policy, activate/deactivate не переписаны.
- Проверяются текущий standard participant, meetingJoin, identified account/personal member, SID
  до/после чтения, принадлежность ACTIVE quiz activation через существующий PluginActivationService
  и current Manager status. Anonymous/service identities не допускаются.
- Subject: SHA-256 JSON tuple `[Room.sid, account|guest, userId|memberId]`, prefix `quiz:`.
  Тот же аккаунт/персональная ссылка сохраняет subject при re-entry/refresh, другой SID меняет scope.
  Имя/IP/session не используются как идентичность. Участники не могут менять собственные trusted
  metadata: существующий RoomMemberService задаёт `canUpdateOwnMetadata:false`.
- Opaque grant: randomBytes(32), base64url43, TTL min(300s, source exp), только hash/context/TTL
  в существующем Redis. Нет JWT/JWKS, передачи исходного JWT/LiveKit secrets и positive auth cache.
  Verify каждый раз читает текущие authority sources. Ошибки зависимостей маскируются как503.
- Служебный ключ из `MEET_QUIZ_SERVICE_KEY_FILE`: отдельный random256-bit secret, constant-time
  SHA-256 comparison, scope только verify/roster/lifecycle. Файл не читается через public API,
  secret не выводится при конфигурации/ошибках. Rotation требует restart. Включено no-store,
  ошибки и validation не отражают credential, grants или dependency messages.
- Lifecycle опирается на полный успешный LiveKit listRooms, exact SID; не зависит от activation,
  SDK, browser grant, наличия участника, Redis/Mongo. Missing SID после успешного lookup → ENDED;
  unknown roomId допустим, endedAt=null; ошибка/timeout authority →503. Worker Quiz не реализован.

Минимальное уточнение контракта версии: integer shape сохранён, добавлен safe maximum и описан
durable порядок **попыток наблюдения**. Existing MongoDB `QuizRosterVersion` резервирует sequence
атомарно с majority write concern до чтения snapshot; запоздалый запрос сохраняет меньшую version.
Consumer применяет только `version > lastApplied`. Пропуски допустимы; capturedAt — начало сборки,
консервативная freshness, не исторический census и не ordering key. Process restart и Redis loss/restore
не сбрасывают Mongo sequence. No TTL; rollback Mongo backup требует восстановления high-water marks
или завершения затронутых calls. Cohort/admission/business logic на Meet не реализуются.

## Проверки

| Проверка | Фактический результат |
|---|---|
| Production tsc и test tsc на Windows | PASS |
| Full backend ESLint, max-warnings0 | PASS |
| Затронутые unit/regression suites (auth, activate/deactivate, room-member, meeting, participant) | 10 suites / 106 tests PASS |
| Повтор после review (Quiz/auth/activation/participant) | 5 suites / 80 tests PASS |
| Dedicated HTTP + Redis7 + Mongo8 + host JSON Schema2020-12 contracts | 4 integration tests PASS; повтор после freshness fix PASS |
| plugins `npm test` | 12 tests PASS; оба OpenAPI/schema examples проверены |
| Full Ubuntu CI, commit d8eb0681 | PASS: frozen install, typings/backend build, types, lint, **66 suites / 586 unit tests**, 4 integration tests; [run](https://github.com/dwspurpleteam/openvidu-meet/actions/runs/48671343229) |
| Финальный CI на 22a0ad13 | **PASS**: frozen install, typings/backend build, types, lint, полный unit-набор и dedicated integration; [run](https://github.com/dwspurpleteam/openvidu-meet/actions/runs/48671859782) |
| Plugins CI на 18ed677 (контракты и документация EXT-03) | **PASS**: clean build с обоими SDK/PostgreSQL, packaging/reproducible archive; [run](https://github.com/dwspurpleteam/plugins/actions/runs/48672309887) |
| git diff --check | PASS |

Dedicated integration использует настоящие MongoDB/Redis, JWT signature verification, production
repositories, PluginActivationService, LiveKitService и HTTP routes. LiveKit/Manager представлены
HTTP protocol fixtures; это не end-to-end проверка развёрнутого медиакластера.
Проверены unknown/expired/revoked/foreign grants, role/permission changes, новый SID той же комнаты,
anonymous/identified guests, стабильность subject, фильтрация roster, concurrent versions и delayed response,
re-instantiation services/Redis flush, current Manager failure/deactivate, wrong service key, lifecycle
без activation/roomId, infrastructure503 без ложного ENDED и отсутствие секретов в ответах/логах.

Первый локальный full-suite прогон выявил ESM import cycle после подключения нового сервиса;
порядок импортов исправлен, participant suite повторно прошёл. Windows path/system-info tests
существующего проекта не работают с Windows file URL; обычные shell build scripts используют Unix
команды и падают на генерации документации через cmd. Эти прогоны не записаны как успешные.
Ubuntu CI проверяет те же тесты без отключений. Первый CI упал до checkout на quoting Docker
health command; исправлен отдельным коммитом, следующий полный CI прошёл.

## Оставшиеся проверки и точка продолжения

**Обязательные EXT-05/E10:** provision отдельного ключа, private default-deny Quiz→Meet ingress,
идентичность workload, запрет public/shared/direct-port bypass, TLS CA/hostname validation на стенде.
Код использует существующий HTTP listener Meet: сетевой изоляции сам по себе не обеспечивает.
Deployer не менялся; сеть и deployed TLS не проверены и не считаются выполненными.

Existing полные media-cluster integration suites (room-members/security/meetings) требуют OpenVidu
deployment/LK CLI и локально не запускались. Их нельзя считать пройденными по HTTP fixtures или
unit regressions. Real browser reconnect и secure SDK handshake требуют EXT-01/02; нагрузка — E11.
Изменений Manager/Registry/StreamAPI/Java SDK/OpenVidu-LiveKit core нет.

Следующая отдельная задача: использовать implementation pin Meet, реализовать EXT-01, затем EXT-02,
далее Quiz Java auth/control/subscriptions по E2. E2 gate пока открыт. В этой сессии после EXT-03
работа останавливается; автоматического перехода к следующим частям нет.

## EXT-01: типы и runtime-валидация

Отдельным небольшим блоком реализованы только контракты frontend SDK. Ветка
[`feature/42/secure-launch-contract`](https://github.com/dwspurpleteam/frontend-sdk/tree/feature/42/secure-launch-contract)
от согласованного `dev@bc56d30759459cf86d1ba6854939bb951ad22c4c`; исходная копия была чистой.
Implementation commit: [`b97420f`](https://github.com/dwspurpleteam/frontend-sdk/commit/b97420f86f58321d279ce5e16679846bd3bf86f6),
итоговый pin с форматированием README: `162f3afa3683a2dedb9f49d244e92af08af1159a`. Оба отправлены.

Добавлены SecureLaunchContext/QuizPermission, secure request/result/error types и три pure parsers
через public entry point. Проверяются strict fields, версия, UUID, длины, permissions allowlist,
opaque token/API path/date-time, call.id=runtimeCallId, correlation requestId/nonce/activation.
call.name опционален по host schema; legacy LaunchParams остаётся прежним.
Wire encoding/error allowlist уточнены в host-integration.md. Validation error имеет постоянное
сообщение без исходных данных; error envelope не принимает произвольный host message.
Legacy bridge/union/source check и getLaunchParams не менялись; secure replies им не принимаются.

Проверки: npm ci (audit0), npm run check PASS; direct tsc compilation и полный Node test runner:
**14 PASS, 0 skipped**, включая прежние9 и новые5. git diff --check PASS после исправления README.
Обычный npm test на Windows остановился до тестов на существующем build.mjs spawn tsc ENOENT;
build script не менялся, прямой запуск compiler/runner указан отдельно и не объявляется npm test.
Ubuntu [CI на implementation commit](https://github.com/dwspurpleteam/frontend-sdk/actions/runs/48676771510)
прошёл: обычная сборка и npm test успешны; существующий workflow также публикует branch package.

Продолжение: реализовать secure transport в SDK — доверенный configured origin, crypto generation,
MessageChannel/source/origin/binding checks, getLaunchContext/refresh, timeout/unsupported-host,
destroy и disposal. Затем EXT-02 и Java adapters по отдельным задачам. В этом блоке transport,
получение/обновление grant, Meet frontend и Java не реализованы. EXT-01/E2 не завершены.
Production SDK dependency/artifact pins Quiz не обновлены; branch package существующего CI
не является разрешением использовать частичный API как завершённую secure интеграцию.
Временные worktrees/контейнеры не создавались. Созданные для проверок dist/node_modules удалены.
