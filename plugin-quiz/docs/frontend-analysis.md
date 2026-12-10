# Анализ фронтенда плагина викторин

Пути `plugin-quiz/...`, `plugin-attendance/...` и `.github/...` отсчитываются от корня репозитория `plugins`. Записи вида `frontend-sdk/src/...` или `openvidu-meet/meet-ce/...` обозначают имя внешнего репозитория-компонента и путь внутри него; взаимное расположение репозиториев не предполагается. Сокращения `frontend/...` и `backend/...` относятся к каталогу `plugin-quiz`.

Статус: аудит ниже сохранён как исходная база; в E1 11.12.2026 исправлена поставка SDK, см. §14. Интеграционная база перепроверена. Документ описывает файлы репозитория и поведение приложения, не предполагая конкретное окружение разработки.

Уточнение заказчика: frontend обязательно использует frontend-sdk (TECH-02), backend — plugin-sdk-java (TECH-01). Production интеграция требует расширения frontend SDK/host contract; обязательность SDK сохраняется.

## 1. Источники и пределы проверки

Изучены все исходные файлы `plugin-quiz/frontend`, его `README.md`, `backend-contract.md`, пример JSON, тесты, `package.json`, lockfile и конфигурация сборки. Для сравнения изучены клиент API и восстановление состояния `plugin-attendance/frontend`, окно плагина и сервис событий Meet. Требования из PDF формализованы отдельно в [requirements.md](requirements.md); нормативное предложение серверных контрактов находится в [backend-architecture.md](backend-architecture.md). Существующий `../backend-contract.md` прямо называет себя предложением для согласования: его требования нельзя приписывать PDF.

Figma изучена через подключённый MCP в рамках общего анализа: страницы `10:2` (участник) и `19:115` (модератор), включая импорт, ручное создание, экспорт, ошибки и результаты. Результаты этого обследования включены в §11. Прототипных interactions не обнаружено; связи описаны стрелками и подписями. Из этого нельзя заключать о наличии рабочих prototype transitions.

Ниже слово «реализовано» означает работоспособный локальный демонстрационный код; готовность к совместной викторине в звонке оценивается отдельно.

Проверенная база: Quiz UI — `plugins/feat/quiz-frontend@dade5f49abd4f950b390c30f24f50ff6baa379ef`; frontend SDK — `dev@bc56d30759459cf86d1ba6854939bb951ad22c4c`; Meet — `dev@bd8ec280bca5ba5057fad1d8ec77a347a783e7f2`; attendance/CI — `plugins/main@8c6a86c7decece64778d5187e125b12b69b4e1b8`. Remote heads проверены через GitHub 11.12.2026; полный реестр и deployment pins — [backend-architecture.md](backend-architecture.md), §2.1. Код Quiz UI ещё не находится в main; соответствие этих исходников реально развёрнутой версии устанавливается отдельной проверкой стенда.

## 2. Стек и сборка

| Файл | Фактическое состояние |
| --- | --- |
| `plugin-quiz/frontend/package.json` | React/React DOM `^19.1.0`, TypeScript `~5.9.3`, Vite `^7.0.0`; команды `dev`, `build`, `preview`, `test` |
| `frontend/package-lock.json` | Зафиксированы React/React DOM `19.3.1`, TypeScript `5.9.3`, Vite `7.3.8`; способ подключения SDK требует замены на воспроизводимую поставку |
| `frontend/tsconfig.json` | Strict TypeScript; ES2022, React JSX, bundler module resolution, `noEmit`; без Redux, Router или клиентской библиотеки запросов |
| `frontend/vite.config.ts` | `base: './'`; alias SDK указывает на исходники внешнего пакета вместо его публичного entry point; proxy API отсутствует |
| `frontend/index.html` | Русский язык страницы, viewport, точка входа `/src/main.tsx` |
| `frontend/src/styles.css` | Самостоятельная компактная UI-система, светлая/тёмная тема через `prefers-color-scheme`, формы и состояния выбора, focus, адаптация окна iframe |

SDK подключён через файловую npm-зависимость и aliases в TypeScript/Vite, зависящие от размещения внешнего каталога. Такая поставка не является переносимым контрактом сборки. В E1/EXT-06 требуется закреплённый опубликованный пакет либо отдельный CI шаг сборки SDK из точного commit с установкой полученного artifact, без требования общей родительской директории. Исследован frontend-sdk из baseline выше (package metadata0.1.0): `src/{sdk,bridge,types,messages,validation,index}.ts`, README/tests/package/build script. SDK build требует `--sdk-version`, publish также `--package-name`. Dev workflow публикует пакет с именем, включающим ветку и SDK version, и build version; в lockfile закреплять точные имя/версию/artifact и source commit, одного номера0.1.0 недостаточно. Новое secure API выпускается по EXT-01. Сборка, DOM и браузерная интеграция должны быть проверены соответствующими gates плана; их готовность здесь не заявляется.

Существующие три теста модели находятся в `frontend/test/quiz.test.mjs` и проверяют `quiz.ts`. Они не покрывают DOM, postMessage, сборку, многопользовательскую работу или сервер. Воспроизводимая проверка выполняется командой `npm test` из `plugin-quiz/frontend` на закреплённой версии Node.js; результаты CI входят в gates E1/E11.

## 3. Структура и ответственность

| Файл/компонент | Ответственность и зависимости |
| --- | --- |
| `frontend/src/main.tsx` — `BrowserDemo` | Внешний демонстрационный хост, два iframe, переключатель роли, синтетический `LaunchParams`, ответ на `PluginGetLaunchParams` от собственных iframe |
| `main.tsx` — `Embedded` | `init().getLaunchParams()`, ожидание/ошибка/повтор контекста, `sdk.destroy()` при очистке |
| `main.tsx` — `SessionScreen` | Выбор демонстрационного moderator/participant, соединение UI с `useDemoSession` |
| `frontend/src/Setup.tsx` — `Setup` | Локальный wizard `home → import` либо `basics → questions → rules`; импорт файла/drag-and-drop/примера, создание вопросов и выбор правил |
| `frontend/src/Moderator.tsx` — `Moderator`, `Stats` | READY, текущий вопрос и агрегаты, закрытие/следующий/завершение, итоговая сводка, экспорт JSON через Blob |
| `frontend/src/Participant.tsx` — `Participant`, `AnswerForm` | Ожидание, уведомление о старте, форма single/multiple choice, подтверждённый ответ, блокировка, предыдущий вопрос и личные итоги |
| `Participant.tsx` — `participantView` | Локальная проекция полного `Session` для UI участника; в production эта фильтрация должна происходить на сервере |
| `frontend/src/components.tsx` — `Panel`, `Actions`, `RulesForm` | Общий каркас, индикатор времени, кнопки, выбор таймера/раскрытия/изменения ответа |
| `frontend/src/quiz.ts` | TypeScript-модель, defaults, parser/validator JSON, FSM и локальная оценка ответа |
| `frontend/src/session.ts` — `useDemoSession` | Чтение/запись sessionStorage, команды, событие storage и локальный таймер |
| `frontend/public/web-platforms.json` | Демонстрационная викторина из двух вопросов; это статический пример, не API |
| `frontend/test/quiz.test.mjs` | Три проверки дедлайна, повторов/изменений/закрытия и ошибочного импорта |

Маршрутизации страниц нет: всё определяется локальным состоянием компонентов и викторины. Серверный API-клиент, аутентификационный адаптер, подписка на события, websocket/SSE-клиент и обработка версий отсутствуют. Единственный `fetch` загружает статический `./web-platforms.json`.

## 4. Модель данных и локальные правила

### 4.1. Авторский документ

`quiz.ts` экспортирует:

```ts
interface Question {
  text: string;
  multiple: boolean;
  options: string[];
  correct: number[];
}
interface Rules {
  mode: 'manual' | 'total' | 'question';
  seconds: number;
  allowChange: boolean;
  reveal: 'question' | 'final' | 'never';
}
interface Quiz {
  title: string;
  questions: Question[];
  rules: Rules;
}
```

Индексы в `correct` начинаются с нуля; идентификаторов викторины, вопроса и варианта нет. Массив `correct: []` означает вопрос без автоматической проверки. Defaults: ручное управление, 60 секунд, изменение разрешено, раскрытие в финале. `parseQuiz`:

- требует непустое название и хотя бы один вопрос;
- требует непустой текст вопроса, `multiple: boolean`, минимум два непустых варианта;
- проверяет целочисленные индексы правильных вариантов, их диапазон и уникальность; для одиночного выбора допускает максимум один правильный вариант;
- допускает отсутствие `correct` и `rules`, подставляя значения;
- проверяет enum правил, boolean `allowChange`, целые безопасные секунды в диапазоне 1–86400;
- обрезает пробелы в названии/вопросах/вариантах, игнорирует неизвестные поля;
- не ограничивает размер файла, число вопросов/вариантов, длины строк и повторяющиеся тексты вариантов.

Это факты frontend, а не утверждённые лимиты backend. Серверу нужна независимая валидация с согласованными ограничениями и версией JSON-формата. Стабильные серверные IDs обязательны для команд, а индексный формат можно оставить для переносимого импорта/экспорта с явным преобразованием.

### 4.2. Демонстрационное состояние

```ts
interface Session {
  quiz: Quiz;
  phase: 'READY' | 'RUNNING' | 'COMPLETED';
  index: number;
  open: boolean;
  deadline: number | null;
  answers: (number[] | null)[];
}
```

`answers` содержит один ответ на вопрос для **единственного демонстрационного участника**. Ни пользователей, ни активаций, ни списка участия, ни истории операций модель не содержит. Ключ sessionStorage: `JSON.stringify(['plugin-quiz-v1', context.call.id, context.session.id])`. Это не серверная сессия или источник прав.

`Command` — `start`, `close`, `next`, `finish`, `tick` либо `answer { index, selection }`. Команды синхронные и не возвращают причину отказа. Недопустимая команда просто сохраняет прежний объект.

| Режим | Текущее локальное поведение |
| --- | --- |
| `manual` | Нет дедлайна; ведущий закрывает вопрос, затем открывает следующий либо завершает |
| `total` | Общий дедлайн с момента старта; ручное закрытие/переключение его не изменяет; дедлайн завершает викторину |
| `question` | Один и тот же `seconds` для каждого вопроса; дедлайн автоматически открывает следующий, после последнего завершает; задержка вкладки может пропустить несколько вопросов |

Дедлайн проверяется перед обработкой команды. Ответ на границе `now >= deadline` не принимается. `close` замораживает ответ; `next` допускается после закрытия. При `allowChange=false` первый принятый ответ блокирует дальнейшие изменения. Повторные выбранные индексы нормализуются через Set и сортировку. Пустая выборка/невалидный индекс/множественная выборка для single choice отклоняются.

`grade` возвращает `Без проверки`, `Без ответа`, `Правильно`, `Частично` или `Неверно`. Полное совпадение множества — правильно, любое неполное пересечение — частично. Числовых баллов, весов, штрафов, рейтинга или ограничений времени для оценки нет. Exact/partial правила приняты заказчиком (DEC-07); реализация должна считать их на сервере. Баллы/веса/рейтинг не добавляются.

### 4.3. Представление участника

`participantView` возвращает title, phase, index/total, deadline, open, text/options/multiple, accepted, allowChange, разрешённые correct, previous и results. `View` — локальный `ReturnType<typeof participantView>`, а не независимый серверный DTO.

Особенности текущего кода:

- `reveal='question'` показывает ключ после закрытия либо сразу после ответа, если изменение запрещено;
- при `allowChange=true` ключ скрыт до закрытия, чтобы участник не исправлял ответ по нему;
- `reveal='final'` раскрывает ключи только в COMPLETED; `never` скрывает даже личные итоговые оценки;
- previous содержит только непосредственно предыдущий вопрос; future questions UI не рисует, но полный ключ всё равно находится в sessionStorage;
- `AnswerForm` использует локальную selection; она не синхронизируется с новым `v.accepted`, пока форма остаётся unlocked; интеграции потребуется учитывать подтверждения из другой вкладки/повторного подключения;
- экран «Викторина началась» управляется только локальным `entered`; отдельной серверной команды присоединения сейчас нет.

## 5. Готовность пользовательских действий

| Возможность | Текущее состояние | Что требуется для production |
| --- | --- | --- |
| Выбрать создание/импорт | Реализовано | Получить право ведущего и контекст активации |
| Импорт JSON/drag-and-drop/пример | Реализовано локально | Серверная повторная валидация, ограничения размера, понятные field errors |
| Ввести название, single/multiple вопросы, варианты и ключ | Реализовано локально | Авторский DTO и сохранение; определить политику черновиков |
| Изменить/удалить ранее добавленный вопрос, менять порядок | Отсутствует | Реализовать только в объёме подтверждённых требований; не обещать полноценный редактор |
| Выбрать правила | Реализовано локально | Серверная политика и совместимый JSON |
| Сохранить | Только sessionStorage → READY | Долговечное подтверждённое сохранение и snapshot версии |
| Экспорт JSON | Реализован из READY в браузере | Доступ ведущего и экспорт подтверждённой серверной редакции; сохранить downloads permission |
| Запустить/закрыть/следующий/завершить | Локальная FSM | Авторизованные команды, race handling, idempotency, подтверждение/отказ |
| Показать старт участнику | Реализовано локально | Реальные события/инвалидация snapshot при запуске |
| Выбрать/подтвердить/изменить ответ | Один общий слот | Независимые ответы всех участников, pending/error/retry с тем же request ID |
| Счётчики и распределения | Захардкожен знаменатель `1` в `Stats` | Серверные агрегаты и определение когорты участников |
| Правильные/частичные ответы | Локальная функция | Серверная оценка и разрешённые проекции без преждевременной утечки ключа |
| Финальная сводка и личный итог | Локально | Durable результаты, разделение прав и политика раскрытия |
| «К панели» | `reset()` удаляет snapshot | Новая викторина должна получать новый ID; завершённые результаты не удалять этим действием |
| Перезагрузка той же вкладки | Восстанавливает демо snapshot | Серверный bootstrap, свой ответ, время, роль и текущая версия |
| Разные браузеры/устройства/одновременные викторины | Не реализовано | Изоляция сервером, фильтрация событий, реальные многопользовательские тесты |
| Ошибки контекста SDK | Есть общий экран и retry | Ошибки auth, отсутствующая активация, остановка плагина, перезапуск, невалидные данные |
| Сетевая ошибка ответа/управления | Отсутствует | Состояние неизвестного исхода, безопасный retry, восстановление snapshot |

## 6. Фактическая совместимость с Meet и SDK

В `main.tsx` верхняя страница становится `BrowserDemo`, а любая вложенная — `Embedded`. Демо проверяет `event.origin === location.origin` и `event.source` по собственным iframe; оба получают один `demoContext`. Роль определяется только атрибутом родительского iframe `data-demo-role`. При обычном встраивании модератор не распознаётся; роль по умолчанию participant. Этот механизм нельзя использовать как авторизацию.

Критические различия с настоящим хостом:

1. `openvidu-meet/meet-ce/frontend/projects/shared-meet-components/src/lib/domains/meeting/components/plugin-iframe-window/plugin-iframe-window.component.ts` принимает только абсолютный HTTPS URL без userinfo и создаёт `sandbox="allow-scripts allow-downloads"`, `referrerpolicy="no-referrer"`; разрешения камеры/микрофона/захвата/геолокации закрыты.
2. Без `allow-same-origin` iframe имеет opaque origin. Доступ `sessionStorage` может завершиться `SecurityError`; origin браузерных запросов — `null`. Даже запросы к URL плагина требуют корректной CORS-политики. Это нельзя исправлять доверием к одному заголовку Origin.
3. В актуальном Meet/dev обработчик `PluginIframeWindowComponent.onMessage` уже поддерживает `PluginGetLaunchParams`/Result/Error и проверяет конкретный iframe/current context. Это переиспользуемый UI bootstrap; для Quiz backend требуется расширение новым проверяемым grant, activation и permissions, а не повторная разработка legacy bridge.
4. `.../domains/meeting/services/plugin-events.service.ts` принимает серверные LiveKit data packets topic `plugin.event.v1`: `{activationId, callId, name, data: string}`, не более 15 KiB; пакеты с заполненным remote participant отвергаются. Он публикует RxJS stream внутри Meet, но не пересылает события в iframe плагина.
5. `.../domains/meeting/services/plugin-activation.service.ts` получает активации через внутренний API Meet с room member token и открывает окна только для ACTIVE. Эти привилегии не передаются автоматически в iframe.

Следствие: отдельный этап интеграции платформы должен дать iframe проверяемый launch/auth контекст и выбранный путь доставки обновлений. Нельзя считать разработку одного Spring API достаточной для работающего плагина. Существующий sandbox сохраняется как ограничение проектирования; снятие изоляции требует отдельного обоснования.

SDK user.id, session.id и call.id — идентификаторы для интерфейса. Сервер подтверждает личность через Meet opaque grant verify, принадлежность звонку/активации и право ведущего; `demoContext`, URL query и DOM-атрибуты не являются доказательством.

Возможности frontend-sdk из проверенного commit (package metadata0.1.0):

- `PluginSdk` имеет только `getLaunchParams()`/`destroy()`, `init` задаёт timeout/test window. Методов HTTP, real-time events, auth grant и role/activation нет.
- `bridge.ts` сопоставляет requestId и timeout и **уже проверяет** `event.source === window.parent`; origin не проверяется, legacy targetOrigin=`*`. Source check сохраняется при расширении; для передачи credential добавляются origin/nonce/MessagePort и activation binding.
- `validation.ts` проверяет shape и возвращает только call/user/session. Дополнительный token, помещённый host в старый reply, не попадёт в результат getLaunchParams.
- Актуальный README определяет `call.id=Room.sid`, `session.id=participant.identity`; семантика совпадает с backend/Java SDK callId. RoomId=room.name передаётся отдельно новым context. Session identity может повторяться при reconnect и не является устойчивым доказательством личности.

В актуальном Meet `PluginIframeWindowComponent.onMessage` уже отвечает на `PluginGetLaunchParams`: проверяет `event.source` конкретного iframe, requestId, текущую комнату/участника/token claims, получает SID через `room.getSid()` и возвращает call/user/session. Этот host bridge переиспользуется; его данные нужны UI, но не удостоверяют запрос перед Quiz backend. В ответе пока нет activation/grant/current permissions.

Планируемое расширение **этого же SDK**: новый предлагаемый versioned `getLaunchContext()` с `{launchParams,activationId,roomId,runtimeCallId,subjectId,permissions,apiBaseUrl,accessToken,expiresAt}`, secure source/origin/nonce/MessagePort и cleanup; повторный вызов для refresh. Он ещё не реализован. `Embedded` сохраняет getLaunchParams для UI, получает grant новым методом и вызывает destroy при unmount. Без поддержки host secure protocol — явная ошибка, не прямой обход SDK/query role. REST/SSE для Quiz реализуются отдельным API client, потому что текущий frontend SDK не заявляет универсальный business transport. Подробности и файлы: architecture §12, plan §5 EXT-01/02/03.

## 7. Что можно переиспользовать

- `Panel`, `Actions`, `RulesForm`, основные формы Setup/Participant/Moderator и CSS можно сохранить с изменением props и сетевых состояний.
- `parseQuiz` полезен для быстрого UX-feedback; сервер независимо проверяет ограничения. При расхождениях требуется единая схема и contract fixtures.
- Модель переходов и три unit tests полезны как источник сценариев, но `Session`, `transition`, `grade` и sessionStorage не должны управлять production-истиной.
- `plugin-attendance/frontend/src/api.ts`: относительные URL, AbortSignal, таймаут на чтение ответа, `cache:'no-store'`, извлечение ProblemDetail. Можно повторить небольшой приём, без общего framework ради двух плагинов.
- `plugin-attendance/frontend/src/useSnapshot.ts`: backoff, остановка фонового polling при hidden, отмена запросов и clock offset по serverTime; `useNow.ts` — независимый UI-clock. Это полезно для резервной ресинхронизации и таймера.
- `plugin-attendance/frontend/src/context.ts` и `App.tsx` демонстрируют временный query-context и дополнение session.id через SDK. Это **не** готовая схема безопасной идентификации; participantId из URL не переносить в quiz как authority.
- UI экспорта через Blob совместим с `allow-downloads`; специфические отчёты attendance и архив не нужны без требований викторины.

## 8. Потребности серверного контракта

Здесь зафиксирована семантика, которую требуют компоненты. Точные транзакции, DTO и события определены в [backend-architecture.md](backend-architecture.md), §6; этот раздел не вводит параллельный API. Проектный выбор — Spring MVC REST и SSE через fetch с Authorization, с новым серверным auth-контекстом; native EventSource с токеном в query не предлагается. Эти возможности предстоит реализовать: в текущем frontend их нет.

Пути сервиса используют префикс `/api/v1`; далее A=`/activations/{activationId}`, Q=`A/quizzes/{quizId}`, L=`A/library/templates`. Браузер вычисляет проверенную базу из launch context/`import.meta.env.BASE_URL`, например `/apps/plugin-quiz/api/v1`; `location.origin` opaque iframe для этого непригоден.

| Операция UI | Окончательный метод/путь | Особенность |
| --- | --- | --- |
| Bootstrap/resync | `GET A/state` | Role-filtered snapshot; query `quizId` для оставленного экрана предыдущей игры |
| Подписка | `GET A/events` | SSE только hints; после уведомления получать snapshot |
| Проверить импорт | `POST A/quiz/validate` | Singular `quiz` только для validator; `{definition}`; semantic errors дают `200 valid=false` с errors/warnings |
| Создать/сохранить | `POST A/quizzes` | `{requestId,format?,definition?,templateId?,expectedTemplateVersion?,saveAs:'DRAFT'|'READY'}`; format=import-v1/authoring-v1, DRAFT только authoring; IDs/версии выдаёт сервер |
| Восстановить редактор | `GET Q/definition` | Только moderator, полное определение с question/option UUID |
| Заменить определение | `PUT Q/definition` | DRAFT/READY; `requestId`, `expectedControlVersion`, definition |
| Подготовить | `POST Q/ready` | Полная проверка DRAFT, `requestId` и `expectedControlVersion` |
| Экспорт | `GET Q/export` | READY/RUNNING/COMPLETED; DRAFT запрещён; не меняет state/version |
| Управление | `POST A/commands` | START/CLOSE_QUESTION/NEXT_QUESTION/FINISH; quizId, questionId по необходимости и expectedControlVersion |
| Ответ | `POST A/answers` | quizId/questionId/optionIds/requestId/expectedAnswerRevision; первый revision=0 |
| Итоги | `GET Q/results` | Terminal quiz; role-filtered, query questionId для detail; до завершения 409 |

Moderator `stateVersion` отражает любые изменения проекции, `controlVersion` — редактирование и управление/дедлайны, `ownAnswer.revision` — только собственный ответ. Participant вместо global stateVersion получает `viewVersion={controlVersion,answerRevision}` текущего questionId; пара сравнивается лексикографически. Это не позволяет считать чужие отправки по глобальной версии. Одновременные чужие ответы не делают команду ведущего устаревшей. Версии сравниваются в пределах `quizId`; при новом quizId очищаются старые selection и версия. ACK применяется только к его questionId; смена role/scopes/context сбрасывает generation/projection. serverTime/expiry обновляются даже при равной business version. При 409 по expectedAnswerRevision нельзя автоматически подставить новую revision и повторить старое намерение: сначала GET state и показать подтверждённое состояние.

Форматы редактора и переносимого файла различаются: `ImportDefinitionInput` сохраняет string options и 0-based correct; `AuthoringDefinitionInput` содержит question/option objects с серверными IDs и допускает неполные поля только в DRAFT. GET/PUT definition используют authoring shape; create явно указывает format, validate/export работают с переносимым форматом. На create supplied IDs запрещены, на PUT сохраняются только IDs этого определения, отсутствующие ID создаются сервером. Это необходимо для восстановления wizard без подмены вопроса индексом.

| Потребитель/действие | Запрос | Минимально необходимый ответ/состояние |
| --- | --- | --- |
| `Embedded`/`SessionScreen`, bootstrap | frontend-sdk getLaunchParams и предлагаемый getLaunchContext() | UI context + проверяемый launch grant, runtimeCallId/roomId/activation/subject/permissions; затем HTTP snapshot/serverTime. Эти новые поля/метод отсутствуют в0.1.0 |
| `Setup`, сохранить | Валидируемый Quiz import document, request ID, saveAs; activation binding из доверенного контекста | Назначенные quiz ID и версии DRAFT/READY; полную редакцию/question/option IDs получать через GET definition |
| `Moderator`, экспорт | Quiz ID | Версионированный переносимый JSON с правилами и ключом; только ведущему |
| `Moderator`, управление | Quiz/question ID, command, expected control version, request ID | Подтверждение с актуальной версией; при конфликте код и snapshot/resync instruction |
| `Participant`, snapshot | Quiz/activation binding и подтверждённый principal | Текущий вопрос с UUID/options, state/deadline/closeReason, ownAnswer и revision, allowChange, feedbackHistory закрытых ранее открытых вопросов; без будущих ключей/чужих ответов |
| `AnswerForm`, ответ | Quiz/question ID, option IDs, request ID и expectedAnswerRevision (0 для первого) | acceptedOptionIds, answerRevision, acceptedAt, viewVersion; воспроизводимый прежний receipt для идемпотентного retry |
| `Stats`, realtime | SSE hint → GET state | Ответившие/ожидающие, знаменатель когорты, counts по вариантам, показатели проверки только ведущему; SSE не несёт самих counts |
| `Participant`, итоги | Snapshot/results при завершении | Свои выбранные варианты, разрешённые оценки/ключи и итог; `never` соблюдается на сервере |
| `Moderator`, сводка | Результаты завершённой викторины | Агрегаты по всем вопросам, финальный размер когорты, completion reason |
| Все экраны, reconnect | Текущие IDs и последняя известная версия | Полный свежий snapshot и serverTime; потерянные уведомления не теряют подтверждённые ответы |

Для errors нужны машинный code, человеческий detail, request/correlation ID, currentControlVersion при допустимости раскрытия и ошибки полей импорта. UI должен различать 401/403, отсутствующую/остановленную активацию, stale question/version, закрытый вопрос/дедлайн, запрещённое изменение, повтор request ID с иным содержимым, невалидный JSON и превышение лимитов, недоступность сервера. Ошибки никогда не превращаются в локально «принятый» ответ. Ошибка semantic validate — штатное `valid=false`, а не сбой HTTP; сохранение READY с невалидным определением возвращает 422.

После подтверждённого host окончания call/activation безопасный410 сообщает причину прекращения без сохранённых результатов; после revoke участника —403, при недоступном host —503. Доступ к истории после окончания звонка требует отдельного ACL и сейчас не предполагается. CANCELLED не раскрывает новые ключи вопросов, закрытых именно отменой.

Участник не передаёт `userId`, оценку, correct или авторитетное время ответа. Таймер отображается по serverTime/deadline с компенсацией clock offset; истечение локального отсчёта само не меняет серверное состояние.

SSE события `sync.required`, `state.changed`, `activation.ended`, `heartbeat`, `access.revoked` не содержат correct, selections, персональных результатов или агрегатов. Moderator получает все invalidations своей activation, participant — общие control transitions и только собственные answer changes, без глобальной версии/общего event counter. UI объединяет burst hints в GET, отбрасывает старые snapshot responses по quizId/stateVersion для M либо viewVersion для P и generation запроса. Подключение регистрируется перед initial sync; после reconnect всегда GET, без предположения о business replay по Last-Event-ID. Контрольный GET каждые 5 с/при visibilitychange, при обрыве SSE — fallback polling раз в 1 с с backoff при ошибках. Это проектное поведение, не существующий hook.

Политики проверки/раскрытия по архитектурному предложению:

- `manual/total/question` импортного JSON преобразуются в `MANUAL/GLOBAL/QUESTION`, `question/final/never` — в `AFTER_QUESTION/AFTER_QUIZ/NEVER`.
- Ключ обычному participant при AFTER_QUESTION доступен только **после общего закрытия вопроса**, независимо от allowChange; moderator сохраняет привилегированный доступ. Ранний локальный reveal при allowChange=false должен быть удалён из production path.
- `currentQuestion.closeReason` позволяет отличить ручное закрытие и истечение времени. `feedbackHistory` содержит закрытые ранее открытые вопросы: `{questionId,ordinal,text,choiceType,options:[{id,text}],closeReason,ownAnswer,feedback}`. Текст и варианты необходимы, чтобы после reconnect/catch-up понимать correctOptionIds без локального кэша; старые страницы подгружаются по cursor. До разрешённого reveal остаются status/reason и собственный ответ, а feedback с правильностью/ключом отсутствует; будущие NOT_OPENED вопросы не раскрываются. Поэтому автоматический следующий вопрос и catch-up нескольких periods не теряют доступ к разрешённым предыдущим результатам. Это заменяет ограниченный текущий `previous` только для одного вопроса. Live snapshot содержит последние5 закрытых вопросов с historyPage; более ранние страницы запрашиваются через GET Q/feedback-history?beforeOrdinal=…&limit≤20. Это сохраняет поддержку reconnect/catch-up без пересылки до1000 вопросов при каждом обновлении.
- NEVER по предложению скрывает также grade/личный score; принятое собственное значение ответа остаётся доступным. Это принятое дополнение DEC-06, а не исходная формулировка PDF о score.
- PARTIAL при неточном совпадении с непустым пересечением принят DEC-07, без дробных баллов; его происхождение — уточнение заказчика, не исходный PDF.
- Portable JSON сохраняет существующие поля и индексный correct, с необязательным schemaVersion:1; пустой ключ означает UNGRADED. Экспорт не включает ответы, credentials или runtime IDs. Неизвестные поля дают warning вместо попадания в domain state.

## 9. Предполагаемые изменения frontend при реализации

1. Сохранить демонстрационный адаптер отдельно и ввести production adapter/API client; `SessionScreen` должен выбирать адаптер явно, а не превращать реальную активацию в демо.
2. Использовать обязательный frontend-sdk: getLaunchParams для UI и новое getLaunchContext для server-issued opaque grant/refresh, destroy при unmount. Сам secure bridge реализуется в SDK/Meet host adapter; убрать зависимость роли от frameElement и не добавлять второй credential postMessage протокол внутри quiz. Дать экран ошибки/ожидания/unsupported host.
3. Заменить `ReturnType<participantView>` и общий `Session` отдельными `ParticipantSnapshot`, `ModeratorSnapshot`, `AuthoringDocument`, `CommandReceipt`, `ApiProblem`, привязанными к утверждённому контракту.
4. На границе UI преобразовывать импортные индексы в серверные IDs; React key и submit привязать к question ID. Получать редактор только через moderator definition. Не экспортировать скрытый ключ из participant state.
5. Перенести контроль времени/переходы/оценку на сервер; UI timer обновляет только изображение времени, при дедлайне запрашивает актуальность. Показать closeReason/TIME_EXPIRED и разрешённую feedbackHistory; Continue закрывает feedback или возвращает к общему текущему вопросу, не открывает участнику следующий самостоятельно.
6. Добавить pending/error/retry для сохранения, ответов и управления. До ответа сервера показывать «Отправляется», после подтверждения — «Ответ принят»; повтор использует тот же request ID. Синхронизировать selection после нового accepted/revision, не затирая неотправленный ввод без причины.
7. Вводить stateVersion/controlVersion/answer revision, отбрасывать старые обновления, при reconnect/возврате вкладки получать snapshot. Не пытаться реконструировать истину по SSE hints или одному локальному счётчику.
8. Заменить `Stats` с `1` на серверные aggregates. Для multiple choice объяснить, что сумма counts может превышать answeredCount.
9. `reset` превращается в переход к созданию следующей викторины; не удаляет результаты завершённой. Очистка данных — серверная политика.
10. Закрепить SDK version/commit, выпустить и подключить расширение secure launch protocol, обеспечить sandbox integration test и mapping room.name↔runtime Room.sid. Файлы внешних изменений и gates — implementation-plan §5; package/lock/config меняются только при реализации.
11. Добавить тесты адаптера/контрактов, двух независимых браузеров, повторного подключения, opaque-origin iframe, запрета чужих ключей и запрещённых действий. Существующие три теста не заменяют эти проверки.

## 10. Реестр выявленных расхождений и рисков

Идентификаторы `FE-*` обозначают результаты аудита, не требования из PDF.

| ID | Наблюдение | Последствие/предложение |
| --- | --- | --- |
| FE-01 | Локальный слот ответа, жёсткий знаменатель 1 | Нужна серверная per-participant модель и aggregates |
| FE-02 | Роль по DOM-атрибуту и синтетический контекст | Доверенный launch/auth и backend ACL обязательны |
| FE-03 | Файловая зависимость и aliases SDK требуют определённого размещения внешнего каталога | Перейти на pinned artifact или явную CI сборку SDK; воспроизводимый build и secure API проверяются независимо от расположения репозиториев |
| FE-04 | Sandbox opaque origin несовместим с локальным storage | Production adapter не использует storage как источник истины; реализовать принятый CORS/secure SDK bridge |
| FE-05 | Host уже реализует SDK launch params, но не credential context и iframe event relay | EXT-02 расширяет существующий launch handler для grant/activation; business updates получает Quiz через REST/SSE, relay не требуется |
| FE-06 | Full Quiz с correct лежит у участника в storage | Private server projection, отсутствие ключей в payload до разрешения |
| FE-07 | `Date.now()` управляет FSM и оценкой | Только серверные часы, persisted deadline и serverTime |
| FE-08 | Silent no-op ошибок и отсутствие pending | Добавить определённые errors и UI подтверждённого результата |
| FE-09 | Автопереход question timer без отдельной паузы | Соответствует REQ-009; не превращать Figma Continue в обязательную паузу без согласования |
| FE-10 | reveal question при запрете изменения раскрывает сразу после ответа | Зафиксировать точный момент раскрытия; отдельно от подписи «После вопроса» |
| FE-11 | `never` скрывает личную оценку, а не только ключ | Заказчик принял NEVER без key/grade/score для обычного participant; привилегированный moderator доступ сохраняется |
| FE-12 | Ограничения JSON слабы, keys/format без schemaVersion | Предложить лимиты, формат и совместимость без потери импорта |
| FE-13 | `reset` удаляет локальное завершённое состояние | Новый quiz ID и отдельная политика retention |
| FE-14 | Необработанный JSON.parse/storage в read() | Повреждённые данные/запрет storage ломают демо; production bootstrap не должен зависеть от них |
| FE-15 | SDK уже проверяет parent source; нет origin-bound grant/activation/current permissions и getLaunchContext | Расширить frontend-sdk и существующий Meet host bridge EXT-01/02; добавить getLaunchContext и backend verification, сохранить текущие source checks |
| FE-16 | Прежний вывод call.id=room.name устарел: в актуальных SDK README и Meet call.id=Room.sid | Закрыто аудитом11.12.2026; сохранить эту семантику, добавить отдельный roomId и проверить SID/identity/subject contract tests |

## 11. Сопоставление Figma с реализацией

Источник: [Figma Quiz Plugin](https://www.figma.com/design/VY6W0p3LEUd4EvohwmfavB/Quiz_Plugin___UX_flows_openvidu--Copy-?node-id=19-115). Анализ не ограничен стартовым узлом. ID ниже позволяют повторно открыть конкретные состояния; все они относятся к указанному file key.

| Сценарий/узлы Figma | Состояние frontend | Необходимый backend/расхождение |
| --- | --- | --- |
| Participant entry `10:36` | `Participant` показывает локальный старт и «К вопросу» | Серверное уведомление старта; нажатие UI не должно само запускать вопрос |
| Single выбор без/с выбором `10:51`, `13:52`, `13:76` | `AnswerForm` radio реализован | Question/option IDs, accepted answer и permissions от сервера |
| Single feedback `8:138` | Есть зелёное выделение/grade при разрешённом reveal | Figma показывает feedback и «Продолжить»; в коде нет отдельного шага Continue |
| Multiple выбор `10:113`, `13:103` | `AnswerForm` checkbox реализован | Независимые ответы/валидация множества на сервере |
| Partial feedback `14:229` | `grade` умеет «Частично», UI notice есть | Figma содержит «Продолжить»; надо определить его семантику при общем текущем вопросе |
| Личный итог `10:152` | Считает число правильных и проверяемых | Макет показывает `4/5` и `80%`; процент в коде не выводится, сервер должен определить знаменатель/правило округления, вопрос без ключа и пропуски |
| Скрытый итог `10:167` | `reveal=never` показывает «Спасибо за участие» | Предложенная NEVER скрывает ключ/grade/score; продуктовый выбор принят, поскольку PDF определяет только видимость ключа |
| Панель/готовность `19:148`, `19:166` | Setup home и Moderator READY есть | Права ведущего, durable сохранение READY |
| Открытый/live/закрытый вопрос `19:183`, `19:209`, `19:239` | Moderator умеет состояния и локальные aggregates | Реальные counts, cohort, realtime; текущие `1/1` являются демо |
| Итог ведущего `19:256` | Вопросы в details и Stats | Итоговые агрегаты/консистентные сохранённые результаты |
| Импорт `20:148`, `20:164`, `20:183`, `20:200`, `20:219` | File picker/drop/sample и общая ошибка/успех | Сервер validate с полями и индексами ошибок, затем rules/save |
| Ошибка импорта `30:1028` | Текстовая ошибка из parser | В макете «Вопрос 3: нет правильного ответа» и «timerSeconds: ожидается число»; код допускает пустой ключ и использует `rules.seconds` |
| Создание вручную `22:187`, `22:210`, `22:232`, `22:255`, `22:274` | Wizard basics/questions/rules есть | Серверная валидация/сохранение; политика черновиков требует решения |
| Экспорт `22:291`; подпись `19:272` | Export JSON только в READY реализован | Экспорт сохраняет READY; подпись о неограниченном количестве вопросов конфликтует с необходимыми эксплуатационными лимитами и должна трактоваться явно |

Три расхождения источников разрешены уточнениями заказчика (DEC); реализация следует этим решениям:

1. **Правильный ответ необязателен.** Демонстрация и README допускают `correct: []`, а ошибка Figma считает отсутствие ключа недопустимым. Формат и validator должны следовать согласованному правилу, со ссылкой на PDF, а не случайному тексту mock.
2. **Индивидуальный Continue и общий вопрос.** Participant Figma показывает немедленную feedback и Continue; код и управление ведущего подразумевают один общий current question. Рекомендуется понимать Continue как закрытие feedback/ожидание ведущего; независимый переход участника означал бы другую доменную модель и отдельное решение.
3. **Схема времени и границы.** Figma называет `timerSeconds`, код — `rules.seconds`; весь UI использует один duration для question mode. Рекомендуется один версионированный import schema с явным mapping, без молчаливого принятия двух несогласованных полей. «Неограниченные вопросы» требует решения о документированном техническом пределе размера, а не неограниченном потреблении памяти.

Макеты не заменяют контракты отказов сети, потери SSE, auth/reconnect и перезапуска: для них требуется проектный UI сверх видимых экранов. Полные исходные требования и их ID приведены в [requirements.md](requirements.md); открытые решения — в [open-questions.md](open-questions.md).

## 12. Сопоставление с PDF по идентификаторам

Исходник содержит 40 требований. Таблица ниже покрывает каждое из них; группы не меняют исходные приоритеты или смысл.

| REQ | Что есть в frontend | Пробел/вывод для интеграции |
| --- | --- | --- |
| REQ-001, REQ-002, REQ-018, REQ-019 | Setup, parser, ручная подготовка и импорт | Нет сохранения на сервере; опциональность ключа в коде соответствует условной проверке PDF и конфликтует с Figma error |
| REQ-003, REQ-030 | Отдельный Participant UI | Проекция только в браузере не защищает payload; ключи/полная викторина доступны в storage |
| REQ-004, REQ-028, REQ-034 | SDK LaunchParams и demoContext | Нет доверенной серверной идентификации; нельзя принимать клиента за источник identity |
| REQ-005 | allowChange, замена единственного слота | Перенести last accepted per participant и revision на сервер |
| REQ-006, REQ-010, REQ-037 | Кнопки start/close/next/finish | Нужны серверные permissions и проверки перехода; PDF описывает общий вопрос |
| REQ-007, REQ-008, REQ-009 | Три режима и auto next/end в transition | Локальные часы недостаточны; auto next прямо требуется PDF, поэтому Figma Continue не должен молча менять семантику |
| REQ-011, REQ-012, REQ-038 | Stats на одном ответе | Серверные ответившие/ожидающие/distribution, только accepted; отказ не прибавляет данные |
| REQ-013, REQ-039 | Локальная Moderator summary | Реальные результаты всех участников и всех вопросов из durable truth |
| REQ-014 | Три reveal-политики | Немедленное раскрытие после отправки при allowChange=false не равно «после вопроса» PDF; принято: исправить раскрытие на общий close |
| REQ-015 | Waiting/open/accepted/completed; при закрытии общая надпись | Нет отдельной причины TIME_EXPIRED; использовать currentQuestion.closeReason и feedbackHistory для корректного сообщения |
| REQ-016, REQ-021, REQ-023, REQ-033 | Same-slot replay локально; reload той же вкладки | Нет requestId, network retry, подтверждения и reconnect между устройствами |
| REQ-017 | READY/RUNNING/COMPLETED + open | DRAFT существует только как несохранённый wizard, в Session enum отсутствует; нужны реальные DRAFT и WAITING/OPEN/CLOSED, CANCELLED условен |
| REQ-020 | Обновление синхронное внутри демо вкладки | Это не проверка цели ≤1 с по реальной сети; измерять сервер→браузер под согласованной нагрузкой |
| REQ-022, REQ-024 | Два iframe одной вкладки и общий storage | Не проверяет параллельных участников/звонков и консистентность; нужны versions, isolation и multi-browser tests |
| REQ-025, REQ-026 | Production logging отсутствует | Добавить server-side context logs без selections/correct; UI не должен отправлять персональные поля без необходимости |
| REQ-027 | Восстановление только в sessionStorage | Нет восстановления после restart server; выбранная архитектура делает persisted recovery, а PDF допускает также явный отказ продолжения |
| REQ-029, REQ-031 | Выбор moderator в демо, key содержит call/session | Нет проверяемых полномочий и activation scope; обработать 403/чужой контекст |
| REQ-032 | transition блокирует close/end/expired | Серверный атомарный контроль, гонки answer/close/deadline и ошибки для UI |
| REQ-035 | participantView содержит большую часть экранных полей | Серверная role-safe projection, serverTime, question UUID, ownAnswer.revision, closeReason/feedbackHistory, без будущих ключей |
| REQ-036 | answer содержит index/selection | Добавить quiz/question/option IDs и requestId; identity из проверенного контекста |
| REQ-040 | Panel показывает deadline по Date.now | Сервер — authority; clock offset только для отображения |

Исходный REQ-019 сам по себе не задавал библиотеку, но заказчик отдельно принял обязательную общую библиотеку комнаты (DEC-11/13), редактируемую только в активном call. Процент/Continue/reveal/partial также разрешены принятыми DEC; веса/баллы/рейтинг не добавляются. Эти дополнения отражены в requirements §14.

## 13. Принятые решения, меняющие целевой frontend

Документ различает текущий demo-код выше и целевой scope по принятым DEC-01–DEC-18 (open-questions §6). Дополнительных продуктовых ответов для начала реализации не требуется.

1. **Библиотека.** Setup получает список общей библиотеки текущей комнаты, позволяет current moderator создавать/сохранять/редактировать/удалять/экспортировать шаблоны, выбирать READY template для независимого нового run. UI доступен только в активном call/activation; отдельной страницы вне звонка/личной библиотеки нет. Template edit/delete не меняет уже созданный run. Template retention —до удаления, run retention —24h после конца call.
2. **Контракты библиотеки.** L=A/library/templates: GET list(cursor,limit≤50), POST create, GET/PUT L/{templateId}, POST L/{templateId}/delete, GET L/{templateId}/export. Mutations имеют requestId, edit/delete expectedTemplateVersion. POST A/quizzes принимает ровно definition либо templateId+expectedTemplateVersion; server проверяет READY/same room и выдаёт новый quiz/question/option IDs. DTO TemplateSummary/TemplateDocument и templateVersion отделены от controlVersion/stateVersion run. Восстановление editor идёт по templateId, не по runtime Question index.
3. **Отвечающий moderator.** Moderator показывает собственную AnswerForm и управление одновременно, используя один confirmed subject и одну ownAnswer.revision на вопрос. Ключ/статистика ему доступны независимо от reveal; обычный participant не получает их до разрешённой фазы. Нельзя создать второй голос переключением UI режима или новой вкладкой.
4. **Identified access/reconnect.** Участие только с account либо personal identified guest link. Новый сеанс/устройство с тем же подтверждённым доступом восстанавливает ownAnswer; общий anonymous получает QUIZ_IDENTIFICATION_REQUIRED. UI предлагает соответствующий вход, не присваивает subject по имени. Late join добавляет identified speaker/moderator до close, leave не уменьшает cohort.
5. **Авторизация.** Existing Meet room-member credential остаётся parent. Frontend SDK getLaunchContext получает короткоживущий opaque Quiz grant, scope room/call/activation/subject; backend проверяет его через Meet. Нет отдельного JWT/JWKS/передачи LiveKit API secret. Refresh повторяет SDK вызов с текущей parent сессией; outage503 не превращается в успех. Plugin Manager не меняется; Расширение уже существующего host/SDK выполняется в EXT-01/02/03; небольшие правки backend Meet допускаются DEC-17, OpenVidu/LiveKit core остаётся без изменений.
6. **Поведение.** Приняты reveal AFTER_QUESTION только после общего close, AFTER_QUIZ после COMPLETED, NEVER без key/grade/score обычному participant; Continue не управляет общим ходом. Exact/partial без дробных баллов; percentage denominator — открывавшиеся graded вопросы, включая пропущенные. Downtime входит в absolute deadlines, recovery может перескочить истёкшие вопросы. Call end —CANCELLED, FINISH —COMPLETED, выход одного moderator не останавливает таймеры.
7. **Limits/tests.** Принимаются portable JSON1MiB/1000 вопросов/100 options/title200/text4000/option1000/timer1–86400s и profile10 calls×30 participants/target≤1s при healthy dependencies. UI validation повторяет UX limits, backend остаётся authority. Новые browser tests: template reuse следующего call, isolation rooms, moderator answer/revision, identified cross-device reconnect, token refresh, retention boundary и absence of Manager code changes.

Существующий frontend этих библиотечных/сетевых функций не реализует; они обязательны E3/E7/E10, а не оценка уже готового кода. Результаты CI/e2e будут доказательством реализации, согласованные правила — её входным контрактом.

## 14. Фактические изменения E1

Source aliases Vite/TypeScript и ссылка на sibling repository удалены. Реальный frontend-sdk dev@bc56d30759459cf86d1ba6854939bb951ad22c4c поставляется локальным npm tarball через public entry point, SHA/integrity в contracts/v1/integration-pins.json и lockfile. scripts/package-frontend-sdk.mjs воспроизводит artifact из exact git commit независимо от расположения repos (в sandbox исправляется только upstream Windows compiler launcher, runtime sources не меняются). Девять upstream SDK tests и12 Quiz/contract tests прошли, TypeScript noEmit прошёл. После снятия sandbox ограничений обычные npm ci/test/Vite build/bootJar прошли; повторный SHA256 jar совпал, SDK artifact также воспроизведён. Обычные12 frontend/contract tests и clean GitHub Actions также прошли. Подробные команды в e0-e1-report.md.

Демо UI и его файлы сохранены. E1 backend не открывает static/browser/control, production mocks не добавлялись; secure getLaunchContext и UI integration относятся к E2/E7. На legacy SDK нет credential fallback. Контракты cohort/retention/auth и будущие platform extensions находятся в contracts/v1/host-integration.md.
