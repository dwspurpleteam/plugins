# Implementation progress E2-E11

Current stage: E10 packaging/deployer and remaining UI acceptance. E8 and E9 code is saved and locally verified.
E0/E1/EXT-03 remain accepted. E2-E7 code is implemented; platform gates below remain open.

## Saved repositories
- Plugins feature/42/plugin-quiz-backend: E7 hardening/browser evidence83e29204801f7562c36ddb2adab72d4e059b370d;
  earlier authoring/manual/answers b76cf52, projections b89ab44, SSE abf016c, UI e168501.
  E8 saved1493ddbd, E9 savedc7ddb9390605903c80e6feb965ad303971ffb58d. CI48734326067 and48736383682 PASS.
- Meet feature/42/quiz-host-backend:476db0dace4abdfcedb3b2022636f3d952caa0c4.
  Backend CI48739412129 and frontend CI48739412119 PASS (actual TCP source ACL added). Bootstrap iframe activation binding fixed.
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
- E9 lifecycle,24h retention, diagnostics/limits and operations runbook implemented in c7ddb93.
  Isolated packaged JVM SIGKILL restart8.484s and pg_dump/restore9.188s PASS with same keys,
  preserved answer/receipt and actual Java SDK over TLS. Meet/StreamAPI are fixtures; platform gate remains.
- E8 timed platform browser checks and full E7 scenario matrix remain open; fixtures do not close these gates.
- Deployer original branch dev edfaed5e has user changes in attendance vars/docs; preserve them.
- Temporary meet-quiz-e7 registration removed by git, residual files remain. Recursive cleanup was rejected
  by automatic tool policy; do not bypass restrictions or touch the original Meet checkout.
- No production deployment. Continue through E11 under current user authorization.

E8 saved1493ddbd8e176305601cf535548b6c3e8c26b777; CI48734326067 PASS. E9 in progress: V5 diagnostics, durable STOPPED/null-room lifecycle observer and24h cleanup implemented; actual PostgreSQL retention test PASS (caught/fixed selection-option FK deletion order). SDK callback DB-failure recovery, limits and metric gauges added. Full local check+bootJar PASS before final transient-503 receipt regression; final timer transient503 receipt/recovery test PASS. Operations runbook added; process-kill/restore exercise and full platform load remain unverified.

Next: process restart/restore and remaining E9 validation, then E10 Docker/manifest/deployer isolation, E11 platform/load acceptance. Existing acceptance gates are still open; do not mark E9 fully accepted from fixtures alone.

E10 in progress: non-root pinned Java25 Docker image, Registry1.1 manifest (contract test PASS),
branch artifact image workflow; disabled Deployer feature/42/quiz-deployment with scoped TLS networks,
least-privilege PostgreSQL roles, private Manager/Meet overlays and public deny. Network exercise PASS;
now checking identical non-root/cap-drop proxy settings. No actual Manager application delivery yet.
Next: save packaging/deployer, check published image CI; fix confirmed authoring ID preservation on deletion,
expand browser coverage and run available E11 evidence/load. Preserve user attendance/Meet changes.

Network smoke repeated with UID101, read-only filesystem, dropped capabilities and no-new-privileges: PASS.
Restart8.765s, isolated restore9.766s; private control wrong-source403, public control401,
normalized/case-variant public Meet service paths404. No host ports or secret log matches.

E10 packaging savedaf0c50d27aa27740f5c0d3767b35799b10289dd0, CI48742295517 check+image PASS,
GHCR image digestsha256:d850b9ff84ef0b55a4a4cc7c510bbd65e98edd602ba4d6d9725b7d60d2867763.
Deployer disabled configuration saved1a86550e122913ef54b545f3a51efc131c15d6dd.
E10 editor correction: IDs now follow surviving objects through deletion/reordering, imports discard IDs;
late import/editor completions cannot reopen a cancelled operation.24 frontend tests/build PASS.
Expanded actual browser/REST/PG test PASS: import, library create/edit, server ID retention after deletion,
new run from template, countdown, automatic QUESTION finish, results and expiration history.
Actual Manager612e028 image reaches private TLS ingress; found null initialContext seed incompatibility.
Minimal Quiz receiver/schema fix and actual Manager smoke are in progress. Existing Deployer Manager
73f132f has no deactivate API; Quiz deployment must pin agreed Manager612e028 without source changes.

Actual Manager application gate (isolated topology) PASS after null/absent initialContext compatibility fix:
image612e028c43dcb23dad85f1f470306d19565dd0b9 resolves Registry fixture manifest, activates
Quiz over CA/hostname-validated private HTTPS, and deactivates after restore. Wrong-source403/public401.
Real Java SDK over TLS, SIGKILL restart9.094s and backup restore12.563s, answer and receipt retained.
Meet/Registry/StreamAPI peers are fixtures, so full platform gate remains open.25 frontend tests PASS;
ControlSecurityTest PASS. Published Quizaf0c50d image verified by pull; newer fix image awaits CI.
Next:300-stream/10x30 real HTTP+PG fixture capacity regression, full checks, requirement evidence matrix.

E11 available local evidence: full check+bootJar PASS (26 Java unit,11 PostgreSQL/integration,
26 frontend tests, opaque Chrome browser expanded import/library/editor/timer flow).
10calls x30 subjects with300 SSE and300 answer+300 replay requests passed actual HTTP/PG correctness.
Found/fixed Tomcat256<300 connection limit (now1024; accept backlog512); found send queue closed121
healthy streams under burst (now retains bounded dirty flags and defers until next100ms tick).
Found concurrent servlet recycled response exception during cleanup; close remains idempotent.
Added missing REQ-025 fixed metadata audit after committed transitions/outcomes; rollback and secret
redaction unit passed. Added safe server fieldErrors and localized authoring validation labels.
Measured fixture submit/ACK p50=1648,p95=2550,p99=2902,max=3024ms with audit,
1530 verifier calls incl reauth, no positive cache. Host Windows/JDK25.0.1, Docker18CPU/16.6GB RAM.
This is not commit-to-browser or full Quiz->Meet->Redis/Mongo/LiveKit/Manager measurement.
Full-platform load and stage gates remain open. Raw CI load evidence will be an artifact.
Manager-compatible image60dfa324 available/CI48743869035 PASS, deployer pin78006113 disabled.
Next: retain final audit/validation/capacity changes, check CI, expand role/revoke/SSE fallback browser
checks and finish remaining E11 evidence. Do not mark the entire project accepted.

Final targeted authoring ProblemDetail test PASS (safe field path, no reflected input);
27 frontend/contract tests PASS. Full unit/PG/check/packaging already passed before these added tests.
