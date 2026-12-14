# Контракты интеграции Quiz

Машиночитаемые схемы и OpenAPI в этой директории задают точные DTO, методы, поля и ошибки. Название каталога `v1` относится к комплекту контрактов; secure launch использует `schemaVersion:2`. Secure v1 не поддерживается, параллельной migration/negotiation реализации нет. Browser business API, portable definition, Manager control и PostgreSQL V1–V5 сохраняют собственные действующие контракты.

## Источники контрактов

- `host.schema.json`, `host.openapi.json` — универсальные launch context, проверка grant, roster и lifecycle; канонические формы для adapters/fixtures.
- [browser.openapi.json](browser.openapi.json) — browser API; [definition.schema.json](definition.schema.json) — portable quiz definition; [events.schema.json](events.schema.json) — SSE hints; [control.schema.json](control.schema.json) — Manager control; [policies.json](policies.json) — продуктовые политики; [examples.json](examples.json) — контрактные примеры. Имена файлов и версии используются тестами и сборкой.
- `integration-pins.json` — закреплённые source/package/image refs. Записанная в нём нагрузочная приёмка относится к первому успешному 1×30 run; последний подтверждённый повтор описан в [нагрузочном отчёте](../../docs/load-testing.md).

Универсальная модель доверия, document proof/MessageChannel, binding grants, service scopes, HTTP paths, roster ordering и lifecycle описаны у владельца API — в [Meet](https://github.com/dwspurpleteam/openvidu-meet/blob/feature/42/quiz-host-backend/docs/plugin-integration.md). Публичные TypeScript interfaces — в [frontend-sdk](https://github.com/dwspurpleteam/frontend-sdk/blob/feature/42/secure-launch-contract/README.md). Эти описания не заменяют runtime validation и backend authorization.

## Browser API и control

Browser paths относительны доверительному `apiBaseUrl` (в приложении `/api/v1`, во внешнем ingress с prefix плагина). Каждый вызов, включая SSE, использует `Authorization: Bearer <Meet grant>`; caller не задаёт trusted subject или роль. Все пути ниже начинаются с `/activations/{activationId}`:

| Операция | Метод / окончание пути |
|---|---|
| Актуальная безопасная проекция / hints | `GET /state`, `GET /events` |
| Валидация / создание викторины | `POST /quiz/validate`, `POST /quizzes` |
| Definition / готовность / экспорт | `GET, PUT /quizzes/{quizId}/definition`, `POST /quizzes/{quizId}/ready`, `GET /quizzes/{quizId}/export` |
| Room library | `GET, POST /library/templates`, `GET, PUT /library/templates/{templateId}`, `POST /library/templates/{templateId}/delete`, `GET /library/templates/{templateId}/export` |
| Управляющая команда / ответ | `POST /commands`, `POST /answers` |
| История разрешённого feedback / итоги | `GET /quizzes/{quizId}/feedback-history`, `GET /quizzes/{quizId}/results` |

Доступ зависит от локальных прав и состояния, а не только наличия токена. Payload, version/revision guards и response projection определяет OpenAPI. Mutations используют requestId/receipt; при повторе сохраняют исходные payload и requestId. Ошибка `Problem` содержит `code`, `status`, `requestId`, `retryable`, при необходимости ограниченные `fieldErrors`/`currentControlVersion`; payload и raw exception в неё не включаются. Conflict требует чтения свежего состояния; transient infrastructure error не закрепляет отказ навсегда.

Приватный Manager control принимает activate/deactivate по существующей schema `1.0`, с activation/call/plugin/version/registry и activationSecret. Deactivate не требует нового requestId; идемпотентность и STOPPED tombstone реализованы на стороне Quiz. Этот control не является browser API и не публикуется через public ingress.

## Особенности потребителя Quiz

`roomId` — room name, `runtimeCallId` — Room SID/Manager callId, `session.id` — LiveKit participant identity. Meet предоставляет plugin/call-scoped stable subject, текущие platform facts и opaque grant; Quiz проверяет привязку к собственной активации и trusted `apiBaseUrl`. Нельзя принимать subject/role/permissions из browser request или пересылать credential на redirect.

`QuizAccessPolicy` локально требует identified `account`/`personal-member`, `meetingJoin` и `speaker`/`moderator`; manage — только moderator, отвечать может и moderator. Anonymous отклоняется Quiz. Roster фильтруется/deduplicates по этим правилам только внутри Quiz; платформа не знает cohort или grading.

Roster применяется только с большей observation version в том же call; capturedAt/observedAt не являются атомарным историческим census. Admission дополняется пока вопрос открыт, leave его не удаляет; closed cohort не достраивается задним числом. Ошибка authority не подтверждает call end. Собственный STOPPED lifecycle опрашивается независимо от SDK и задаёт retention anchor только после авторитетного ENDED; room templates не удаляются вместе с run.

Первый Manager activationSecret сам по себе не удостоверяет отправителя: обязательны private HTTPS listener и TCP source ACL без public/direct/shared ingress bypass. Secrets сохраняются зашифрованными; scope service credential не заменяет object-level ownership check. Бизнес-правила и данные: [архитектура Quiz](../../docs/architecture.md); TLS/сети: [deployer](https://github.com/dwspurpleteam/deployer/blob/feature/42/quiz-deployment/docs/quiz-deployment.md); проверка: [testing.md](../../docs/testing.md).
