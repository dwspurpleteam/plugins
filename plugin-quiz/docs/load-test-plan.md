# Проверка нагрузки и авторизации — E11 gate

Профиль DEC-14: одна реплика, PostgreSQL17,10 звонков×30 identified participants,
включая moderators. Реальные Meet verify/Redis grants, Java SDK и frontend SDK;
без позитивного auth cache, fake principals или локального roster вместо разрешений.
Сначала зафиксировать image/artifact pins, hardware, pool/thread limits, RTT и dataset.
Стенд должен поддерживать измерение времени браузера и сервера; результаты теста —
observations, не обещание ≤1s при сетевых сбоях. Этот документ — план, нагрузка ещё не запускалась.

| Сценарий | Нагрузка и измерения |
|---|---|
| Базовая авторизация | Раздельно REST state, answers, commands и SSE connect/reauth. Timer `quiz.host.verify.duration`, counters `quiz.host.verify.requests`/failures по operation/outcome/status, active/pending/rejected concurrency. p50/p95/p99/max, timeout count, Meet incoming requests и latency. Subject/call/token не labels |
| Одновременный submit | Барьер300 отправителей по10 calls, затем replacements/дубликаты с теми же requestIds; сравнить accepted+receipt+агрегаты. Измерять host calls на mutation, задержку verify отдельно от pool/activation lock/SQL/commit. Внешний HTTP не под DB lock. Результат rejected не увеличивает distribution |
| SSE→snapshot amplification |300 streams, bursts30 answers/call; отдельно own-answer hints участников, moderator aggregate hints, coalescing≤100ms; count hints/GET state/Meet verify. Включить5s safety polling, visibility resume,15s reauth, reconnect sync и1s fallback polling. Разделить steady state и reconnect storm; посчитать host requests/sec и GET на один commit |
| Полная выдача snapshot | Сравнить small definition и1000 questions/100 options, последняя история≤5 вопросов. Измерять bytes, JSON time, DB/verify/end-to-end latency; history pagination≤20, template list≤50. Не выдавать всё определение на каждое событие |
| Meet outage/slow response | Timeout, connection refused,503, grant expiry/revoke, Redis unavailable. Запросы fail-closed503/401/403 по причине; нет optimistic success. Bounded timeout/connect budget, queues/concurrency без роста памяти/threads; retries/polling с backoff, без cache/fallback role |
| Восстановление Meet | Одновременные refresh/reconnect/GET всех300 участников; backlog bounded, нет thundering herd бесконечных retry. Успешные ответы до outage и receipts остаются в PG; grant refresh через SDK |
| Наблюдение roster | Delayed SDK join/leave, reordered snapshots, full roster unavailable. Контроль freshness/basis, no closed backfill, accepted cohort consistency; не путать stale cohort и отказ auth |

E2 инструментирует MeetContextClient одним Micrometer timer/counter на **каждый реальный** verify
с bounded tags `{operation,outcome}`; ни grant, ни UUID в метриках/логах. SSE reauth и independent
lifecycle/roster requests считаются отдельно, чтобы не скрыть нагрузку snapshots. E7 добавляет
hint→GET/commit→browser timestamps и coalescing counters. Existing HTTP server/Hikari metrics
используются для CPU/DB pool/thread/latency; custom frameworks не нужны.

Healthy gate: все accepted подтверждены в PG, изоляция/privacy не нарушены; target
commit→moderator aggregate≤1s, публикуются p50/p95/p99/max и доля превышений вместе с профилем.
Измеряется также пользовательская submit→ACK latency, включающая Meet. Не выдавать среднее
за выполнение цели для всех запросов. При нарушении сначала локализовать host/DB/SSE/браузер;
cache/смена модели auth требуют объективного измерения и отдельного решения, автоматически не вводятся.

Результат включает исходные команды/скрипты, длительность/число циклов, error budget и данные
по обоим концам Quiz→Meet; одно успешное HTTP smoke или unit test не закрывает этот gate.

## Supplementary local evidence (not platform acceptance)

`gradlew postgresTest --tests *LoadPostgresTest` uses actual random-port HTTP, PostgreSQL17.7,
10calls x30 subjects,300 sustained SSE,300 concurrent answers,300 exact receipt replays and300
role-specific reads. Meet verification is explicitly a fixture; actual Java SDK/TLS and Manager are
covered separately by network-smoke. Latest local full-check observation with audit: submit-to-ACK
p50=1648ms,p95=2550ms,p99=2902ms,max=3024ms;1530 verifier invocations including stream reauth.
Windows/JDK25.0.1, Docker Desktop18logical CPUs/16.6GB RAM, loopback HTTP and Docker PG; one burst.
No data loss/duplicate count or stream loss after bounded-queue fixes. This does not measure browser
aggregate lag, healthy real-host percentiles or CPU/memory over a sustained run. Q-09 remains OPEN.
Machine-readable artifact: backend/build/reports/quiz/load-fixture.json, also uploaded by CI.

## Real-platform continuation (12.12.2026)

Actual scripts: `platform-smoke.py`, `platform-integration.mjs`, `platform-extensibility.mjs`,
`platform-load.mjs`; pass private settings generated outside Git, never tokens on the command line.
The load client uses actual LiveKit membership, Meet grants/current verification,300 SSE and10 production
moderator UIs. Three answer waves include900 exact concurrent receipt replays. Clock offset is calibrated
from serverTime HTTP intervals; acceptedAt precedes commit, giving a conservative commit-to-DOM bound.
Earlier clean3f918195/0f8db9a run passed ACK/receipt/privacy/stream invariants but FAILED latency:
ACK p50/p95/p99/max=2986/6132/6957/7072ms; DOM=2659/5105/5877/6081ms;
verify8800 requests over96.680s, p50/p95/p99/max=263/832/1028/1224ms.
No positive authorization cache is permitted. Profiling confirms blocking authority calls can occupy
all64 servlet workers ahead of moderator reads. The correction uses JDK25 virtual servlet threads,
existing1024 HTTP/1 connection bound, total64 actual authority calls and at most32 simultaneous WRITE
requests (including SQL completion) with finite5s admission. Reads/SSE keep access to the other authority capacity; every admitted request
still performs current verification. This is scheduling, never permission or identity inferred from method.
Current host HTTP/connect timeouts, SSE hard15s verification deadline, role/revocation checks and DB
decision-after-lock/deadline rules remain.

Published2221eae + Meet3f918195 actual10x30 run PASS (12.12):900 answers/900 exact replays,
300 stable SSE,98.113s/three bursts,10 actual production moderator UIs. Quiz1GiB memory cap,
70% maximum heap; observed RSS572MiB, no OOM. Docker Desktop18 CPUs/15.44GiB available;
real Manager/Registry/Redis/Mongo/LiveKit/StreamAPI/Quiz/PostgreSQL and validated service TLS.

| Milliseconds | p50 | p95 | p99 | max |
|---|---:|---:|---:|---:|
| Submit to ACK (900 samples) | 3705 | 7032 | 7891 | 8196 |
| acceptedAt to moderator DOM (900 samples, calibrated conservative bound) | 347 | 759 | 859 | 899 |
| Actual Meet verify (9652 calls, including background/replays) | 242 | 668 | 752 | 844 |

Amplification10.72 verifications/answer includes all polls, periodic rechecks and exact replays. All
participants retained privacy, all streams stayed open; no lost/duplicated accepted data or browser error.
The proxy recorded1800 successful answer/replay responses plus44 transient503 at the finite admission
limit (4.927–5.101s), all recovered by existing bounded retries using the original requestIds. This proves
the aggregate target and successful outcomes, NOT zero-retry HTTP availability or an ACK SLO below1s.
Retain this measured limitation for independent review; stricter retry/ACK budgets require an explicit
operational target, not an authorization cache. Final fence/demo safety candidate confirmation is pending.
