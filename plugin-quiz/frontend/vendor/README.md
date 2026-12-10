`dwspurpleteam-plugin-frontend-sdk-0.1.0.tgz` — настоящий frontend SDK из
`dwspurpleteam/frontend-sdk`, `dev@bc56d30759459cf86d1ba6854939bb951ad22c4c`.
Метаданные upstream всё ещё 0.1.0; идентификатор поставки — commit + integrity в package-lock.json.
Публичный package entry point используется без Vite/TypeScript source aliases.

Воспроизведение из `plugin-quiz`: `node scripts/package-frontend-sdk.mjs`.
Нужны Git, tar, npm и доступ к репозиторию. Опциональный первый аргумент — локальный
object repository; архивируется только указанный commit, рабочие файлы не читаются.
Все девять upstream-тестов запускаются обычным `npm test`, без исключений.
В disposable checkout исправляется только запуск TypeScript compiler
через Node для Windows; runtime sources не меняются. Ничего не публикуется.

Это разрешённая промежуточная E1 поставка legacy getLaunchParams. Secure getLaunchContext
будет выпущен и закреплён в E2/EXT-01. Приложение E1 не открывает demo/static через HTTP.
