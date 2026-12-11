# Прогресс E2–E7

Текущий этап: E2, завершение EXT-01 → EXT-02. E0/E1/EXT-03 приняты, не перерабатываются.

- SDK `feature/42/secure-launch-contract`, `b03ba796dfff7c99868fb5fd351963de150e954a`:
  getLaunchContext/refresh, configured HTTPS origin, independent crypto256 requestId/nonce,
  transfer MessagePort в parent по exact origin; ответы window не используются для credentials.
  Correlation/version/activation/expiry и стабильность binding при refresh; cleanup/destroy/pending cap32.
  19 тестов PASS, tsc PASS. Ubuntu build/publication CI48680800272 PASS, артефакт закреплён ниже.
- EXT-02 код: Meet `bebec0ec61b67f2ad2e42a1701d9ca1675eb2747`, рабочая копия `../meet-quiz-e2`.
  Port-only responses, opaque-origin + exact iframe source, quiz activation/SID/session checks,
  current-context guards, pending cap32, load/destroy disposal. 15 targeted Chrome tests PASS,
  lib/spec tsc PASS, production shared-components build PASS, component ESLint PASS.
  Ubuntu frontend CI48682327855 PASS: frozen install, typings/lib/app production build,
  полный frontend unit suite. Реальный host+SDK browser E2E ещё не проверен.
  Meet backend CI48682327783 PASS (build/types/lint/unit/dedicated integration).
  SDK artifact: 0.1.0-build.22.1, опубликован CI run48680800272; tarball в Meet vendor,
  SHA256 ed7a4b7a108af50732f3dba3c6dcef6b51ea9d7b5fc7faf2242b5c8766343edf.
  Последующий SDK test/docs commit27791d0 не меняет runtime artifact.
  В основной копии Meet сохранены пользовательские изменения документов и исходная ветка.
- Plugins `feature/42/plugin-quiz-backend`: Java LaunchPrincipal/MeetContextClient в работе,
  scoped HTTPS verify/no redirects/no cache/expiry+activation validation и Micrometer.
  Тест standalone client и полный локальный gradlew test PASS. Java-код сохранён в61609a2;
  CI plugins48682737895 остановился до компиляции: Maven Central HTTP429 на зависимости;
  rerun через connector запрещён GitHub403 (нет Actions write). Это внешний gate, не PASS.
  Filter/SecurityFilterChain integration ещё не реализованы,
  endpoints остаются закрытыми. Activation/control/SDK/roster и E3–E7 пока не реализованы.
- Следующий шаг: подключить Java
  LaunchAuthenticationFilter/SecurityFilterChain с обязательным activation/room/call path binding,
  CORS и HTTPS integration tests. Не открывать несуществующие endpoints или control.
- Meet CI commit a9704ce1b5d0458220cb66f82755331a5257ff22. Lockfile override закрепляет SDK
  для app и shared-components peer без обращения к недоступной canonical pre-release версии.
- Gates: private ingress/TLS/реальный стенд всё ещё не проверены; E2 не закрыт.
  Временный Meet worktree удаляется после push; продолжать из сохранённой ветки, не полагаться
  на наличие каталога `meet-quiz-e2`. Пользовательская основная копия Meet не изменялась.

Проверяемые ссылки: https://github.com/dwspurpleteam/openvidu-meet/actions/runs/48682327855,
https://github.com/dwspurpleteam/openvidu-meet/actions/runs/48682327783,
https://github.com/dwspurpleteam/frontend-sdk/actions/runs/48680800272.
После проверки CI продолжать Java security wiring, затем activation/SDK/roster и только далее
E3–E7. Новые Java-классы пока не зарегистрированы в production security chain;
существующий deny-all защищает ещё не реализованные endpoints. Это незавершённый E2.
