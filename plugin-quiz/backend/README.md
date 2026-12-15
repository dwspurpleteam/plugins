# Backend Quiz: сборка и локальный запуск

Java 25, Spring Boot 4.1.1, Gradle wrapper 9.8.1, PostgreSQL 17.7, Spring Data JPA 4.1.1, Hibernate ORM 7.4.5.Final. Весь persistence layer использует JPA repositories; Hibernate проверяет схему Flyway (`validate`), OSIV отключён. Прямой JDBC остаётся только у singleton fence на выделенном соединении. Backend упаковывает production UI в `build/libs/plugin-quiz.jar`. Описание реализации и оставшиеся PostgreSQL native queries: [архитектура](../docs/architecture.md), настройки и безопасность: [эксплуатация](../docs/operations.md).

Из этой директории:

```sh
./gradlew clean check bootJar
```

Windows: `gradlew.bat`. `check` включает Java unit/security, frontend/contract checks и реальные PostgreSQL Testcontainers; требуется Docker. Для входящего в `check` browser integration нужны Chrome, `node` в PATH и OpenSSL (в Windows — Git for Windows). Отдельный `./gradlew test` исключает postgres-tagged suites и не заменяет полную проверку. [Prerequisites, покрытие и результаты](../docs/testing.md).

Java SDK загружается из GitHub Packages: `GITHUB_ACTOR`/`GITHUB_USERNAME` и `GITHUB_TOKEN` с `read:packages`, либо private `gpr.user`/`gpr.key` в Gradle user home. Не передавать секреты в CLI или tracked properties. Workflow должен иметь доступ к пакету. Node 24.22.1 загружается Gradle; frontend SDK находится в [GitHub Packages](../frontend/README.md), внешние SDK checkouts для сборки не нужны.

Для development PostgreSQL создайте password files вне Git и задайте `QUIZ_DEV_MIGRATION_PASSWORD_FILE`, `QUIZ_DEV_APP_PASSWORD_FILE`, затем:

```sh
docker compose -f ../dev/compose.yml up -d
```

DB слушает localhost:55432; runtime `quiz_app` без DDL, миграции выполняет `quiz_migrator`. Init выполняется только для нового volume; смена password file не ротирует пароль существующей DB. Dev superuser не является образцом production role. Не использовать таблицы/БД Manager или Meet.

После задания обязательных runtime properties из [operations.md](../docs/operations.md) можно выполнить `./gradlew bootRun` или `java -jar build/libs/plugin-quiz.jar`. Control listener включается отдельно только с защищённым ingress. Production provisioning и TLS: [deployer](https://github.com/dwspurpleteam/deployer/blob/feature/42/quiz-deployment/docs/quiz-deployment.md).
