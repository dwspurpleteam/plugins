# Implementation progress E2-E11

Current stage: E9. E8 backend timers + countdown are implemented and locally verified.
E0/E1/EXT-03 remain accepted. E2-E7 code is implemented; platform gates below remain open.

## Saved repositories
- Plugins feature/42/plugin-quiz-backend: E7 hardening/browser evidence83e29204801f7562c36ddb2adab72d4e059b370d;
  earlier authoring/manual/answers b76cf52, projections b89ab44, SSE abf016c, UI e168501.
  Next commit saves E8 (shared deadlines, worker, controlled-time tests and countdown).
- Meet feature/42/quiz-host-backend:29a298666bdbba0b4aa4b745d0486ac10e336421.
  Backend CI48694454724 and frontend CI48694454753 PASS. Bootstrap iframe activation binding fixed.
  Original local Meet checkout remains fix/plugin-report-downloads with user document changes untouched.
- frontend-sdk feature/42/secure-launch-contract:27791d009be70cc4d328ad8048d4ef203439316f.
  Runtime b03ba796dfff7c99868fb5fd351963de150e954a; published branch artifact0.1.0-build.22.1.
  Identical vendor tarball in Quiz/Meet, SHA256 ed7a4b7a108af50732f3dba3c6dcef6b51ea9d7b5fc7faf2242b5c8766343edf.

## Verified locally
- Java security/TLS, actual Java SDK fixture, registry/generation guards, AES-GCM/AAD and persisted key rotation.
- Actual PostgreSQL: authoring/library/snapshots/receipts,30 parallel subjects, same-revision conflict,
  moderator races,10 answer/close races, no-change rule, early finish, grading/reveal/history/cancellation.
- Actual random-port REST/SSE and two independent opaque sandbox Chrome contexts with published SDK.
  HTTP snapshots/events checked against JSON contracts. Meet verification/host in this test are fixtures,
  not deployed platform acceptance. UI role/quiz remount, scoped late responses, immediate denial reset,
  unresolved mutation request IDs, selection revision reconciliation and CLOSE/FINISH ordering hardened.
- E8: GLOBAL/QUESTION/MANUAL, shared catch-up before guards, commit-before-rejection, original timeline,
  persisted cohort before fresh roster, exclusion at deadline, blocked answer past deadline,
  worker/request/manual-close races and idempotent sweeps. Clock is controlled in PG tests.
- Latest full gradlew check bootJar PASS,21 frontend/contract tests PASS, production build PASS.
  Plugins CI48695080686 PASS at e168501; subsequent commit CI must be checked read-only.

## Open gates and next work
- E2/E10 Manager-exclusive private control ingress/TLS topology + deployer acceptance; real Meet/Manager/
  Redis/Mongo/LiveKit/SDK end-to-end and full verification-chain load measurements not performed.
  Control listener is separately source-ACL protected and DISABLED by default; public /control denied.
- E9 independent lifecycle polling for STOPPED/null-room tombstones and24h batched cleanup not yet implemented.
  Existing active SDK reconciliation stops on deactivation, so durable polling is the immediate next task.
  Also recovery diagnostics/metrics/limits/runbook; then E10 packaging/deployer and E11 acceptance/load.
- E8 timed platform browser checks and full E7 scenario matrix remain open; fixtures do not close these gates.
- Deployer original branch dev edfaed5e has user changes in attendance vars/docs; preserve them.
- Temporary meet-quiz-e7 registration removed by git, residual files remain. Recursive cleanup was rejected
  by automatic tool policy; do not bypass restrictions or touch the original Meet checkout.
- No production deployment. Continue through E11 under current user authorization.

E8 saved1493ddbd8e176305601cf535548b6c3e8c26b777; CI48734326067 PASS. E9 in progress: V5 diagnostics, durable STOPPED/null-room lifecycle observer and24h cleanup implemented; actual PostgreSQL retention test PASS (caught/fixed selection-option FK deletion order). SDK callback DB-failure recovery, limits and metric gauges added. Full local check+bootJar PASS before final transient-503 receipt regression; final timer transient503 receipt/recovery test PASS. Operations runbook added; process-kill/restore exercise and full platform load remain unverified.

Next: process restart/restore and remaining E9 validation, then E10 Docker/manifest/deployer isolation, E11 platform/load acceptance. Existing acceptance gates are still open; do not mark E9 fully accepted from fixtures alone.
