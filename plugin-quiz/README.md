# Плагин викторин

Quiz позволяет модератору подготовить и провести викторину внутри звонка, собирать ответы и видеть текущие агрегаты и итоги. Поддерживаются библиотека шаблонов комнаты, JSON import/export, single/multiple choice, замена ответа, три режима времени и три политики показа правильных ответов. Участник видит только своё состояние и разрешённые результаты.

## Документация

| Документ | Содержание |
|---|---|
| [Требования](docs/requirements.md) | Исходные REQ-001–040, критерии AC и действующие продуктовые уточнения |
| [Архитектура](docs/architecture.md) | Компоненты, бизнес-правила, данные, авторизация, конкурентность и recovery |
| [Эксплуатация](docs/operations.md) | Конфигурация, запуск, секреты, backup/restore, наблюдаемость и ограничения |
| [Тестирование](docs/testing.md) | Виды тестов, запуск/CI, фактические результаты и матрица требований |
| [Отчёт о нагрузочном тестировании Quiz 1.0.0](docs/load-testing/report.md) | Стенд, методика, результаты двух прогонов для 30 участников и границы точности |
| [Воспроизведение нагрузочного сценария](docs/load-testing.md#воспроизведение) | Подготовка стенда и команды запуска |
| [Контракты](contracts/v1/host-integration.md) | Навигация по schemas/OpenAPI, control и portable definition |
| [Backend](backend/README.md) | Сборка и локальная PostgreSQL |
| [Развёртывание](https://github.com/dwspurpleteam/deployer/blob/HEAD/docs/quiz-deployment.md) | TLS, private/public routing, provisioning и закреплённые образы |

Backend — Java 25/Spring Boot/Spring Data JPA/Hibernate/PostgreSQL; frontend — React/TypeScript/Vite, упакованный в backend JAR. Flyway управляет схемой, Hibernate проверяет её, OSIV отключён. Используются существующие Java SDK и frontend SDK. Платформа предоставляет доверенные facts и scoped grants; Quiz самостоятельно вычисляет бизнес-права и eligibility. Авторизация проверяется на backend каждого запроса, данные подтверждённых ответов хранятся транзакционно.

Для полной локальной проверки из `backend`: `./gradlew clean check bootJar` (Windows: `gradlew.bat`); нужны JDK 25, Docker, Chrome, Node/OpenSSL и доступ к Java SDK в GitHub Packages; подробные prerequisites — в [тестировании](docs/testing.md). Production UI запускается через защищённый контекст Meet; standalone demo доступен только development-сборке через `?demo` и не используется как business state production.

В профиле с одним звонком и 30 участниками критерий обновления счётчика за 1 с выполнен в одном из двух прогонов. Одна реплика без HA; production deployment не выполнялся, приложение в deployer выключено по умолчанию. Подробные доказательства и границы проверок находятся в документах выше.
