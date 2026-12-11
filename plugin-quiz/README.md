# Викторина для звонка

Java25 / Spring Boot / PostgreSQL backend и существующий React frontend. Доверенный запуск через frontend SDK, серверная проверка opaque grant через Meet на каждом запросе, platform events через настоящий Java SDK. Шаблоны принадлежат комнате; викторина и ответы — конкретной активации звонка.

Реализованы DRAFT/READY, импорт/экспорт, общая библиотека, SINGLE/MULTIPLE, ответы и их замена, ручное управление и серверные GLOBAL/QUESTION timers, приватные результаты/история, REST/SSE с polling fallback, persisted recovery и очистка через24ч после подтверждённого конца звонка. Это кандидат для stage: полная platform acceptance и нагрузка всей цепочки остаются открытыми.

- [Фактический прогресс, commits и gates](docs/implementation-progress.md).
- [Backend: запуск и настройки](backend/README.md), [эксплуатация и recovery](docs/operations.md).
- [Контракты и точные dependency pins](contracts/v1/integration-pins.json), [host integration](contracts/v1/host-integration.md).
- [Manifest Registry1.1](manifests/plugin-quiz-0.1.0-manifest-1.1.json).

Из `backend`: `./gradlew check bootJar` (Java25, Docker для настоящих PostgreSQL tests, доступ к GitHub Packages для Java SDK). Gradle устанавливает закреплённый Node и собирает frontend в JAR. `networkFixtureJar` создаёт только тестовый peer для `scripts/network-smoke.py`; он не входит в production JAR/image. Docker image собирается из проверенного JAR: `docker build -t quiz-local .` из этого каталога. Branch workflow публикует immutable SHA image без автоматического deployment.

В production URL `/apps/plugin-quiz/?activationId=…` открывается в opaque iframe Meet. Parent сохраняет room-member token; iframe получает только короткоживущий Quiz grant по MessageChannel. Нужны закреплённый Meet host bridge, scoped service key, доверенный private control ingress, PostgreSQL и encryption key вне БД. Deployer feature/42/quiz-deployment содержит отключённую конфигурацию и provisioning checklist; до их проверки приложение не включать в публичном окружении.

Frontend отдельно: из `frontend` — `npm ci`, `npm test`, `npm run build`. Локальный dev server требует доверенный host/backend для настоящей игры. Старое автономное демо доступно только через явный `?demo`; его storage/роли/локальные расчёты не используются production flow. Portable JSON пример: [web-platforms.json](frontend/public/web-platforms.json); индексы `correct` начинаются с нуля, пустой ключ допустим.
