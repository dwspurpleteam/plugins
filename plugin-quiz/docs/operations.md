# Эксплуатация и восстановление Quiz

Используется одна реплика backend и PostgreSQL как источник подтверждённого состояния. Обновление выполняется stop/start, не overlapping rollout. Runtime role не имеет DDL; Flyway работает отдельной ролью. Топология TLS/listeners и provisioning: [deployer](https://github.com/dwspurpleteam/deployer/blob/HEAD/docs/quiz-deployment.md); сборка: [backend README](../backend/README.md).

## Конфигурация и запуск

| Переменная | Назначение |
|---|---|
| `QUIZ_DB_URL` | В общей сети Docker Quiz подключается к PostgreSQL с `sslmode=disable` |
| `QUIZ_DB_USER` / `QUIZ_DB_PASSWORD` | Runtime role, только DML |
| `QUIZ_MIGRATION_USER` / `QUIZ_MIGRATION_PASSWORD` | Отдельная migration role |
| `QUIZ_MEET_BASE_URL` | В сети GitSail используйте `http://meet:6080/meet`. Для остальных адресов нужен HTTPS |
| `QUIZ_PUBLIC_API_BASE_URL` | Доверенный canonical public API base Quiz, должен совпадать с audience host context |
| `QUIZ_MEET_SERVICE_KEY` | Ключ Quiz для доступа к Meet, 32 случайных байта в base64url без заполнения |
| `QUIZ_STREAM_API_TARGET` | `host:port` с TLS и JVM truststore |
| `QUIZ_ENCRYPTION_KEY` | Ключ шифрования `primary`, 32 байта в base64 |
| `QUIZ_CONTROL_ENABLED` / `QUIZ_CONTROL_BIND_ADDRESS` / `QUIZ_CONTROL_PORT` | Прием команд в общей сети на `quiz:8082` |
| `QUIZ_CONTROL_INGRESS` / `QUIZ_CONTROL_MANAGER` | Имена ingress и Manager в общей сети Docker. Quiz проверяет оба адреса |


Исходник defaults: [application.yml](../backend/src/main/resources/application.yml). GitSail формирует один `service.env` для Quiz. Пароли и ключи видны пользователям с доступом к `docker inspect`. Для установок с файлами сохранена поддержка `QUIZ_MEET_SERVICE_KEY_FILE` и `QUIZ_ENCRYPTION_KEY_FILE`. Путь к файлу имеет приоритет над значением из окружения.

JVM truststore должен доверять CA StreamAPI и внешнего Meet при подключении по HTTPS; hostname verification не отключается. `quiz.stream-api.tls-ca-file` валидирует X.509, CA также требуется JVM. Metadata ограничена `x-plugin-version`/`x-client-name`. Не включать HTTP/gRPC body/debug/config logging, actuator env или trust-all clients.

1. Подготовить PostgreSQL, runtime/migration roles, ключ Meet и ключ шифрования, TLS и сети.
2. Запустить backend: Flyway и advisory fence предшествуют workers. Повторный backend не проходит startup. SDK получает `CONNECTING`, persisted активации подключаются с bounded retries/generation guards и roster reconciliation.
3. Дождаться readiness: DB, migrations, singleton fence, Boot. Liveness не зависит от Meet. Outage authority означает degraded/503, а не завершение звонка; подтверждённые данные сохраняются. Новый START требует `CONNECTED` SDK.
4. Проверять moderator `platformStatus` и metadata `activation.recovery_diagnostic`: `RECOVERING`, `SDK_FAILURE`, `CREDENTIAL_UNAVAILABLE`, `RETRY_EXHAUSTED`, `ACTIVATION_CAPACITY`. Исправить CA/сеть/ключи до перезапуска exhausted recovery; не скрывать ошибку созданием пустого проведения.

Потеря fence останавливает работу/закрывает streams и даёт 503, без автоматического переизбрания. Остановить старый процесс, установить авторитетную DB и запустить одну замену. Graceful shutdown приложения — 20 с, контейнера — 30 с. После обновления проверьте запуск и остановку викторины через Manager

## Ключи и ротация

Добавить новый key file, сохранив старые keyIds; выбрать `quiz.encryption.active-key-id` и перезапустить. При recovery credentials расшифровываются сохранённым keyId и атомарно перешифровываются AES-GCM с новым nonce и activation/call AAD перед SDK reuse. Новые активации используют новый ключ.

Проверять только metadata: `SELECT secret_key_id,count(*) FROM activation GROUP BY secret_key_id;`. Не выводить ciphertext, nonce, fingerprints, service keys или plaintext secrets. STOPPED rows и backups могут требовать старый ключ: хранить его до истечения всех таких данных. Ключи резервировать отдельно от DB. Потеря ключа блокирует соответствующие подписки/новый START, но не удаляет сохранённые викторины.

При ротации обновите ключ в Meet и Quiz одновременно и перезапустите оба сервиса; hot reload и несколько параллельных credentials не предусмотрены. На каждый plugin — отдельный секрет и минимальные scopes. После выключения launch retain lifecycle credential до подтверждённого конца собственных звонков.

## Lifecycle и retention

Durable worker опрашивает неподтверждённые активации, включая STOPPED/tombstones/неизвестную room, с периодом 60 с плюс bounded batch lag. RPC выполняются вне SQL transactions. Только authenticated ENDED устанавливает неизменный anchor: фактический endedAt либо первое подтверждение по часам DB. ACTIVE/unknown/outage не разрешают purge.

Через 24 ч cleanup блокирует activation → quizzes → questions, удаляет ответы/selections/receipts и runtime credentials/activation. Batch ограничен 32 активациями, повторы безопасны, **room templates сохраняются**. Недоступность lifecycle может задержать удаление больше чем на 24 ч; контролировать backlog, а не удалять данные только по возрасту.

## Backup и restore

Использовать `pg_dump --format=custom` с защищённым `PGPASSFILE`, без пароля в URL/CLI. Dump содержит ответы и encrypted credentials: нужны шифрование, ограничение доступа и срок хранения. Отдельно сохранять соответствующие keyIds и config/image pins. Production RPO определяется проверенным backup/WAL interval; фиксированные RPO/RTO этой реализацией не обещаются.

Restore выполняется в изолированную PostgreSQL с восстановленными grants runtime/migration roles и закреплённой версией приложения. До переключения **остановить старое приложение и убрать его ingress**: advisory fences разных DB servers не защищают от split-brain. Независимо подготовить service key, все нужные encryption keys и truststore. Запустить одну реплику, проверить readiness, SDK recovery, roster freshness, catch-up, ранее принятый answer и исходный receipt, независимость template/run и STOPPED lifecycle. Подтверждённые стендовые SIGKILL/restore результаты и их границы: [testing.md](testing.md).

## Ресурсы и наблюдаемость

Текущие защиты ресурсов: до 32 active activations (можно уменьшить `quiz.limits.active-activations`), 64 concurrent actual Meet verifications, admission для 32 write requests с конечным ожиданием 5 с, Hikari 12 connections/2 с acquisition timeout. HTTP virtual threads: 1024 connections/backlog 512. SSE: 512 суммарно, 4 на subject; send queue 128, pressure откладывает bounded dirty hints, но не ослабляет authentication expiry.

Request body ограничен 16 MiB, одновременно до 4 large/chunked mutation bodies; portable definition JSON — 1 MiB. По trusted subject: writes 4/s burst 8, speaker reads 4/s burst 8, moderator reads 20/s burst 40; bucket map 4096 с idle eviction. Ошибки admission не создают optimistic ACK. Эти пределы — защита, а не гарантированная capacity. В профиле 1×30 критерий задержки выполнен в одном из двух прогонов. Подробности приведены в [отчёте о нагрузочном тестировании](load-testing/report.md).

Метрики: `quiz.host.verify.duration/requests/inflight`, `quiz.command.duration/outcomes`, `quiz.db.activation.lock.duration/lock.waiters`, `quiz.sdk.attempts/subscriptions`, `quiz.deadline.lag.seconds`, `quiz.roster.oldest.age.seconds`, `quiz.lifecycle.oldest.unconfirmed.seconds`, `quiz.lifecycle.pending/observations`, `quiz.retention.removed`, `quiz.streams.active/events/rejected/deferred`, `quiz.rate.rejected`, Hikari/Tomcat. Не использовать subject/call/token как metric labels. Actuator по умолчанию открывает только health; export metrics требует отдельно защищённого operator path.

Audit `quiz_event` содержит fixed event/outcome и activation/call/quiz/question/request IDs, без subject, selections, correct keys, credentials, payloads и raw exception text. Переходы логируются после commit; control characters в call IDs редактируются. Доступ и retention operational logs ограничиваются инфраструктурой. Не включать подробное логирование запросов ради диагностики авторизации.
