# Закреплённый frontend SDK

`secure-launch-sdk-0.1.0-build.27.1.tgz` — опубликованный branch artifact общего frontend SDK, а не локальная замена его API. Он подключён через `file:` dependency и npm lockfile; Meet использует тот же tarball.

| Поле | Значение |
|---|---|
| Пакет | `@dwspurpleteam/plugin-frontend-sdk-feature-42-secure-launch-contract-0.1.0` |
| Версия | `0.1.0-build.27.1` |
| Source | `c05d5f44d7a03be8b3e7bfe707dcab94a580537e` |
| SHA-256 | `150affbd831c73328ac09fbecf295d0e26e2b47c283025e6318881d3551e3db9` |

SDK предоставляет secure context v2 и сохраняет legacy `getLaunchParams()`. При обновлении требуется новый уникальный опубликованный artifact, совпадающий hash у Meet/Quiz и актуальный lockfile; перепубликация содержимого под прежней версией недопустима. Проверить локальный файл можно через `sha256sum secure-launch-sdk-0.1.0-build.27.1.tgz` или PowerShell `Get-FileHash`.

Публичный API/сборка/тесты: [frontend-sdk README](https://github.com/dwspurpleteam/frontend-sdk/blob/feature/42/secure-launch-contract/README.md). Границы проверки транспорта и настоящего host: [тестирование Quiz](../../docs/testing.md).
