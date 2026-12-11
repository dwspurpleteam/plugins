# Прогресс E2–E7

Текущий этап: E2, завершение EXT-01 → EXT-02. E0/E1/EXT-03 приняты, не перерабатываются.

- SDK `feature/42/secure-launch-contract`, `b03ba796dfff7c99868fb5fd351963de150e954a`:
  getLaunchContext/refresh, configured HTTPS origin, independent crypto256 requestId/nonce,
  transfer MessagePort в parent по exact origin; ответы window не используются для credentials.
  Correlation/version/activation/expiry и стабильность binding при refresh; cleanup/destroy/pending cap32.
  19 тестов PASS, tsc PASS. Ubuntu build/publication CI запущен, pin артефакта ожидается.
- В процессе: EXT-02 на Meet `feature/42/quiz-host-backend`, рабочая копия `../meet-quiz-e2`.
  В основной копии Meet сохранены пользовательские изменения документов и исходная ветка.
- Plugins `feature/42/plugin-quiz-backend`, база `4f3697b`; Java/E3–E7 пока не реализованы.
- Следующий шаг: получить versioned branch SDK package из CI, подключить host bridge с port-only
  ответами, current iframe/room/SID/activation guards, stale-response rejection, security tests.
- Gates: private ingress/TLS/реальный стенд всё ещё не проверены; E2 не закрыт.
