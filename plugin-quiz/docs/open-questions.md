> Acceptance clarification from user13.12.2026: AC020 is <=1s aggregate latency for ONE call with30 participants. The self-selected DEC14/Q09 ten-call profile is supplementary characterization and no longer a release gate. Original product requirements remain unchanged. No further300-user optimization is in scope.

# Решения по блокерам, технические проверки и риски

Обновление E2 / EXT-03: Meet реализует grant/verify/roster/lifecycle, scoped service key и повторно
использует существующие access checks; [результат и проверки](e2-meet-report.md). Версия roster —
durable порядок попыток наблюдения с MongoDB reservation до чтения; JSON shape сохранён.
EXT-01/02, Quiz Java adapters/control/subscriptions и private ingress acceptance остаются открытыми.
DEC не менялись. Сеть и deployed TLS не считаются проверенными. Исторический отчёт E0/E1 ниже
описывает состояние до начала EXT-03.

Пути `plugin-quiz/...`, `plugin-attendance/...` и `.github/...` отсчитываются от корня репозитория `plugins`. Записи вида `frontend-sdk/src/...` или `openvidu-meet/meet-ce/...` обозначают имя внешнего репозитория-компонента и путь внутри него; взаимное расположение репозиториев не предполагается. Сокращения `frontend/...` и `backend/...` относятся к каталогу `plugin-quiz`.

Статус: решения приняты; интеграционная база перепроверена 11.12.2026. E0 и E1 выполнены, clean GitHub Actions успешен; см. [отчёт](e0-e1-report.md). Связанные документы: [исходные требования](requirements.md), [аудит frontend/Figma](frontend-analysis.md), [архитектура](backend-architecture.md), [план](implementation-plan.md).

## 1. Как читать решения

Исходные40 требований полностью сохранены в requirements.md. Продуктовые и архитектурные блокеры выбора закрыты ответами заказчика; принятые решения перечислены в §6. Таблица Q сохраняет идентификаторы для трассировки. Технические работы и проверки в §7 ещё предстоит выполнить; это не неясности, требующие ещё одного ответа перед началом отдельной задачи реализации.

Обязательность обоих SDK **установлена заказчиком**, не является открытым вопросом: TECH-01 plugin-sdk-java и TECH-02 frontend-sdk. Открыты версия/контракт необходимых расширений и воспроизводимый способ их поставки. Реестр конкретных работ вне плагина — implementation-plan §5 EXT-01–07.

| ID | Вопрос / основание | Принятое решение | Статус / реализация |
|---|---|---|---|
| Q-01 | Авторизация пользовательских запросов | Принято: защищённая проверка контекста через Meet с переиспользованием его room-member авторизации; основной токен Meet плагину не передаётся, отдельная JWT/JWKS инфраструктура не нужна. Технический вариант — короткоживущий scoped opaque grant и проверка через Meet; Manager не меняется. | Блокер выбора подхода закрыт; контракт и реализация — E2, EXT-01/02/03. |
| Q-02 | Идентичность при новой сессии/другом устройстве | Принято: участвуют только пользователи с аккаунтом или персональной ссылкой identified guest. Повторный вход с тем же аккаунтом/персональным доступом восстанавливает прежнее участие в данном call; общий anonymous вход в Quiz не допускается. По имени/IP не объединять. | Закрыт решением заказчика; host подтверждает стабильный subject из memberId/userId. |
| Q-03 | Состав ожидаемых участников | Принято: учитываются identified speakers и moderators при открытии; поздние добавляются до close; вышедшие не вычитаются; принятые ответы сохраняются; служебные identities исключены. | Закрыт решением заказчика; cohort и Answer используют стабильный subject. |
| Q-04 | Оценивание | Принято: exact set match — CORRECT; непустое пересечение при неточном совпадении — PARTIAL без дробных баллов. Процент — exact correct / открывавшиеся вопросы с ключом, пропущенные открытые входят в знаменатель; no-key и NOT_OPENED исключены. | Закрыт решением заказчика; округление half-up до целого — техническая формализация. |
| Q-05 | Таймеры при сбое и ручном close | Принято: downtime входит в срок, сервер догоняет исходную шкалу; GLOBAL может завершить Quiz, QUESTION — пропустить истёкшие вопросы. Ручной close снимает question deadline, GLOBAL продолжается; MANUAL/CLOSED ждёт next. | Закрыт решением заказчика. |
| Q-06 | Показ ответов/результатов | Принято: AFTER_QUESTION только после общего close независимо от allowChange; AFTER_QUIZ после COMPLETED; NEVER скрывает ключ/grade/личный score обычному участнику. Continue не открывает следующий общий вопрос. Модератор может отвечать, сохраняя привилегированный доступ к ключу и статистике. | Закрыт решением заказчика; UI модератора должен поддерживать собственный ответ. |
| Q-07 | Завершение звонка/активации и выход ведущего | Принято: call/activation ended — CANCELLED с сохранением ответов; обычный FINISH — COMPLETED с итогами. При выходе ведущего таймеры продолжаются, другой moderator может управлять; MANUAL ждёт команды. | Закрыт решением заказчика; не требуется новый stop/resume API Manager. |
| Q-08 | Постоянное состояние и реплики | Принято: PostgreSQL, восстановление подтверждённого состояния/ответов после restart, одна реплика backend на первом этапе. | Закрыт решением заказчика; RAM fail-stop не является выбранным вариантом. |
| Q-09 | Нагрузка и operational limits | Принято:10 concurrent calls×30 identified participants, одна реплика, target aggregate update≤1s при healthy network/dependencies. Input:1MiB portable JSON,≤1000 questions/≤100 options, title200/question4000/option1000 chars, timer1–86400s; configurable. | Закрыт решением заказчика; достижение capacity/latency проверяется E11, не считается заранее доказанным. |
| Q-10 | Доставка control без изменения Manager | Принято: Manager оставляем без изменений. Существующий HTTPS control защищается private routing/сетевыми ACL/ingress без публичного обхода; mTLS client в Manager не добавляется. Пользовательская авторизация решается через Meet отдельно. | Закрыт на уровне архитектуры; настройки сети/ingress — EXT-05, проверка E10. |
| Q-11 | Срок жизни данных | Принято: результаты доступны в call, хранятся ещё24h после окончания для технического восстановления, затем run/answers/receipts удаляются. Шаблоны room library живут до явного удаления, не привязаны к run retention. Отдельной истории прохождений нет. | Закрыт решением заказчика; backup/cleanup tests — E9. |
| Q-12 | SDK и build baseline | Оба SDK обязательны. Java25/Boot4.1.1/Gradle9.8.1 и Java SDK1.1.0; frontend SDK — совместимая secure сборка с точными package name/build version/commit. Remote refs всех компонентов и deployment pins проверены11.12.2026, backend-architecture §2.1; не заменять их более старой default branch. | Блокера выбора нет; package access/build/gRPC compatibility — E1/E2/EXT-06. Patch upgrades по результату совместимости и отдельному review. |
| Q-13 | Библиотека между звонками | Принято: общая библиотека комнаты, только current moderators создают/редактируют/удаляют во время активного звонка. Шаблоны доступны в следующих звонках этой комнаты, хранятся до удаления. Каждый run получает независимую копию, не меняется при edit/delete template. Личной библиотеки/вне-call подготовки нет. | Закрыт решением заказчика; E3/E7/MVP обязательны. |
| Q-14 | JSON | Принято: совместимые title/questions/options/correct/rules, single/multiple choice, пустой correct=без автопроверки; schemaVersion1 optional,0-based correct. Limits Q-09. Legacy timerSeconds не вводится молча как alias rules.seconds. | Закрыт решением заказчика; defaults/field errors и roundtrip — E3. |
| Q-15 | Идентификаторы платформы/SDK | В актуальных Meet/dev и frontend-sdk/dev LaunchParams.call.id=Room.sid=backend callId, session.id=participant.identity; новый context добавляет отдельные roomId=room.name/runtimeCallId. Stable subject подтверждает Meet для account/identified guest, не display name/sessionId. | Прежний вывод о call.id=room.name исправлен аудитом11.12.2026; contract tests E2 сохраняют нынешнюю семантику и cross-device identity. |
| Q-16 | SDK activation credential recovery | Выбран AES-GCM ciphertext+nonce+keyId в PG, master key вне БД, AAD activation/call; startup resubscribe/full reconcile, rotation с доступностью старого key до перешифрования. Новый Manager endpoint и изменения его кода не требуются. | Инженерное решение в рамках принятого persisted recovery; provisioning/rotation/error tests — E2/E9/EXT-05. |

## 2. Реестр расхождений источников

| ID | Источники и противоречие | Предложенная обработка / вопрос |
|---|---|---|
| CON-01 | PDF REQ-002 допускает отсутствие ключа без проверки; Figma30:1028 считает «нет правильного ответа» ошибкой; `quiz.ts` допускаетcorrect=[] | Принято Q-14/DEC-15: validator принимает no-key; UI говорит «Без проверки». Исправить противоречащую этому error copy макета; обязательный ключ не вводить. |
| CON-02 | PDF «после вопроса»; demo `participantView` раскрывает сразу после ответа при allowChange=false; Figma feedback расположен после submit | Принято Q-06/DEC-06: раскрывать только после общего закрытия; immediate feedback после личного submit не реализовывать. FE-10. |
| CON-03 | Figma «Продолжить» участника выглядит как личный next, PDF/Moderator flow имеют общий текущий вопрос | Continue только локальный переход к ожиданию/закрытие feedback. Изменение на независимые вопросы потребует иной модели и пересмотра синхронизации. Q-06. |
| CON-04 | Figma error `timerSeconds`, demo `rules.seconds` | Нормативный формат §6 архитектуры; legacy mapping только явно. Q-14. |
| CON-05 | Figma «число вопросов не ограничено»; backend обязан защищать размер/ресурсы | Отсутствие малого UX потолка + документированные настраиваемые operational limits; границы приняты в Q-09/DEC-15. |
| CON-06 | PDF перечисляет DRAFT, demo Session только READY/RUNNING/COMPLETED | В сервере DRAFT, отдельные safe DTO; wizard несохранённый state сам по себе не durable DRAFT. |
| CON-07 | PDF UI «время истекло», demo показывает generic close; auto-next может скрыть закрытый вопрос | Persist closeReason; history feedback после авто-перехода, server countdown. Q-05. |
| CON-08 | PDF задаёт политику видимости ключа, Figma/демо при NEVER скрывают и личные итоги | Принято Q-06/DEC-06: NEVER скрывает обычному участнику key/grade/личный score; привилегированный доступ модератора сохраняется. Повторное согласование не требуется. |
| CON-09 | Figma4/5/80%, frontend выводит число без процента; PDF не задаёт denominator/partial score | Не выдавать проценты за установленную PDF формулу; Q-04. |
| CON-10 | UI backend-contract предлагает durable restart; PDF допускает fail-stop | PG recovery — выбранная проектная политика, допустимая RAM альтернатива зафиксирована. Q-08. |
| CON-11 | SDK README говорит об отсутствии activation auth, фактический PluginClient требует credentials | Использовать фактический SDK код; frontend auth и activation auth — разные контуры. |
| CON-12 | Прежний аудит ошибочно считал backend.actions неподдерживаемым Registry | Исправлено11.12.2026: schema1.1 из Registry/dev поддерживает actions. REST/SSE сохраняется по архитектурным причинам: нет browser subscription/iframe relay/replay. Java SDK получает platform events; actions для Quiz не нужны, Registry не меняется. |
| CON-13 | Прежний аудит старой ветки считал plugin launch bridge отсутствующим | Исправлено11.12.2026: Meet/dev PluginIframeWindowComponent.onMessage уже отвечает на PluginGetLaunchParams и проверяет source/current context. EXT-02 расширяет этот обработчик для secure grant; SDK source check тоже уже существует. Новая авторизация не считается готовой. |
| CON-14 | Прежний аудит фиксировал legacy call.id=room.name против backend SID | В текущей интеграционной базе расхождения нет: Meet getSid/SDK README задают call.id=Room.sid. Сохранять контракт и отдельно добавлять roomId, Q-15. Новая миграция legacy поля не нужна. |

## 3. Ограничения доступа и проверки источников

- Все40 исходных требований полностью сохранены в requirements.md вместе с формулировками, приоритетами и исходными ID. Исходный PDF не входит в репозиторий и не требуется для дальнейших этапов. Обследование Figma охватило обе страницы; начальная ссылка ведёт на страницу moderator, а не отдельный экран.
- Figma interaction API подтвердил отсутствие prototype interactions в обоих flow subtrees; фактическое поведение кликов не проверялось как интерактивный прототип. Визуальные стрелки и подписи учтены.
- Frontend SDK проверен по dev@bc56d30759459cf86d1ba6854939bb951ad22c4c; metadata0.1.0 не различает сборки. Parent-source check уже есть; getLaunchContext/grant/current roles/activation и origin-bound credential delivery ещё нет. Предлагаемые расширения отделены от реализованных возможностей.
- Совместная проверка Meet/Manager/Quiz backend в работающем окружении не выполнялась; имеется только каркас E1. Platform HTTP/streaming/нагрузка/браузерный E2E не проверены; это будущие gates плана.
- Три существующих теста frontend model покрывают только предметную модель демо. Сборка, SDK tests, browser E2E и интеграция должны подтверждаться воспроизводимыми CI gates E1/E11; состояние установленных пакетов конкретного окружения не является предпосылкой документации.
- Плагин и внешние компоненты имеют отдельные репозитории/сборки. Ссылки на файлы задаются относительно соответствующего репозитория; общее размещение исходников и специальное имя директории не требуются.

Проверка актуальности11.12.2026: remote branch heads/Java SDK release сверены через GitHub с точными исходниками и image pins deployer/main; полный реестр — [backend-architecture.md](backend-architecture.md), §2.1. Это source/configuration audit, не утверждение о версиях запущенной среды. История backend Meet (PR11/12/15) подтверждает уже существующие plugin integration изменения, поэтому DEC-17 допускает небольшое продолжение этого контура.

## 4. Основные риски и меры

| ID | Риск | Мера / проверка |
|---|---|---|
| R-01 | Нет доверенного browser context, подмена роли/identity | Обязательный Q-01 реализуется в E2, fail-closed API; security negative tests и реальный sandbox E2E |
| R-02 | Reconnect меняет identity, дублирует участника/теряет ownAnswer | Q-02 контракт host mapping + persisted subject; тесты двух вкладок/повторного входа |
| R-03 | Opaque iframe ломает modules/storage/auth/SSE | CORS дляnull только на нужных путях, bearer fetch, MessageChannel, без production storage truth; browser test через реальный NGINX |
| R-04 | Проверка Meet на каждый запрос становится bottleneck/точкой отказа | Согласованный timeout/budget, bounded concurrency, метрики, fail-closed; proxy альтернатива при измеренной проблеме. Локальный roster не заменяет auth |
| R-05 | Row lock сериализует burst большого звонка | Короткие SQL transactions, отсутствие внешних вызовов под lock; нагрузочный gate по Q-09; не добавлять Redis до измерения |
| R-06 | Потерян hint между commit и notify, browser остаётся устаревшим | SSE sync + periodic GET + visibility/reconnect resync; stateVersion. Подтверждённые ответы сохраняет PG |
| R-07 | Рестарт перескакивает просроченные вопросы, неожиданно для UX | Явная Q-05 политика/copy, history feedback и recovery test; никакого незаметного time extension |
| R-08 | Несколько реплик/overlapping rollout нарушат delivery | replicas1, PostgreSQL singleton fence, graceful stop/start, test second instance; HA вне текущего scope |
| R-09 | Потеря БД или cleanup до конца retry horizon | Backup/restore/RPO/RTO, общий retention quiz+receipts, purge batches; не обещать восстановление без backups |
| R-10 | Control endpoint позволяет поддельную activation | Q-10 private network/ACL/HTTPS ingress без правки Manager, no public bypass; invalid caller negative test |
| R-11 | Технические предположения выглядят как требования PDF | REQ только для PDF; ADR/Q/FE/CON — отдельные пространства ID; traceability и согласование E0 |
| R-12 | SDK disconnect/retry exhaustion/нет replay | SDK adapter+bounded supervisor, onConnected и periodic full roster reconcile, explicit sdk_status, SDK не источник user permissions |
| R-13 | Потерян encryption key для activation credentials | KeyId/rotation/backup отдельно от PG, диагностируемый blocked SDK recovery, отсутствие secrets в логах; Q-16 |
| R-14 | Старые default branches или одинаковая SDK metadata version скрывают различия с интеграционной базой; deployment может отличаться от исходников | Точные refs/commit/image/package pins §2.1 архитектуры, повторная сверка E0/E1 и actual image contract test E2/E10. Непоглощённые feature/native-image patches не считаются частью baseline. |

## 5. Итог самопроверки проекта документации

Проверены:40 исходных REQ и40 связанных AC; обе роли и9 UC; состояния DRAFT/READY/RUNNING/COMPLETED/условный CANCELLED; три timer modes с auto-next; редактирование/дубликаты/граница дедлайна; safe projections и trusted membership; concurrent calls/reconnect/restart; frontend/Figma contracts; storage alternatives; single-instance restriction; тестирование, миграции, cleanup, deployment. Поэтапное покрытие приведено в traceability таблице implementation-plan. Рецензия уточнила feedbackHistory с текстами/вариантами для reconnect, partial authoring DTO, immutable control binding, late admission и монотонный roster. Дополнительно participant не получает global stateVersion/чужие answer hints: per-view version исключает косвенный подсчёт чужих отправок по версии.

Блокеры выбора для начала реализации закрыты; E0 и E1 выполнены, CI успешен (e0-e1-report.md). Все Q-01–Q-16 имеют принятый вариант или определённую техническую формализацию. Gates плана проверяют их реализацию, повторное продуктовое согласование не требуется. Наличие документации не является разрешением начать реализацию в рамках этой задачи.

Дополнительно проверены TECH-01/TECH-02: обязательные SDK dependencies, планируемые production вызовы SDK, callbacks/recovery/credential lifecycle, frontend secure protocol и явный реестр EXT. Q-15/Q-16 реализуются и проверяются в E2/E9. Проверки в развёрнутой среде выполняются по согласованному тестовому сценарию; адреса звонков и credentials не включаются в документацию.

## 6. Решения, принятые при согласовании блокеров

Эти решения приняты заказчиком и не требуют повторного подтверждения. Первоначальные варианты Q с теми же номерами заменены ими; исходные40 требований и критерии AC не переписываются.

| Решение | Содержание |
|---|---|
| DEC-01 | Объём реализации включает необходимые изменения внешних компонентов; отдельное ограничение — Plugin Manager оставляется без изменений. |
| DEC-02 | PostgreSQL, восстановление после restart, одна реплика backend на первом этапе. |
| DEC-03 | Только account/identified guest по персональной ссылке; тот же подтверждённый доступ на другом устройстве восстанавливает участие. Общий анонимный вход не участвует в Quiz. |
| DEC-04 | Cohort включает moderators и speakers, пополняется до close, не уменьшается при выходе; принятые ответы сохраняются. |
| DEC-05 | Модератор может отвечать и сохраняет доступ к ключам и статистике. |
| DEC-06 | AFTER_QUESTION после общего close, AFTER_QUIZ после завершения, NEVER скрывает обычному участнику также grade/score; Continue не управляет общим ходом. |
| DEC-07 | Exact совпадение — CORRECT, неточное с пересечением — PARTIAL без дробных баллов; denominator личного процента — открывавшиеся graded вопросы, включая пропущенные. |
| DEC-08 | Абсолютные дедлайны с catch-up после downtime; ручной close снимает только question deadline. |
| DEC-09 | Call/activation end отменяет игру; moderator FINISH завершает с итогами; уход одного moderator не останавливает таймеры. |
| DEC-10 | Защищённая авторизация через Meet с переиспользованием текущих проверок; основной room-member token не выдаётся плагину. Manager не дорабатывается; control закрывается сетью/ingress. |
| DEC-11 | Библиотека сохранённых викторин между звонками обязательна; её scope и lifecycle приняты: общая room library, только active call, templates до удаления. |
| DEC-12 | Истории прохождений после звонка нет; run/answers/receipts хранятся24h после конца call для технического восстановления. |
| DEC-13 | Templates общей комнаты хранятся до явного удаления; любой run получает независимый snapshot и не меняется при edit/delete template. |
| DEC-14 | Стартовый нагрузочный gate —10 calls×30 participants, target≤1s в исправной среде. |
| DEC-15 | Совместимый JSON, single/multiple, optional key и limits1MiB/1000/100/200-4000-1000/1–86400s приняты. |
| DEC-16 | Техническая реализация auth: existing Meet проверки→scoped opaque grant→service verify; quiz не получает LiveKit secret/основной room-member token, Manager неизменён. |
| DEC-17 | OpenVidu/LiveKit core не дорабатываются. Небольшие изменения backend openvidu-meet допустимы в уже изменявшемся контуре plugin integration; история PR11/12/15 подтверждена. EXT-03 ограничен launch-context/verify/roster с существующей авторизацией; activate/deactivate переиспользуются. |
| DEC-18 | Реализация опирается на актуальные интеграционные исходники всех компонентов, проверенные remote refs и deployment pins; исходная база зафиксирована11.12.2026 в backend-architecture §2.1. Перед реализацией проверка повторяется; готовые SDK source checks, launch params, Registry actions и Manager stop не разрабатываются повторно. |

Предыдущая задача закрыла вопросы и синхронизировала документацию. В текущей задаче разрешены только E0–E1. Новых продуктовых вопросов нет; практические проверки перечислены ниже и в отчёте E0/E1.

## 7. Что остаётся сделать, но не является блокером выбора

- Реализовать EXT-01/02/03 как расширение существующих SDK/Meet launch механизмов: getLaunchContext/opaque grant/hash+TTL/verify/full roster, account/identified guest eligibility и стабильный subject. Backend Meet diff ограничен plugin integration и tests по DEC-17; room-member auth/revocation/current role переиспользуется. OpenVidu/LiveKit core не меняется.
- E1/EXT-06: получить/закрепить реальные SDK artifacts, проверить build/gRPC compatibility. Это проверяемая техническая зависимость поставки, не неопределённое требование.
- EXT-05: private control network/ACL/HTTPS ingress без изменения Manager, service credentials quiz→Meet, StreamAPI connectivity и PG role/backup/encryption key provisioning.
- E3/E7: реализовать общую библиотеку комнаты и moderator AnswerForm; E9 — независимую очистку run24h без удаления шаблонов.
- E2/E9: принять уже существующий Manager deactivate payload без requestId; проверить stop-before-activate/startup/recovery, STOPPED tombstone и отсутствие возрождения activation. E11: доказать нагрузку10×30/target latency, concurrency/recovery/privacy/identified reconnect и отсутствие code diff Manager.

Предложенные альтернативы в сравнительных разделах — обоснование выбора, а не вновь открытые вопросы. При изменении требований заказчиком обновляется соответствующий DEC и связанные документы. Настоящее согласование не запускает кодирование: реализация остаётся отдельной задачей.

## 8. Передача реализации новой сессии

Точка входа, порядок чтения, приоритет согласованных решений и правила фиксации прогресса — [implementation-plan.md](implementation-plan.md), §0. Проверка передачи подтвердила наличие всех принятых DEC-01–DEC-18, исходных40 REQ/AC, обязательных SDK, внешнего scope EXT-01–07 и технических gates. Дополнительно перенесены proto revision SDK и наблюдение о существующих proxy routes в backend-architecture §12.1/§10. Совместный E2E и нагрузка по-прежнему не выполнены; их нельзя считать результатом проектирования.

## 9. Уточнения E0/E1 и передача — 11.12.2026

Q/DEC не пересогласовывались. Q-03 реализуем только по подтверждённому observation/admission до close, без historical backfill; Q-05 recovery использует last-known persisted roster для пропущенных интервалов. Q-10 требует именно Manager-exclusive network identity/ACL, а не доверия всей внутренней сети. Q-11 уточнён independent lifecycle poll для STOPPED activations и end confirmation timestamp при отсутствии истории. Полные контракты/негативные сценарии — [host-integration.md](../contracts/v1/host-integration.md). Q-09/R-04 дополнены [load-test-plan.md](load-test-plan.md), без смены auth и cache.

E1 environment blockers сняты: Docker/Node child processes доступны; SDK загружен из GitHub Packages в пустой Gradle cache с credentials из приватного user Gradle home. Clean check bootJar, PostgreSQL runtime/fence/readiness, app role, packaging и воспроизводимый SHA256 прошли. Production stubs и пропуск тестов не применялись. Удалённый [clean CI](https://github.com/dwspurpleteam/plugins/actions/runs/48665597286) успешен; подробности в [отчёте](e0-e1-report.md). Secure SDK и интеграция платформы остаются E2; E2–E11 не начаты.
