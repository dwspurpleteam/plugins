# Нагрузочное тестирование Quiz

## Актуальный обязательный профиль 1×30

Runtime с JPA в авторинге и библиотеке: `3eca937f97dc9100de57c21499765fc8e1222e1e`, image digest `sha256:4ab22a8399c9432c204741e89bf26935955828134f87e26af36b782cfd9d5b05`. [Linux run 49296412673](https://github.com/dwspurpleteam/plugins/actions/runs/49296412673), [platform job 151679469678](https://github.com/dwspurpleteam/plugins/actions/runs/49296412673/job/151679469678), [численные результаты 16757445466](https://github.com/dwspurpleteam/plugins/actions/runs/49296412673/artifacts/16757445466). Полная сборка, воспроизводимость JAR, functional/security/extensibility, SIGKILL recovery и обязательный профиль — PASS. Остальные persistence-пути продолжают использовать JDBC; результат не означает завершения полного перехода на Hibernate.

| Метрика, мс | До: JDBC | Сейчас: JPA авторинг/библиотека |
|---|---:|---:|
| Submit → ACK p50 / p95 / max | 332,6 / 723,6 / 802,1 | 442,2 / 942,7 / 1016,3 |
| acceptedAt → moderator DOM, верхняя граница p50 / p95 / max | 189,7 / 456,7 / 686,2 | 242,4 / 601,5 / 858,8 |
| Нижняя граница p95 / max | 416,5 / 582,3 | 553,9 / 669,2 |
| Неопределённость p95 / max | 73,0 / 109,6 | 67,3 / 233,5 |
| Verify p95 / max | 188,0 / 230,0 | 191,0 / 232,0 |

Три волны, 90 принятых ответов и 90 точных receipt replays, 30 устойчивых SSE; ошибок и HTTP retries нет. Измеряемая фаза — 20,033 с; 522 verify requests (5,8 на уникальный ответ). p95 верхней границы DOM вырос на 31,7%, max — на 25,2%; цель ≤1 с сохранена. Оба измерения выполнены на native Linux runner с 4 vCPU и 16 759 431 168 байт RAM, но это отдельные прогоны, а не статистическая оценка эффекта ORM. Измеренный ACK max превышает секунду; AC-020 оценивает acceptedAt → DOM. Дополнительный профиль 10×30 для этого runtime не запускался.

Локальный прогон Windows/Docker Desktop прошёл functional/security, SIGKILL recovery и deadlines, но профиль 1×30 завершился на assertion верхней границы DOM >1 с. Численный JSON не сохранился после cleanup harness; этот прогон не используется для сравнения с Linux baseline.

## Цель и критерии

Испытания проверяют REQ-020/AC-020: обновление агрегатов модератору с целевой задержкой не более секунды, а также корректность подсчёта, идемпотентность, изоляцию и устойчивость SSE под нагрузкой (REQ-021–024, 030–033, 038). Проверяется полная цепочка Quiz → Meet → Redis/MongoDB/LiveKit/Manager, без положительного authorization cache или отключения revocation checks.

**Обязательный профиль — один звонок, 30 участников.** Критерий задержки — консервативная верхняя граница от серверного принятия ответа до обновления настоящего DOM модератора ≤ 1 с; все принятые ответы/повторы, агрегаты, privacy и SSE также должны быть корректны. **Дополнительный профиль — 10 звонков по 30 участников (300 суммарно)**: исследование характеристик текущей реализации, без обязательства секундной задержки. Он не является незавершённым требованием исходного ТЗ.

## Окружение и воспроизводимость

Итоговые валидные latency measurements получены на native Linux GitHub Actions runner. Генератор нагрузки, Chrome и Docker-сервисы работали на одной машине и делили ресурсы. Это не распределённые remote clients и не измерение media capacity.

| Параметр | GitHub Actions | Локальный стенд |
|---|---|---|
| CPU | 4 vCPU по логам runner | Docker сообщал 18 logical CPU; модель/число физических ядер не зафиксированы |
| RAM | 16 759 431 168 байт по данным стенда | Docker: около 15,44 GiB; физическая RAM host не подтверждена |
| ОС | Ubuntu 26.04, образ runner `20261129.15.1` для итогового 1×30 | Windows, Docker Desktop; точная редакция/build и версия Desktop в результатах не сохранены |
| Runtime генератора | Python 3, Node 26, Playwright Core 1.63.0, установленный Chrome, `livekit-client@2.22.3` | JDK 25.0.1, Node 26.13.0; точная версия Chrome не зафиксирована |
| Контейнеризация | Docker на native runner; точная версия daemon не включена в итоговый отчёт | Docker Desktop; часы host/VM не дали пригодных aggregate latency samples |
| Quiz | Одна реплика, memory limit 1 GiB, `-XX:MaxRAMPercentage=70`; отдельный CPU quota не зафиксирован | Использовался для functional/recovery; ранние прогоны имели отличающиеся caps и не сравниваются по latency |

Ограничение памяти контейнера и доля heap — настройки, а не измеренный peak RSS/heap. Потребление CPU/RAM, GC pauses и I/O в итоговых численных результатах не записывались. Hardware model, отдельные resource limits всех зависимостей и patch version установленного Chrome недоступны; не следует подставлять типовые характеристики runner вместо измеренных. Для 10×30 использовалась та же категория native runner (4 vCPU и указанный объём RAM); сведения об образе ОС в таблице относятся к подтверждённому последнему 1×30 run.

### Состав стенда

`scripts/platform-smoke.py` поднимает Meet, Plugin Manager, Plugin Registry, Redis 7, MongoDB 8, LiveKit, StreamAPI, Quiz, PostgreSQL 17.7, MinIO, NATS 2.15.1 и TLS NGINX 1.28.2. Один production Meet moderator browser и минимальные participant clients обращаются через HTTPS loopback proxy (`18443`); LiveKit использует тестовые TCP/UDP порты `7881/7882`. Помимо общей сети применяются изолированные control `/29` и host-service `/29` сети с TCP source ACL. Нагрузка не обходит private authorization paths.

| Компонент | Проверенная версия / исходники |
|---|---|
| Meet | `3f918195cabedca9ed178c34b5d305edadae1784` |
| Quiz, baseline 1×30 | `4e7a7757398c55bf369df673bfd9ed6ef8a65cf4` |
| Quiz, 10×30 | `01b236f63cb07208ea4c5334eb70389fc1309251` |
| Plugin Manager | `612e028c43dcb23dad85f1f470306d19565dd0b9` |
| Plugin Registry | `e70178151379e010d970d21a882c207998bdad10` |
| StreamAPI | `06fae98daa073fc72dc5202d8d37ba08036f7aaa` |
| OpenVidu/LiveKit | `f08b8d3a05826af75d5ce2182127d41b62a0baaa`, LiveKit 1.13.7 по логам |
| Java SDK | `1.1.0`, source `823626869f944bbc52072401452e7275ca13211e` |
| Frontend SDK | build `27.1`, source `c05d5f44d7a03be8b3e7bfe707dcab94a580537e` |
| JVM / приложение | Temurin 25 JRE, Spring Boot 4.1.1 |

Baseline JDBC использовал `application.jar` SHA-256 `ea640fd61c7cd901b21d69120b5f9eb3a3053298579d52194f6723d216133282`. Актуальный опубликованный JAR: SHA-256 `73e2a56522d28d4547ad0b08625dfd2a3281b69104777b422d83378788d4f3ae`, runtime `3eca937`. Точные актуальные source/package/image pins и результаты приёмки: [integration-pins.json](../contracts/v1/integration-pins.json). Для воспроизведения baseline следует использовать указанные в его таблице refs.

## Воспроизведение

Требуются Docker с доступом к GHCR, GitHub Packages для сборки Java SDK, Python, OpenSSL, Node 26 и Chrome. Standalone `platform-load.mjs` требует уже работающий полный стенд, поэтому первым запускается platform harness. Не использовать production сертификаты, credentials или общие пользовательские БД. Скрипты создают собственные prefixed resources и private temporary directory вне Git.

Из каталога, содержащего sibling checkouts `plugins`, `deployer` и `streamapi`:

```sh
cd plugins/plugin-quiz/frontend
npm ci
npm install --prefix /tmp/quiz-client-assets --ignore-scripts --no-save --no-audit --fund=false livekit-client@2.22.3
cd ..
python3 scripts/platform-smoke.py \
  --deployer ../../deployer \
  --meet /tmp/quiz-client-assets \
  --streamapi ../../streamapi \
  --quiz-image ghcr.io/dwspurpleteam/quiz:3eca937f97dc9100de57c21499765fc8e1222e1e \
  --keep --load
```

`--meet` здесь указывает на каталог с `node_modules/livekit-client/dist/livekit-client.umd.js`, а не обязательно на checkout Meet. Источники и workflow определяют установку остальных зависимостей. При воспроизведении CI используется deployer `909ec80765372198bb89e46be0c2e1410853a3c3` и указанный StreamAPI ref; конфигурация TLS/provisioning соответствует итоговой deployment ветке. Версии source образов приведены выше; текущие scripts и описание CI — [plugin-quiz.yml](../../.github/workflows/plugin-quiz.yml).

Команда сначала выполняет настоящие functional/security/extensibility сценарии, затем профиль 1×30. Она печатает путь к приватному `browser.json`. На **том же изолированном стенде** профиль можно выбрать явно:

```sh
cd frontend
node test/platform-load.mjs /private/quiz-platform-.../browser.json 1
node test/platform-load.mjs /private/quiz-platform-.../browser.json 10
```

`browser.json` содержит credentials: не печатать, не коммитить и не загружать как публичный artifact. Для диагностического повторного прогона сохраняется только обезличенный JSON результатов. `--keep` сохраняет ресурсы для проверки; после работы удаляют только созданные этим запуском контейнеры, сети и файлы, без очистки общих Redis/Mongo collections, counters или данных других плагинов. Приведённые команды — инструкция, при подготовке этой документации новые испытания не запускались.

## Методика

1. Реальные API создают комнаты и 30 personal identified members на звонок. Получаются room-member tokens для доверенной host-стороны; они не передаются в plugin iframe. Registry и Manager регистрируют/активируют Quiz. Browser harness допускает self-signed сертификат изолированного loopback стенда; это не отключает CA/hostname validation межсервисных JVM/HTTP-клиентов и не является production настройкой.
2. На звонок подключаются 29 минимальных настоящих LiveKit participant clients и один moderator в production Meet UI. Все 30 получают реальные secure context v2 grants; открыты 30 SSE, включая moderator. В 10×30 это 300 участников и потоков.
3. Подготовка уважает обычные quotas: token issuance 200/min, launch-context API 500/min. Ограниченные ожидания 429 (до 35 попыток с паузой 2 с) относятся к setup и исключены из измеряемого интервала. Нет обхода через API key или снижения проверок.
4. Выполняются три волны: новая викторина с одним вопросом и ручным управлением, 30 одновременных ответов на звонок, точные идемпотентные повторы, ожидание корректного moderator DOM и проверка distribution, закрытие/завершение. Между волнами выдерживаются 5-секундные паузы. Указанная длительность измеряемой фазы включает эти паузы, но не подготовку стека и участников.
5. Проверяется 90 уникальных ответов и 90 receipt replays для 1×30 либо 900+900 для 10×30. ACK повторов сравниваются с оригиналом; число ответивших остаётся 30 на вопрос. Проверяется отсутствие чужих ответов/ключей/moderator aggregates в participant payloads, page errors и разрывов SSE.

Клиенты обрабатывают invalidation hints с coalescing 50 мс и сохраняют safety poll 5 с. Весь фоновый reauthorization, refresh и GET идёт через реальные authority; такие запросы входят в amplification. Координатор повторяет 5xx максимум два раза с паузами 200/400 мс, с теми же requestId и payload. Счётчик `httpRetries` отражает именно эти повторы; он **не доказывает отсутствие каждого HTTP 5xx** во всех фоновых participant GET, которые могут восстановиться отдельно.

### Измерение времени

ACK latency измеряется Node `performance` от начала POST до разбора ответа. Это клиентская задержка, включающая transport, verification, ожидания и commit; она не равна времени DB transaction.

Aggregate latency измеряется до изменения **настоящего moderator DOM** через `MutationObserver`. Нижняя точка — серверный `acceptedAt`, полученный от PostgreSQL после locks перед commit. Следовательно, измерение включает commit и консервативно покрывает commit → DOM, но не утверждает точный timestamp commit.

Для сопоставления часов используется отдельный persistent read-only PostgreSQL observer, а не простое вычитание browser wall clock и server time. До/после каждого query берутся browser `performance` timestamps. Запрос, PostgreSQL timestamp которого как минимум на 1 мс раньше `acceptedAt`, задаёт доказанную раннюю границу; запрос как минимум на 1 мс позже — позднюю. Из причинного порядка строятся нижняя и верхняя границы задержки DOM. Отсутствие bracket или обратный ход времени делает sample непригодным и приводит к отказу проверки. Так не предполагается синхронность wall clocks или равенство скорости их изменения.

Погрешность — разность верхней и нижней границ. При 300 участниках задержка observer резко увеличивается, поэтому широкая верхняя граница не является точным значением задержки приложения. Приводятся только валидные causal bounds. Ранние local offset-calibrated/wall-clock показатели в итоговую приёмку не включены. В JSON есть дополнительные raw и snapshot-request diagnostics; они не заменяют эту метрику. В частности, snapshot request bound включает дополнительную авторизацию и не сравнивается напрямую с секундным AC-020.

## Базовые метрики JDBC

Все значения задержек — миллисекунды; квантили скопированы из JSON отчётов с округлением до 0,1 мс. `verify` — время реального HTTP verify на приватном proxy, включая authority; число verify включает фоновые polls/SSE и receipt replays. Amplification — verify requests / уникальные ответы за измеряемый интервал, а не число RPC строго на один submit. Percentiles границ вычисляются отдельно, их нельзя попарно вычитать как индивидуальные samples.

| Метрика | 1×30 p50 | p95 | p99 | max | 10×30 p50 | p95 | p99 | max |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Submit → ACK | 332,6 | 723,6 | 802,1 | 802,1 | 2248,0 | 4432,9 | 4467,7 | 4471,3 |
| acceptedAt → moderator DOM: верхняя граница | 189,7 | 456,7 | 686,2 | 686,2 | 2566,4 | 4369,0 | 4668,1 | 4945,2 |
| Та же задержка: нижняя граница | 148,3 | 416,5 | 582,3 | 582,3 | 0,0 | 1090,0 | 1761,8 | 1782,9 |
| Ширина интервала неопределённости | 40,2 | 73,0 | 109,6 | 109,6 | 2156,1 | 4319,5 | 4420,2 | 4432,0 |
| Verify latency | 14,0 | 188,0 | 220,0 | 230,0 | 46,0 | 197,0 | 241,0 | 286,0 |

| Проверка | Обязательный 1×30 | Дополнительный 10×30 |
|---|---:|---:|
| Длительность измеряемой фазы | 18,915 с | 68,118 с |
| Волны | 3 | 3 |
| Уникальные успешно принятые ответы | 90 | 900 |
| Точные receipt replays | 90 | 900 |
| Verify requests | 526 | 9323 |
| Verify / уникальный ответ | 5,84 | 10,36 |
| Открытые устойчивые SSE | 30 | 300 |
| Зарегистрированные coordinator retries | 0 | 0 |
| Stream/page/privacy errors в отчёте | 0 | 0 |
| Агрегаты и идемпотентность | PASS | PASS |
| Цель задержки ≤ 1 с | PASS, включая max верхней границы | Не обеспечивается; исследовательский профиль |

В последнем 1×30 отчёте observer имел max RTT по волнам 55,4/9,5/9,5 мс и max sample gap 104,2/44,5/38,7 мс. Это согласуется с указанной шириной bounds. При 10×30 неопределённость достигает 4,432 с: **4,945 с — консервативная верхняя граница, а не точное измерение app latency**. При этом нижняя граница max 1,783 с сама подтверждает случаи больше секунды. Одних этих данных недостаточно, чтобы весь overhead приписать приложению, авторизации или генератору; профилирование ресурсов не проводилось.

### Источники

| Профиль | CI / commit / artifact |
|---|---|
| Итоговый 1×30 | [run 49145135141](https://github.com/dwspurpleteam/plugins/actions/runs/49145135141), [job 151180130219](https://github.com/dwspurpleteam/plugins/actions/runs/49145135141/job/151180130219), [source 4e7a775](https://github.com/dwspurpleteam/plugins/commit/4e7a7757398c55bf369df673bfd9ed6ef8a65cf4), [artifact quiz-platform-load 16689234080](https://github.com/dwspurpleteam/plugins/actions/runs/49145135141/artifacts/16689234080); JSON summary также в job log |
| Исследовательский 10×30 | [run 49100754992](https://github.com/dwspurpleteam/plugins/actions/runs/49100754992), [job 151039074966](https://github.com/dwspurpleteam/plugins/actions/runs/49100754992/job/151039074966), [source 01b236f](https://github.com/dwspurpleteam/plugins/commit/01b236f63cb07208ea4c5334eb70389fc1309251), [artifact 16671355576](https://github.com/dwspurpleteam/plugins/actions/runs/49100754992/artifacts/16671355576) |

10×30 job остановился на прежнем строгом latency assertion после сбора результатов; correctness/SSE/privacy проверки к этому моменту прошли. Его красный статус не следует представлять как успешную секундную приёмку или как дефект обязательного 1×30 профиля. Артефакты и logs имеют срок хранения GitHub; таблицы сохраняют существенные результаты без credentials. Временные signed download URLs не являются постоянными ссылками и здесь не используются.

## Выводы и границы

AC-020 подтверждён на одном звонке с 30 участниками в указанном окружении и при сохранении полной проверки авторизации. Несколько звонков изолированы, 300 участников сохраняют корректность и устойчивые SSE, однако секундная задержка для такого профиля не гарантируется. Это известное ограничение одной реплики на данном стенде; дальнейшая оптимизация 10×30 не является условием готовности Quiz.

Результаты не доказывают заданную пропускную способность на произвольном production hardware/сети, HA, multi-replica delivery или одновременную media-нагрузку 300 браузеров. Изменение инфраструктуры требует собственных измерений. Общая функциональная/security/recovery приёмка и её ограничения: [testing.md](testing.md).
