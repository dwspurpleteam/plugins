# Архитектура Quiz

Quiz — плагин для проведения викторин внутри звонка. Модератор готовит вопросы, выбирает режим времени и видимость правильных ответов, управляет проведением и видит статистику. Участник отвечает и получает только собственное состояние и разрешённые результаты. Исходные требования: [requirements.md](requirements.md); проверка реализации: [testing.md](testing.md).

## Компоненты и границы ответственности

```mermaid
flowchart LR
    M[Meet: пользователь и звонок] -->|MessageChannel: secure context v2| UI[Quiz UI]
    UI -->|HTTPS: grant / REST / SSE| Q[Quiz backend]
    Q -->|service credential: verify / roster / lifecycle| M
    PM[Plugin Manager] -->|HTTPS| I[Ingress]
    I -->|activate / deactivate| Q
    R[Plugin Registry] -->|manifest / frontend URL| PM
    Q -->|Java SDK: события активации| S[StreamAPI]
    Q --> PG[(PostgreSQL)]
```

| Компонент | Ответственность |
|---|---|
| Meet | Проверенная identity, membership, текущие роль и platform permissions; привязка активации; выдача и проверка opaque grants; минимальный roster и lifecycle |
| frontend SDK | Защищённый транспорт контекста и проверка структуры/bindings, без бизнес-правил |
| Manager / Registry | Выбор опубликованной версии, frontend URL, создание и остановка активаций, control contract |
| StreamAPI / Java SDK | Подписка на разрешённые события звонка; события запускают reconciliation, но не заменяют проверку доступа |
| Quiz | Все бизнес-разрешения, eligibility, библиотека, проведение, ответы, подсчёт, таймеры, recovery и retention |
| Deployer | TLS, секреты, закрытые сети и маршруты. Базу PostgreSQL создает администратор |

Универсальная интеграция описана в [Meet](https://github.com/dwspurpleteam/openvidu-meet/blob/HEAD/docs/plugin-integration.md), публичный API браузерного SDK — в [frontend-sdk](https://github.com/dwspurpleteam/frontend-sdk/blob/HEAD/README.md). Здесь описаны только правила Quiz. Исходники Manager, Registry, StreamAPI, Java SDK, OpenVidu/LiveKit core и Attendance не изменены.

Backend: Java 25, Spring Boot 4.1.1, Gradle 9.8.1, PostgreSQL 17.7, Flyway, Spring Data JPA 4.1.1 и Hibernate ORM 7.4.5.Final. Весь persistence layer использует JPA repositories, JPQL и DTO projections; PostgreSQL native queries изолированы в repositories. Единственный прямой JDBC — сессионный singleton fence на выделенном соединении. Frontend: React 19.1, TypeScript 5.9, Vite 7. Используется Java SDK `pluginsdk:plugin-sdk:1.1.0`. Frontend SDK закреплён в frontend/vendor и lockfile; [происхождение артефакта](../frontend/README.md). Работает одна реплика backend; дополнительного брокера, Redis-клиента Quiz или отдельного сервиса авторизации нет.

## Запуск и авторизация

1. Manager отправляет команду на `https://calls.vareonix.cc/apps/plugin-quiz/control` через общий ingress. Quiz сохраняет binding активации и зашифрованные credentials, подключает Java SDK и запускает reconciliation.
2. Meet открывает зарегистрированный frontend в sandbox. SDK запрашивает расширенные параметры через getLaunchParams() и MessageChannel v2. Meet вычисляет apiBaseUrl относительно каталога frontend.url-web выбранной версии плагина. Основной room-member token остаётся в Meet.
3. UI использует только доверенный `apiBaseUrl` из контекста и передаёт opaque grant в API Quiz. Redirects и изменение destination не допускаются.
4. `LaunchAuthenticationFilter` вызывает `MeetContextClient` для каждого REST-запроса и подключения SSE. Meet проверяет актуальные membership, role, permissions, revocation и состояние активации. Положительного межзапросного authorization cache нет.
5. Quiz сверяет plugin/activation/room/call bindings с локальным состоянием. `QuizAccessPolicy` преобразует платформенные facts в локальные `quiz:read`, `quiz:answer`, `quiz:manage`.

Политика Quiz допускает только `identified` identity вида `account` или `personal-member`, platform permission `meetingJoin` и роль `speaker`/`moderator`. Управлять может только moderator; moderator также может отвечать. Anonymous отклоняется именно Quiz. `subjectId` стабилен в рамках plugin/call для подтверждённого аккаунта или персональной ссылки; display name, IP и browser request не удостоверяют личность. Несколько сессий одного subject не создают несколько участников.

При refresh SDK сохраняет неизменность plugin/activation/room/call/session/subject/API destination. Изменяемые role/permissions повторно проверяются backend. UI очищает устаревшие privileged projections, отменяет запросы и пересоздаёт соединения при смене контекста. SSE проверяет доступ повторно: проверка начинается через 8 секунд, предельный интервал — 15 секунд; просроченный или отозванный контекст закрывает поток.

## Библиотека и жизненный цикл

Библиотека шаблонов общая для комнаты. Читать и менять её могут модераторы активного звонка этой комнаты. Шаблон хранится до явного удаления. Каждый запуск получает независимый snapshot с новыми ID вопросов и вариантов; редактирование/удаление шаблона не меняет уже созданную викторину.

Викторина проходит `DRAFT → READY → RUNNING → COMPLETED`; прекращение активации или звонка переводит незавершённое проведение в `CANCELLED`. Одновременно в активации допускается одна нетерминальная викторина. Вопросы имеют состояния `NOT_OPENED`, `OPEN`, `CLOSED`, одновременно открыт максимум один вопрос. Управляющие команды: `START`, `CLOSE_QUESTION`, `NEXT_QUESTION`, `FINISH`. Выход модератора не останавливает проведение; продолжить управление может другой текущий moderator. Кнопка Continue закрывает локальный feedback, а не переводит весь звонок к следующему вопросу.

| Режим | Правило времени |
|---|---|
| `MANUAL` | Автоматического deadline нет; переходы выполняет модератор |
| `GLOBAL` | Абсолютный срок всей викторины; ручное закрытие вопроса не останавливает общий таймер |
| `QUESTION` | Срок текущего вопроса; по истечении автоматически открывается следующий, последний завершает викторину; ручное закрытие снимает срок вопроса |

Время принятия определяется `QuizTime` через PostgreSQL `clock_timestamp()` **после захвата блокировок**. Ответ разрешён строго до deadline, а не по времени поступления HTTP или часам браузера. После downtime catch-up проходит просроченные переходы по исходной временной шкале, не продлевая сроки. Завершение звонка не подменяется командой `FINISH` с обычными итогами.

## Ответы, статистика и приватность

Поддерживаются single/multiple choice и вопросы без ключа правильности. При разрешённой замене учитывается последний принятый ответ. Повтор запроса не является новой редакцией ответа. Точное совпадение множества даёт `CORRECT`, частичное пересечение — `PARTIAL` без дробных баллов; без ключа — `UNGRADED`. Процент округляется half-up по открывавшимся graded-вопросам, включая пропущенные; `NOT_OPENED` и вопросы без ключа исключены из знаменателя.

Политики показа: `AFTER_QUESTION` после общего закрытия вопроса, `AFTER_QUIZ` после `COMPLETED`, `NEVER` скрывает ключи, оценки и баллы обычному участнику. Moderator сохраняет привилегированный доступ. Participant projections не содержат чужих ответов, moderator aggregates или запрещённых ключей, включая JSON и события, а не только видимые элементы UI.

Cohort — локальная бизнес-проекция Quiz. В него входят eligible speakers/moderators с dedup по stable subject. Пока вопрос открыт, добавляются поздние участники; уход не удаляет участника или ответ. Принятый ответ может подтвердить admission своего subject до очередного roster poll. После закрытия состав не дополняется задним числом. При recovery используются сохранённый cohort, freshness и basis; платформа не предоставляет исторический журнал membership или атомарный roster на момент закрытия.

## Данные и конкурентность

PostgreSQL — источник истины для подтверждённого состояния. Миграции V1–V5 сохраняются без переписывания:

| Миграция | Назначение |
|---|---|
| V1 | Runtime schema |
| V2 | Активации, membership snapshot и зашифрованные activation credentials |
| V3 | `quiz_template`, `quiz`, `question`, `question_option`, `question_participant`, `answer`, `answer_selection`, `command_receipt` |
| V4 | Наблюдение cohort/roster и freshness |
| V5 | Recovery/lifecycle и retention |

Уникальность answer задаётся парой question/subject. FK не позволяют выбрать вариант чужого вопроса. `command_receipt` привязан к requestId, activation, subject, операции и hash содержимого: тот же запрос возвращает исходный ACK, другое содержимое под тем же requestId — конфликт. Infrastructure 503 не сохраняется как окончательный отказ, поэтому допустим безопасный повтор после восстановления.

Схемой управляет только Flyway: `spring.jpa.hibernate.ddl-auto=validate`, `spring.jpa.open-in-view=false`. Entities отображают существующие таблицы и составные ключи; сохранены ограничения и каскады PostgreSQL. Связи агрегатов хранятся как явные IDs, коллекции читаются DTO projections и пакетными запросами. ORM не загружает связанные строки неявно и не выполняет каскадные SELECT/DELETE при retention.

| Операции | Persistence |
|---|---|
| Авторинг и библиотека | `QuizRepository`, `QuestionRepository`, `OptionRepository`, `QuizTemplateRepository`; определения читаются двумя DTO projections |
| Ответы и receipts | `AnswerRepository`, `SelectionRepository`, `ReceiptRepository`, `CohortRepository`; новые строки сохраняются через `JpaRepository`, изменение revision — через JPQL compare-and-set |
| Активации, roster, lifecycle | `ActivationRepository`, `MemberRepository`, `QuizLifecycleRepository`; generation guards, ordered locks и bulk retention |
| Согласованные представления и audit | `*Snapshot`, `AnswerView`, `OwnAnswerSelection`, `QuestionCounts`, `AuditBinding`; JPQL/native projections без ResultSet mapping |
| SSE, deadlines и диагностика | `StreamRepository`, `DeadlineRepository`, `ObservationRepository`; отдельные проекции вместо загрузки агрегатов |

`JpaTransactionManager` обслуживает существующие `TransactionTemplate` границы. Шаблоны защищены `PESSIMISTIC_WRITE` и `@Version`. Ответ имеет `@Version`; revision изменяется атомарным JPQL с условием предыдущей версии, включая замену при неизменном `acceptedAt`. `expectedControlVersion`, `expectedAnswerRevision`, activation generation и receipt hash сохраняют прежние проверки конкуренции и идемпотентности.

Создание строк с назначенными UUID и составными ключами использует `Persistable`, чтобы `save` не выполнял existence SELECT на каждую строку. Roster читает существующих members одним JPQL запросом по activation/subject IDs, затем использует `saveAllAndFlush`; `findAllById` для составных ключей здесь не применяется. Выборки retention загружают только IDs, ответы удаляются перед ключами вариантов; оставшиеся дочерние строки удаляют существующие каскады БД. Для activation применяется `PESSIMISTIC_WRITE` с skip-locked hint.

Все bulk mutations выполняются немедленно через `@Modifying(flushAutomatically=true, clearAutomatically=true)`: persistence context не содержит устаревшие состояния после JPQL/native updates. При ответе `save`/`saveAll` регистрируют вставки answer и selections в порядке FK; modifying-запрос обновления версии Quiz явно выполняет их flush перед UPDATE. Receipt сохраняется через `saveAndFlush` до завершения транзакции. Замена определения сначала удаляет вопросы с каскадами БД, затем вставляет вопросы и варианты; flush выполняется до повторного использования IDs/ordinal, контекст очищается порциями. ACK и события выдаются после успешного commit.

Проверки request binding используют узкую DTO projection с pessimistic lock, без загрузки credentials и создания managed activation. Уже заблокированные snapshots Quiz и question передаются обработке таймеров и проверкам ответа; если переходов нет, они остаются актуальны под удерживаемыми row locks и не перечитываются. После изменений выполняется свежая projection из БД. Проверка answer revision также использует locked DTO; receipt replay читает только неизменяемые поля через DTO. Собственные ответы и selections читаются одним JPQL left join с ограничением по subject. SSE native query возвращает record projection без interface proxy. Это сохраняет порядок locks и время решения, исключая повторные SELECT и гидратацию entity в горячем пути.

Native `clock_timestamp()` находится в `PostgresClock` и вызывается после получения необходимых блокировок. Серверное время запрашивается до изменения managed entity, чтобы autoflush не создавал промежуточный UPDATE и повторное увеличение версии.

| Оставшийся native SQL | Причина |
|---|---|
| `PostgresClock`, activation capacity advisory lock | Актуальные серверные часы и транзакционная PostgreSQL advisory lock |
| Activation prepare/tombstone `ON CONFLICT DO NOTHING` | Атомарный stop-before-activate при конкуренции за ещё отсутствующий ID |
| Admission/cohort `ON CONFLICT`, `INSERT SELECT` | Идемпотентное пакетное добавление участников без SELECT/INSERT на каждого subject |
| Открытие вопроса через `UPDATE FROM` | Атомарная фиксация времени, roster freshness и исторического cohort basis |
| Статистика через `array_agg`, cardinality и overlap | Подсчёт точных/частичных ответов в БД без загрузки всех ответов в память |
| SSE `LATERAL ... LIMIT 1` | Единый согласованный snapshot с индексированным выбором последнего Quiz |
| Deadline `UNION ALL ... ORDER BY ... LIMIT` | Общий ограниченный sweep двух partial indexes с сохранением порядка |
| Диагностика, `pg_stat_activity` | PostgreSQL server-time aggregates и наблюдение ожидания блокировок |

В бизнес-сервисах, audit, workers и SSE нет `JdbcTemplate` и SQL. `SingletonFence` использует JDBC для сессионной advisory lock: соединение удерживается на весь срок владения и не возвращается в Hibernate/Hikari pool с активной блокировкой.

Порядок блокировок: activation → quiz → question → answer. `expectedControlVersion` и `expectedAnswerRevision` предотвращают потерю конкурентных изменений. Внешние RPC и отправка SSE не выполняются под DB locks. Read projections используют согласованный `REPEATABLE_READ`; hints и audit переходов формируются после commit. Состояние не зависит от in-memory очереди ответов.

## Обновления, ошибки и восстановление

SSE передаёт invalidation hints, а не полный snapshot и не durable event log. Клиент подписывается перед синхронизацией, получает свежую REST projection, проверяет версии и повторяет синхронизацию после reconnect. Есть heartbeat, safety GET каждые 5 секунд и polling fallback с backoff от 1 секунды. Доступ проверяется как на REST, так и на соединении и во время жизни SSE.

API возвращает безопасные ошибки `application/problem+json`, `no-store` и серверный correlation ID; точные DTO и коды находятся в [контрактах](../contracts/v1/). Ошибка авторизации закрывает privileged UI и потоки; конфликт версии требует повторного чтения; недоступность authority не превращается в разрешение. Нельзя повторять изменённую команду под прежним requestId.

Одна реплика защищена PostgreSQL advisory fence. Потеря fence останавливает работу и приводит к 503; автоматического переизбрания нет. После restart durable активации восстанавливают SDK с ограниченными retries и generation guards. STOPPED tombstone защищает stop-before-activate. Readiness отражает локальные DB/Flyway/fence/Boot, а не доступность Meet; сбой зависимости не доказывает конец звонка.

Lifecycle проверяется независимо от закрытой SDK subscription, включая собственные STOPPED активации. Только подтверждённый Meet `ENDED` задаёт retention anchor: известный `endedAt` либо первое подтверждение по часам БД. Через 24 часа удаляются runtime, ответы, receipts и credentials; room templates остаются. Неизвестный конец или outage задерживает очистку, а не разрешает удаление по возрасту.

Activation secrets хранятся AES-256-GCM с keyId, случайным nonce и AAD активации/звонка. Ключи вне PostgreSQL. Первый activationSecret сам по себе не доказывает отправителя: Quiz принимает команды только от общего ingress и сверяет адрес отправителя с адресом Manager в общей сети Docker. Ingress заменяет входящий заголовок `X-Control-Source` адресом TCP соединения. Процедуры запуска, backup/restore и ротации: [operations.md](operations.md); инфраструктура: [deployer](https://github.com/dwspurpleteam/deployer/blob/HEAD/docs/quiz-deployment.md).

## Эксплуатационные ограничения

Поддерживается одна реплика, без HA и multi-replica delivery. SSE не предоставляет replay history. Cohort ограничен подтверждёнными наблюдениями до закрытия. Production UI требует защищённый Meet context; demo доступен только в development-сборке через `?demo`.

AC-020 проверяется для одного звонка на 30 участников. Сохранённые результаты дополнительного профиля 10×30 относятся к JDBC baseline; для текущего JPA runtime этот профиль не запускался. Его оптимизация не входит в обязательный объём. Измерения и точность: [load-testing.md](load-testing.md). Границы очередей/пулов защищают ресурсы и не являются обещанием производительности на любом стенде.
