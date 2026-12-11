# Implementation progress E2-E7

Current work: E7 SSE and frontend integration; E6 query slice tested locally. E2 integration gates remain open;
independent E3-E5 backend slices are implemented and locally tested, not a platform acceptance.

- frontend-sdk `feature/42/secure-launch-contract`: runtime b03ba796dfff7c99868fb5fd351963de150e954a,
  HEAD 27791d0. Secure MessageChannel transport, refresh and disposal: 19 tests + build PASS.
  Publication CI48680800272 PASS. Branch package 0.1.0-build.22.1;
  SHA256 ed7a4b7a108af50732f3dba3c6dcef6b51ea9d7b5fc7faf2242b5c8766343edf.
- Meet `feature/42/quiz-host-backend`: a9704ce1b5d0458220cb66f82755331a5257ff22.
  EXT-02 runtime bebec0ec61b67f2ad2e42a1701d9ca1675eb2747; exact iframe/source/null-origin,
  private port replies and context-change guards. 15 targeted Chrome tests, types/build PASS.
  Full frontend CI48682327855 and backend CI48682327783 PASS. Temporary worktree removed;
  original Meet branch and user document changes untouched.
- Plugins `feature/42/plugin-quiz-backend`: security 55d9d56, activation/AES-GCM 96411f7,
  real Java SDK/registry/roster/private control listener 65a6b5f, domain/parser/V3 68d80ed.
  Authoring/library, receipts, manual commands, answers and cancellation: b76cf52.
  Authentication verifies Meet on every request; HTTPS CA/hostname validation, no positive cache.
  Public control remains denied; separate source-ACL private listener disabled by default.
  Real SDK gRPC fixture, TLS fixture, security unit tests and PostgreSQL migration/runtime tests PASS.
- E3-E5 slice: room library and independent run snapshots; partial DRAFT/full READY;
  optimistic versions/receipts; START/CLOSE/NEXT/FINISH; stable-subject answers/replacements,
  cohort admission and cancellation on stop/confirmed call end. Timed START explicitly unavailable until E8.
  Full local `gradlew test postgresTest` PASS. Additional actual PostgreSQL tests PASS:
  30 concurrent subjects, two replacement requests sharing a revision, two moderator close commands,
  duplicate ACK after close/completion, no-change rule and early finish preserving unopened questions.

Pending gates: Manager-exclusive private ingress/TLS topology + deployer acceptance;
real host/browser/Manager/SDK end-to-end integration; persisted credential rotation exercise;
Java CI for b89ab44 PASS: https://github.com/dwspurpleteam/plugins/actions/runs/48692356196. Earlier Maven429/rerun403 required no bypass.
No bypass is used. Remote verification remains pending until a subsequent read-only CI check.
E2 is not complete. E3-E5 acceptance matrices need further coverage (including answer/close race).
E6/E7 are not complete; frontend still needs production backend integration.

Next step: implement repeatable-read role-specific state/results/history, privacy and grading tests;
then after-commit SSE and existing UI integration. Continue through E7, no E8 work/deployment.

E6 query slice: separate participant/moderator records, read-only REPEATABLE READ, safe current question/history pagination, exact/partial/ungraded grading, half-up percentages and compact moderator statistics. Full local test + postgresTest PASS, including role/reveal matrix and no cross-participant version leak. Further cancellation/history/race and real HTTP coverage remains to extend. Added grant expiry guard after acquiring activation lock.

E7 SSE backend: after-commit notifications, own-subject routing, separate per-stream sequence, coalescing100ms, 512 total/4 per subject, bounded send/auth pools, expiry/fence closure and re-verification within15s. Real random-port HTTP streaming + PostgreSQL test PASS (routing, rollback, revoked grant, expiry, fence, cleanup). Full suite rerun in progress. Frontend transport/UI is in progress, not yet accepted.

E7 client in progress: same published secure SDK pin, in-memory bearer REST + streaming parser, refresh/reconnect/polling/disposal, server state ordering. Existing Setup/components/styles reused for production authoring/library/manual runtime/own answers/stats/results/history. Demo now requires explicit demo entry and is never the default embedded adapter. Frontend18 tests + production build PASS. Browser/real-HTTP integration is running; do not mark MVP accepted yet. Meet bootstrap URL fix29a29866 pushed,10 Chrome component tests and lib tsc PASS.

Backend SSE commit abf016c pushed; full local test + postgresTest PASS after it. Additional browser harness/test and contract edge fixes are being checked and are not yet saved as a completed block. Cleanup: git removed meet-quiz-e7 worktree registration, but residual files remain; recursive cleanup was rejected by the tool automatic policy. No user Meet changes touched.

CI checks: Plugins e168501 run48695080686 PASS (before browser harness); Meet29a29866 backend48694454724 and frontend48694454753 PASS. This includes the full frontend suite/build. Further local browser harness uncovered opaque-origin module loading requirements; static GET/CORS wiring is being added and checked.

2026-12-11 continuation (scope expanded through E11): local check+bootJar PASS including real HTTP streaming, encrypted DB credential rotation and two independent sandbox browsers with published SDK/REST/SSE/PostgreSQL. Meet verification/host in that browser test are fixtures, not full platform acceptance. Confirmed and fixed stale CLOSE/FINISH UI version race. Additional UI security fixes: keyed role/quiz view, scoped late responses, immediate 401/403 invalidation, bounded unresolved request IDs retained across ambiguous retries. Targeted final HTTP/browser test and20 frontend/contract tests PASS, production build PASS. E8 TimeSource/deadline files started but not wired/tested yet.
