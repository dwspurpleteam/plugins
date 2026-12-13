# Continuation checkpoint (2026-12-13)

FINAL TECHNICAL ACCEPTANCE: mandatory1x30 PASS in push49144115903, full job151176910041;
check151175629664/image151176781266 SUCCESS. Runtime tested1a2d5be9399994fa8b89411aa4648b5afc66a289.
90 ACK+90 exact replays,30 stable SSE, three waves19.103s. Conservative acceptedAt-to-DOM upper
p50/p95/p99/max193/524/778/778ms; lower153/478/726/726ms, uncertainty max79.2ms.
Submit-to-ACK338/890/990/990ms;520 verifies15/155/237/259ms,5.78/answer. No recorded retries,
privacy/browser/stream errors. Actual native4 CPUs/16GB, Quiz1GiB. Actual full functional/reveal/timer/
role/revocation/navigation and synthetic credential/scopes gates PASS; SIGKILL6289ms. Prior actual PG
restore28007ms and unchanged Attendance regression remain valid. AC001-040 technical gates covered.

No more optimization for300 participants. Supplementary01b236f49100754992 completed900 ACK/replays,
300 stable SSE and privacy assertions, exceeded1s; numeric artifact16671355576 is the known capacity
record. Artifact download currently403, so no unverified quantiles are invented. Old Windows clock-
offset PASS claims remain invalid and do not support this acceptance.

Deployment/runtime pin a5d667b retained: production sources unchanged since2624c40, application JAR
hash verified identical through5e8504d. Subsequent commits change ONLY test harness/workflow/docs.
Local Docker engine is now unavailable (named pipe missing); do not restart user services just to
relabel the same application. Native CI supplied the mandatory full-chain proof. No merge/production
deployment performed; app/public route disabled. PR metadata updates/Meet draft transition still403;
prepared descriptions below. Source is reviewable; metadata handoff needs repository write access.
Older continuation/pending statements below are historical and superseded by this final entry.

AUTHORITATIVE scope update from user13.12: AC020 requires ONE real call with30 participants, <=1s.
10x30 is supplementary capacity characterization, NOT a release requirement. Stop further production
optimization for300 users. Existing harness defaults to1 call; optional argument10 retains supplementary
coverage and reports its latency without asserting the1s single-call target. All security/receipt/SSE
assertions remain. No production code/architecture/dependency changes for this update.

Latest supplementary native run01b236f push49100754992 completed all measured waves but failed the
old1s assertion. Safe numeric report is in its quiz-platform-load artifact. This is a known300-user
capacity limitation, not failure of the newly scoped AC020. Single-call native acceptance follows.

Current continuation entry: Plugins HEADe9b06cadac9f711f81cc3cd1ada966e858b66942, push49099395156 /
PR49099399468 FAILED during setup (see below). Next: inspect the next HEAD's ACTUAL platform job. The
private fixture reader fix passed local actual probe; strict test CA commands passed verification. Do not retry local10x30
while its authoritative clock steps backwards. No product code change since2624c40.

Latest observation:ac73 check151030480829 and image151031540370 SUCCESS; full native job151031672791
FAILED before load clients connected (see below). Do not count as a load gate.

e9 ordinary check151033800800/image151034851039 SUCCESS. Native151034977526 passed all actual
functional cases (SIGKILL6984ms), synthetic/isolation/scopes, and connected the real load clients.
Setup then hit the existing Meet apiLimiter500/min during the second290-context issuance pass,
before the measured waves. Native setup is faster than the earlier Windows runs. Reused the existing
finite35x2s429 setup wait for those two grant-issuance loops; no API key bypass, quota/env/source change,
no extra answer/5xx retry budget. Measurement still starts AFTER preparation. Keep unknown latency open.
Early failures now replace stale .load-result with sanitized numeric FAIL metrics; detailed exception
stays only in private .load-failure. A full900-sample report remains intact if only the final gate fails.

ac73 native actual functional matrix PASS (SIGKILL11369ms) AND minimal synthetic/scopes/foreign grant/
activation smoke PASS after the UID fix. Load then failed before connecting LiveKit peers: LivekitClient
undefined. The fixture selected an arbitrary livekit-client.umd.* file, also matching the neighboring
2MB .js.map; only the594675-byte .umd.js is executable. Fixed to that exact pinned2.22.3 JavaScript path,
with a file check/printed basename. No application, SDK, business traffic or assertion change. Next HEAD
must run the actual load beyond peer setup; prior functional/security/native evidence remains valid.

Previous5e check151027389201 and image151028364300 SUCCESS; full native job151028471699
FAILED after functional PASS, before load (see next paragraph). Published image digestsha256:6ff06b19dca7a4c989b3db80b6c12a094d6e3276ed633279b96169c279dc7f91.
Only completed-job logs are available through the connector; inspect the full result, not a skipped job.

5e strict TLS/readiness/provisioning and actual9-mode functional browser matrix PASS on native Linux;
SIGKILL receipt recovery9392ms. Synthetic service calls then failed because the Manager image's UID
could not traverse the runner's0700 scratch mount to read curl config. Fixed ONLY this test helper:
use the creating host UID/GID on POSIX (Windows reader0:0), mode0600 config, and individual read-only
request/CA file mounts instead of mounting the entire private scratch. No credential appears in CLI,
no permissions broadened, no production user/authorization/assertion change. Run the next HEAD CI to
complete synthetic/load gates; current39 functional/security AC evidence remains valid.

Runtime/deployer candidate a5d667bf16c1f4228a5131a73f5739840063bbe9 is published and installed on the
retained local stage; digeste8d9991a7065c5f892b73b50c7dc1873c24d45981839901de3bfe6625f0bd69d;
application.jar ea640fd61c7cd901b21d69120b5f9eb3a3053298579d52194f6723d216133282 matches2624c40.
Deployer9aaffc0340b07dc879095ffe051bdf0149041096 pins it; app/route DISABLED. Probe/control/SDK smoke
PASS after primary+canonical control-sidecar replacement. Existing restored DB/keys retained.

Remaining mandatory work: native Linux AC020, any evidence-based minimal fix if it fails; then final
runtime/deployer/pins/REQ/E11 status and CI confirmation. PR descriptions are prepared below; posting
and Meet draft transition remain403, as does official Actions rerun. Protected sources/SDK unchanged.
Do not merge/deploy production or delete user changes. Temporary scripts/__pycache__ remains untracked:
earlier automatic cleanup approval was rejected (blocked by policy); no alternate deletion attempted.

## Review handoff metadata (prepared; connector writes return403)

Existing PRs stay open in their original branches. The following text is ready to apply when repository
write access is available; it has NOT been posted. Meet PR21 is still draft. No permission workaround,
merge or production deployment was performed. Exact current validation/gates are in this checkpoint
and integration-pins.json; historical checkpoints below are not current status.

| PR | Proposed title | Proposed description |
|---|---|---|
| plugins11 | Complete Quiz with generic secure launch v2 and platform acceptance | Implements the Quiz product with local QuizAccessPolicy, existing PostgreSQL V1–V5, templates/import/export, receipts/concurrency, grading/reveal, timers, SSE and recovery/retention. Adapts the existing integration to generic platform facts and activation-bound roster/lifecycle; no protected platform source changes. Real functional/security/probe/legacy Attendance and backup/restore evidence, exact image/SDK pins and AC020 status are recorded in plugin-quiz/docs/implementation-progress.md. Branch publication only; no production deployment. |
| openvidu-meet21 | Provide generic plugin launch, scoped grants and activation-bound platform facts | Removes Quiz business rules from production Meet. Reuses current room-member/revocation/LiveKit/Manager checks and opaque grants; adds per-plugin credential/scopes/audience/selection binding and owned activation-based roster/lifecycle, including STOPPED. The existing iframe bridge gains trusted-entry/document proof against navigation and sibling spoof while preserving legacy launch. Uses the same published SDK build27.1 as Quiz. Backend/frontend/lint and all current Meet workflows pass; real Quiz/probe/Attendance validation is linked from the Quiz progress document. |
| frontend-sdk3 | Add generic secure launch v2 with document and plugin binding | Provides generic platform facts and trusted API destination over the existing MessageChannel transport, preserving flat options and legacy getLaunchParams. Validates plugin/activation/destination and immutable refresh bindings, correlation/nonces/expiry and cleanup. No Quiz-specific types, permissions, paths or errors; no parallel v1 negotiation.21 SDK tests/build pass. Meet and Quiz vendor the identical published build27.1 tarball, SHA256150affbd831c73328ac09fbecf295d0e26e2b47c283025e6318881d3551e3db9. |
| deployer110 | Provision disabled Quiz app with generic integration and private ingress | Supplies disabled one-replica Quiz provisioning, PostgreSQL TLS/least privilege, encryption keys, separate scoped Meet service credential, Manager-exclusive control TLS and actual TCP-source restrictions, public deny/SSE routes and immutable image pins. Reuses existing networks/proxies/services; changes neither protected sources nor Attendance. Runbook records real isolated stage evidence and remaining gates. App/public route remain disabled; no production deployment. |

## Current checkpoint

- a5d667b full Linux job151024776341 passed dependency provisioning after the TCP fix, then timed out
  before HTTP readiness. Reproduced its TLS prerequisite locally with VERIFY_X509_STRICT: the old test
  CA lacked CA keyUsage, rejected by newer Python defaults. Fixed ONLY ephemeral harness CA/leaf profiles
  (critical basicConstraints/keyUsage, SKI/AKI, serverAuth), added strict OpenSSL hostname/purpose verify
  before Docker startup and explicit strict Python checks. No relaxed validation or production CA change.
  Wait now preserves the redacted last transport exception instead of hiding the cause until timeout.
- Deployer9aaffc0340b07dc879095ffe051bdf0149041096 pushed with published a5d667b candidate, disabled app/
  route and corrected real-vs-fixture evidence. Image digestsha256:e8d9991a7065c5f892b73b50c7dc1873c24d45981839901de3bfe6625f0bd69d.
  Local primary aligned to a5d667b, original DB/keys1GiB70% retained; canonical nginx1.28.2-alpine control
  sidecar recreated. Actual probe/control/SDK/credential-isolation smoke PASS after replacement.
  application.jar SHA256ea640fd61c7cd901b21d69120b5f9eb3a3053298579d52194f6723d216133282 is identical
  in2624c40/f33f1e0/a5d667b; no need to repeat unchanged functional/storage acceptance solely for labels.

- 2ea70a6 push49095923669 failed BEFORE tests: Maven Central returned429 for a locked Spring POM;
  no dependency/version change. Official failed-job rerun403 (Actions write permission unavailable).
  Removed the introduced diff-selector/output machinery: every push candidate on this feature branch
  now runs the full native platform job AFTER its check/image. A doc-only push following a failed source
  push must not silently skip acceptance. This supersedes older doc-only skip statements below.
  No alternate credentials/API or permission bypass; ordinary authorized source commits/pushes continue.

- f33 Linux full job151022175047 actually started (4 CPUs/16GB), then failed during fresh PG bootstrap,
  before any browser/load scenario: Unix-socket pg_isready accepted the image's temporary init server;
  it stopped before the first provisioning SQL. Fixed the existing wait to probe127.0.0.1 TCP, enabled
  only by the final PostgreSQL server. No database/application behavior or product source changed.
  Ordinary check151021008011 and image151022021790 SUCCESS; full gate is NOT passed. Next native
  candidate must continue beyond provisioning. The old local prepared stage is retained unchanged.

- implementation-plan now records E2–E10 completed and39 functional/security/correctness AC rows PASS
  by named layered suites plus actual platform boundaries. AC020 stays OPEN, not backfilled from a
  fixture or stale clock offset. E11's all-AC/load/PR-handoff boxes remain open until their actual gates.
  E0/E1 and normative product/business contracts were not rewritten. load-test-plan explicitly invalidates
  historical latency PASS claims while preserving correctness, resource and bounded-retry observations.
- Corrected native candidate f33f1e0b325d0895ebebfabe3ba28e7da8e393f7 push49095360495 / PR49095367675
  is running. Inspect full job after its image is actually published. All runtime production files remain
  identical to2624c40; intervening changes are test observer, pipeline, pins and documentation only.

- Inspected actual Linux CI logs:5182f74 ordinary check/image SUCCESS, but full platform job SKIPPED.
  Selector invoked rg, absent on the hosted runner; inside shell if its failure yielded a false condition.
  Fixed selection to stock git + shell variable (git errors now fail the step). No platform acceptance
  is claimed for5182 or0dd51af. Next push must show a RUNNING platform-acceptance job, not just green CI.

- Final log scan:305 known credentials (including saved primary test JWTs) against9 application/proxy
  logs: zero known-secret matches and zero Bearer dumps. Actual functional/probe checks above remain PASS.
- Native Linux gate5182f7431817bb75037a0e9c0efbb846156cdbaf is running in push49094867432;
  PR49094872999. Current ordinary checks and image publication precede the full platform job.
  Local observer confirmed an authoritative PG backwards step270.052ms at probe228, so no additional
  local load rerun is useful until clock behavior is stable. Shared VM clock/user containers untouched.
- Removed duplicate default image SHAs from platform-smoke.py: defaults now read the existing
  integration-pins.json; explicit CLI overrides remain. Pins currently reference published2624c40
  (functional/security verified, latency pending), not the older2221 UI. Updating pins later is a
  documentation/config-data change and does not repeat the expensive native platform job.

- Final2624c40 actual functional suite PASS:9 timer/reveal combinations, local Continue (unchanged
  controlVersion/questionId), production UI/export, replacement/replay, NEVER privacy, navigation,
  role changes/revocation/deactivation. Actual SIGKILL receipt recovery8900ms. Final synthetic probe
  PASS: same-origin different-prefix plugin, current SDK refresh, foreign grants/activations and scopes.
- Local load measurement is NOT accepted: browser nginx clock echo stepped backwards416ms; direct
  PostgreSQL clock observer independently stepped backwards270.052ms at probe228. A separate40s
  server-side PG sample window was monotonic, so the clock issue is intermittent. No latency PASS
  is claimed from those runs. Removed the test nginx endpoint entirely. The observer now uses a
  persistent read-only psql SELECT clock_timestamp() on the EXISTING owned test PG; this is the same
  authoritative source used by acceptedAt, with browser monotonic causal brackets and explicit bounds.
- Continue mandatory load acceptance on native Linux in a branch-only job of the EXISTING Quiz workflow.
  It reuses the published images, same functional/probe/load scripts, pinned deployer/StreamAPI sources
  and existing LiveKit2.22.3 test asset. No production service/infra or protected source changes. The job
  runs after normal checks/image publication; documentation-only follow-ups skip the expensive gate.
  Only numeric load JSON is uploaded, never scratch settings/env/keys/tokens. No host/VM clock changes
  or Docker restarts that could affect the user's other containers were performed.

- Causal sampler's first full launch stopped BEFORE any answer wave: browser Response.ok was
  accidentally called as a Playwright method. Fixed the test-only property check; executed the exact
  startClock/stopClock helper in an opaque sandbox (37 valid monotonic probes). No load success claimed.
  Final actual functional matrix2624c40 is now running first; precise clean load follows it, never concurrently.

- The independent snapshot-request bound run completed900/900 and stable300 SSE, but its conservative
  upper p95=1538/max1759ms includes the GET authorization duration again. It does NOT prove actual
  latency above1s; it cannot close the gate either.64 transient503 recovered. No production optimization
  is justified solely by that loose bound. Async response parsing during browser teardown now records
  real errors while open and does not mask the final assertion when the browser is intentionally closed.
- Clock echo sanity check also shows different VM wall-clock/browser monotonic rates. Final harness
  uses CAUSAL BRACKETING, not an affine offset: the existing isolated nginx echoes its kernel epoch
  every25ms during the answer burst; PostgreSQL uses the same kernel clock. For each acceptedAt, an
  earlier echo's browser request-start precedes acceptance, a later echo's response-end follows it.
  DOM performance.now minus those endpoints yields an upper/lower latency interval, with1ms timestamp
  rounding guarded explicitly. No equal clock rates, historical offset or subtraction of Windows/VM
  wall times is assumed. Backwards server timestamps/missing brackets fail the test. Clock probe RTT,
  gaps and resulting uncertainty are reported separately; authorized business traffic is unchanged.
  Added ONLY /test-clock to platform-smoke's existing test nginx, no production API/service/config.
  Same2624c40/3f918195 profile is now rerunning with this precise bound; no concurrent local suites.

- Final published Quiz2624c4085834d4f7c38f0a4f2d00c54c33daceb3 installed; push49090030535 / PR49090034526
  SUCCESS (check151004224229, image151005131658). Image digestsha256:d00a17113d8f58112761a321dfa5c75688882ea66f0249e338ef5f0d874fb9cf.
  Clean actual10x30:900 answers/900 exact replays,300 stable SSE, no privacy/browser errors;32 transient503
  recovered by existing bounded retries. ACK p50/p95/p99/max=3540/6551/7518/7658ms,9637 actual verifies,
  verify248/668/846/983ms. The initially reported aggregate213/739/914/956ms is PROVISIONAL ONLY:
  independent VM/Windows clock samples showed offset slewing after the once-per-run calibration.
  Earlier offset-calibrated latency PASS claims below are historical, NOT sufficient to close AC020.
- Corrected ONLY platform-load.mjs measurement: match each first displayed count with the actual
  production snapshot that supplied it. Bound = snapshot.serverTime - acceptedAt + monotonic browser
  GET-start-to-DOM duration, including that GET's authorization. No stale cross-clock offset is used
  for the gate; original calibration/raw wall lags remain diagnostics. This is intentionally conservative.
  Same2624c40/3f918195 profile is rerunning without concurrent local suites. No production source change.
- Final source scan:867 tracked production Meet sources, zero Quiz references; SDK production scan empty.
  Both SDK tarballs still SHA256150affbd831c73328ac09fbecf295d0e26e2b47c283025e6318881d3551e3db9.
  Protected component working trees clean; user Meet/deployer Attendance docs/vars retained untouched.

- Published21cf62f13f4dd5653bb6140e779b56fc49161a73 (fence/demo fixes) CI49024194009/49024201307 SUCCESS,
  digestsha256:ba5ade051f496ab266e4ee598f8529496fb023b2a91a03d3d446e2ffa52f5858. Installed in the same
  owned stage,1GiB/70% heap; restored DB plugin_quiz_restore_e2f5c5f0 and keys retained. Overnight services
  stayed running; test CA remains valid. Existing load rooms reused; expired primary tokens reissued normally.
-21cf62f load attempt was NOT a clean acceptance run: local PostgreSQL/browser suite was started before
  measurement ended. It accepted300 answers, then replay retries exhausted with HOST_UNAVAILABLE:
 493 transient503 retries, DOM p95=2602,max3426ms; no acceptance claimed. Proxy failures were mainly
  near the5s admission limit. Complete that local suite before the next isolated measurement; no weakened
  authorization, inflated retry budget or cache introduced to hide failure.
- FE/CON final check found the accepted Continue behavior missing in production LiveQuiz. Added only
  local feedback dismissal/waiting, no NEXT/answer command and no global state change (CON-03/DEC-06).
  Existing packaged browser regression confirms no command is emitted; actual-platform manual/reveal
  matrix now checks unchanged controlVersion/questionId after Continue. Frontend28 tests/build and
  actual HTTP/PG packaged browser suite PASS (155s). No layout redesign or API/business-layer change.
- Next mandatory steps ONLY: publish this final frontend fix; isolated10x30 with no concurrent local tests;
  final real functional/probe checks; update final pins/REQ/E11 evidence. PR metadata write remains403
  through the official connector (rechecked13.12); no alternate endpoint/permission bypass attempted.

- Actual10x30 latency gate PASSED on published Quiz2221eae + Meet3f918195,1GiB Quiz cap/70% heap:
  900 answers +900 exact replays,300 sustained SSE,98.113s/three bursts. Conservative acceptedAt-to-DOM
  p50/p95/p99/max=347/759/859/899ms (raw uncalibrated max950ms); submit-to-ACK=3705/7032/7891/8196ms.
  Verify9652 calls, p50/p95/p99/max=242/668/752/844ms;10.72 calls/answer INCLUDING replays/polls/reauth.
  All outcomes correct, no stream/privacy/browser error, no OOM. Observed RSS572MiB of1GiB during load.
  IMPORTANT availability detail: proxy recorded1800 successful answer/replay HTTP responses and44 transient
  503 (4.927–5.101s admission timeout), all successfully retried with original requestIds. Not a zero-retry
  HTTP availability claim. This is bounded backpressure; no accepted answer lost or authorization skipped.
- Final actual9 timer/reveal combinations + role/revocation/navigation + SIGKILL9223ms + synthetic probe
  PASS on2221eae. Additional FULL real-platform PG restore PASS (28007ms incl restart/SDK/new timed run):
 10 exact table fingerprints including encrypted activation credentials, answers/selections/receipts/library;
  actual Manager/Registry/LiveKit/StreamAPI remained running, SDK reconnected, new template-based START/timer
  completed. Restore used a NEW test DB on the EXISTING PG; original Quiz/Manager/Registry/Attendance data
  were never dropped. Active test DB is now plugin_quiz_restore_e2f5c5f0; private quiz.env/restore.json updated.
  Final restored activation STOPPED with call_end_confirmed_at=true; Manager STOPPED, route count0.
- Own final review found a queue/fence gap: RequestBoundary checked singleton before admission, but a
  waiting write could resume after detected fence loss. Added checks after wait and after authority/local
  binding before business handler, reusing the existing SingletonFence; no new fencing architecture.
  Negative tests cover loss while queued and during authority verification; existing resource bounds remain.
- Production opt-in demo preview was still selectable standalone. Restricted both preview branches to
  import.meta.env.DEV; packaged browser regression now asserts ?demo shows the real launch requirement.
  Local authoring/filter/Load/Stream tests + bootJar PASS for fence fix; frontend/packaged browser check running.
  Next: publish final fence/demo candidate through normal CI, confirm its actual10x30/profile and final pins.

- Corrected Quiz2221eae147bd520f84b179dc9dbd6f44c341e81c push/PR49020523510/49020530711 SUCCESS;
  full check/reproducible jar/image PASS. Published digestsha256:e29d3ce65f2a4ec6a5b7afaf6878c7bfb8b65e2061f5d4e0f1e01158e23ef880.
  Installed on owned stage, now with deployment-equivalent1GiB memory cap and70% JVM heap (earlier
  runs had no per-Quiz memory cap and50% of Docker RAM). Clean actual10x30 process49656 is RUNNING.
  Existing primary test tokens are reused only from the private scratch JSON when their expiry permits;
  actual LiveKit/Meet still authenticate/currently authorize every use. No authority result caching.
- Meet3f918195 ALL required workflows SUCCESS, including backend integration49016330437,
  frontend E2E49016330507, WC E2E49016330469, host/unit/delivery. Frontend E2E logs:413 passed,
  3 skipped,2 flaky retry successes (layout settings and screen-share mute, outside plugin integration).
  Historical prep/recording failures were not hidden or fixed by changing unrelated code.
- Additional queue security regression PASS locally: a waiting write whose access is revoked during
  admission receives403 on its actual verification AFTER release. No cached pre-queue authorization;
  existing already-authorized writes finish, read remains independently verified, Context is cleared.

- New virtual-thread candidate8339b7d36025860382aabd235bdf19cbf8a5c9c6 was NOT published:
  push/PR49019647360/49019653940 failed LoadPostgresTest HTTP status assertion (line125); other suites pass.
  Source review found admission permit released before SQL, allowing instant verifiers to flood the DB pool.
  Corrected permit lifetime to cover the WHOLE write request, preserving32-write/64-authority bounds.
  Strengthened concurrency regression:32 writes blocked inside the downstream operation still cannot
  block a fresh verified GET; queued33rd write verifies once admitted;40 denied writes do not leak permits.
  Existing LoadPostgresTest + Stream/browser + authority/filter tests + bootJar PASS locally (94s).
  Added safe status/fixed-error-code-only fixture failure diagnostics; assertions unchanged. Full CI next.
- Actual full9 timer/reveal combinations and process recovery PASS on the last published3f918195/0f8db9a;
  minimal probe repeated against3f918195 PASS, including foreign grant/roster/lifecycle and scopes.
  No new10x30 run yet for virtual threads: wait for a successfully published corrected candidate.

- Clean published3f918195/0f8db9a10x30 retry:900 ACK +900 receipt replays and all300 SSE PASS;
  latency FAILS: ACK p50/p95/p99/max=2986/6132/6957/7072ms; DOM=2659/5105/5877/6081ms.
  Verify8800/96.680s p50/p95/p99/max=263/832/1028/1224ms;9.78 calls/answer including background/replays.
  In that interval roster124 HTTP200 (p95=1768ms),4 timed-out499; lifecycle143 HTTP200. No false ENDED.
- Full actual MANUAL/QUESTION/GLOBAL x AFTER_QUESTION/AFTER_QUIZ/NEVER matrix (9 combinations) PASS
  on these published images, including change/replay/closed rejection and participant payload privacy;
  export, production UI, navigation, current role downgrade/revocation/deactivation retained. Test respects
  the existing subject rate limit with bounded429 wait. Actual SIGKILL receipt recovery9344ms PASS.
- Next concrete latency fix (Quiz only): virtual servlet threads under existing1024 HTTP/1 connection cap;
  bounded32 simultaneous WRITE verifications, finite5s admission, total authority bound64 unchanged.
  Reads/SSE can reach authority during an answer burst instead of waiting behind blocked servlet workers.
  Every request still verifies current access AFTER admission, and DB decisions/deadlines remain unchanged.
  New concurrent regression proves32 blocked writes cannot block a separately verified read, queued33rd
  write still verifies once admitted, and SecurityContext is cleaned. Authority/filter + PostgreSQL
  Stream/browser/Authoring/Timers tests + bootJar PASS (70s); existing CI full checks/publication next.
- Deployer001e2483e7dc7b9ebdf23d8c375d0834796bfbca pushed with3f918195/0f8db9a published pins, app disabled.
  Pins must move to the next published Quiz candidate after its actual run. SDK remains unchanged27.1.
- Automatic approval review rejected optional __pycache__ cleanup with 'blocked by policy'; generated
  files remain untracked and uncommitted. No alternative deletion attempted; user changes untouched.

- Latest production candidates (published, installed only on isolated stage): Meet3f918195cabedca9ed178c34b5d305edadae1784,
  digestsha256:e327632f8f7bb64a090ac0a0f435332b5e0c80c0e2c3b1e12b4178be6cbf21f2;
  Quiz0f8db9a46aac6df7d14203bd17ba6dfffb741167,
  digestsha256:5195739e05fe9dddc2f6de606a1a3b407fa6cbe3515e3e8b5b438cb18bcf16dc.
  Quiz push/PR49016329577/49016333765 SUCCESS. Meet host/unit/backend integration/delivery SUCCESS,
  general E2E still running. Last local Quiz authority + PostgreSQL/SSE/browser + bootJar PASS (70s).
- Minimal synthetic client actual-platform PASS: platform-extensibility.mjs registers probe in existing
  Registry, uses existing nginx200 health/control responses ONLY (no second production backend), opens it
  through actual Meet/Manager and published SDK27.1. Different pluginId and same-origin different-prefix,
  two fresh context grants/refresh, own verify200, cross-plugin verify404 BOTH directions, foreign roster
  and lifecycle404 using a read-scoped principal, missing roster scope403, own stopped lifecycle200.
  No platform source edit needed for probe. Source scan of production Meet/frontend SDK: no Quiz dependencies.
- Known runtime credentials/grants checked against logs of Meet/Quiz/Manager/Registry/StreamAPI/Attendance
  and all three proxies: zero matches. Package bytes still match SDK SHA256150affbd... in both consumers.
  Protected component working trees clean; Attendance diff from baseline8c6a86c empty.
- Running clean10x30 retry on exact3f918195/0f8db9a published images, without profiling/thread dumps.
  Reused dedicated dataset; previous owned Quiz activations stopped through actual Manager API; no DB deletion.
  Settings/scratch remain %TEMP%/quiz-platform-dtiu0k5p; load process31961. Profile inspectors closed.

- Diagnostic repetition on exact published2a6916a/9f8c7d1 images:900 ACK/replays and all300 SSE again
  correct, latency still FAIL. CPU profiling/thread dumps were active, so its p99/max17s is NOT a clean
  healthy baseline. Meet CPU sample180s: only8.15s idle; inclusive LiveKit SDK33.9s and Mongo27.5s;
  a burst thread dump showed58/64 HTTP workers awaiting actual authority,6 admission waiters. No observed
  DB pool saturation in the sampled dumps. Raw profiles remain outside Git in the owned scratch directory.
  Temporary Node inspector listened ONLY on container loopback and was closed after sampling.
- Next minimal correction: remove redundant PRE-membership Room SID RPC from Meet verify, retaining the
  authoritative POST-membership SID check. A unique LiveKit call SID cannot recur after replacement;
  a participant read across replacement still fails the final check. Added that race regression.
  Backend22 tests + actual Redis/Mongo integration5 + production types/lint PASS.
  Quiz keeps16 SSE workers and hard15s deadline; starts at8s (7s scheduling margin), reducing background
  authority traffic compared with the diagnostic5s start. No new cache, policy layer or weakened checks.

- Latest saved runtime: Quiz2a6916a786559c67d730fd143c54d39f579fb75a, Meet9f8c7d1a339757b24ce205b39c1942108b8fcb96,
  SDKc05d5f44 (same27.1 SHA256 in both consumers), deployerd756017039f5de1b81657264bc14e75bde647bc6.
  Quiz push/PR CI49012653088/49012660563 SUCCESS, full check + reproducible jar + published branch image.
  Quiz image digestsha256:c580ee497e4f6ae9676cfdef61537a1c543cf3fe76dff72f555fa5087a27c8f7.
- Repeated full10x30 load with Meet9f8c7d1 + locally built Quiz2a6916a source:
  all900 ACK +900 exact replays PASS; all300 streams stayed open; no browser/privacy/HTTP errors.
  ACK p50/p95/p99/max=2890/5721/6158/6267ms; conservative acceptedAt-to-DOM=1994/3795/3982/4929ms.
  Verify10680 HTTP200, p50/p95/p99/max=293/700/780/890ms;11.87 requests per answer INCLUDING periodic
  SSE rechecks, state polling and replay verification over110.144s. Healthy availability fixed; AC-020 FAILS.
  No authorization cache/fallback or weakened expiry introduced. Further profiling on exact published images pending.
- Published Quiz2a6916a installed on owned stack; actual expanded functional scenario PASS:
  production Meet/bridge/SDK, creation/answers/results, JSON export, QUESTION and GLOBAL deadlines,
  automatic next question, answer replacement/exact replay, NEVER privacy, sibling navigation/document proof,
  role upgrade/downgrade, privileged UI cleanup, membership revocation, actual deactivation.
  Actual process SIGKILL recovery9669ms; original accepted answers/receipts replay byte-equivalent after restart.
  Two-user submit-to-visible274ms is supplementary, NOT the10x30 latency gate.
- Attendance regression PASS with unchanged image8c6a86c and original SDK17.1: actual Manager activation,
  real StreamAPI join/leave, own identity via legacy getLaunchParams, CSV bytes/download, deactivation.
  Zero secure bootstrap requests, normal sandbox src URL (no srcdoc). CSV uses DOM button.click():
  Playwright coordinate click did not trigger the handler; this smoke does not certify that pointer interaction.
  No Attendance source/dependency/data changes; old owned1.0.1 container retained stopped.
- Meet9f8c7d1 full Backend Integration49012146311 SUCCESS (including S3/GCS/ABS). Earlier84cc2cf3 S3
  failure was1/186 tests: recording egress start timeout30s, unrelated to plugin changes. Earlier preparation
  font/apt failures remain historical. Current broad frontend/WC E2E still running; unit/host/delivery PASS.
- PR metadata update via GitHub connector rejected403; existing package token cannot access PR write(404).
  No merge/production deployment. PR metadata must be updated through an authorized write-capable connection;
  continue source/tests independently. Latest pins/runbook saved; application/public routing still disabled.

- Latest calibrated full-chain run:900 accepted answers +900 exact receipt replays across three waves;
  healthy-stream gate FAILED (SSE closures). ACK p50/p95/p99/max=3315/5786/6302/6420ms;
  conservative acceptedAt-to-production-moderator-DOM=2460/5132/5506/5650ms. This is NOT acceptance.
  Actual verify11389 HTTP200, p50/p95/p99/max=184/325/387/521ms. Eight SSE authority workers starting
  at10s could not recheck300 streams within the unchanged15s hard deadline under this load.
- Minimal measured correction: bounded verification concurrency64 (HTTP worker capacity),16 SSE authority
  workers, start recheck at5s; hard15s deadline/current-authority checks unchanged, no positive cache.
  Meet9f8c7d1a339757b24ce205b39c1942108b8fcb96 validates identical original/current access bindings once
  per request using the older issuance time; distinct bindings still checked independently. Both stale
  issuance-time directions tested. Targeted backend21 + actual Redis/Mongo integration5 PASS; types/lint PASS.
  Quiz MeetContextClientTest + StreamPostgresTest + bootJar PASS. New real load run pending.
- Meet9f8c7d1 delivery49012142652 SUCCESS, published digest
  sha256:1b9754454c4060b51f70332490f863831c9aeabf03e0d775a6895fc289ecbf4b (deploy skipped).
  Unit/host/backend/frontend checks PASS; broad integration/E2E still running.
- Attendance smoke uses unchanged published1.0.2 image8c6a86c7decece64778d5187e125b12b69b4e1b8
  (digest393915a8009896bbd2815672b20b9c672215113c0fd8e7b1628e7d71cc0cfe3f), original SDK17.1.
  The earlier4cf4 image is1.0.1 without SDK and cannot prove SDK regression. Its owned container/data
  retained stopped. Actual1.0.2 Manager activation and real StreamAPI join rendered; remaining assertions running.

- HEADs: Plugins0dc21661ad74d94deac0ce416682922b0bdeedb7, Meet84cc2cf3bf095800bf6039dc7c8b8f221086091e
  (latest production source remains c7fe8496; later commits add tests/docs), SDKc05d5f44, deployer4117c81.
- Plugins0dc2166 push/PR CI48852190196/48852204292 SUCCESS, including full check and branch image publication.
- Meet52c8446 backend/host/frontend/unit and frontend E2E PASS. Two external preparation failures:
  recordings(S3) job150227381966: Google Fonts inline download failed before tests;
  WC E2E job150227769556: packages.microsoft.com apt index HTTP403 before tests.
  Manual rerun rejected403: connector lacks Actions write; existing user token lacks repository admin rights.
  Meaningful generic provisioning docs updated in84cc2cf3; normal branch/PR workflows are being inspected.
- Real platform was stopped by host restart. Restarted ONLY owned quiz-platform-9f1b9cc3 containers;
  state and existing dataset reused. Its one-day test CA/leaf certificates had expired: renewed in the same
  temporary directory, retained private keys/application secrets/encryption/PG data, rebuilt test truststore,
  reloaded PG/nginx and restarted the Java clients. Restarted control TLS sidecar AFTER Quiz to rejoin its
  container network namespace. TLS/hostname validation remains enabled. No production service contacted.
- Previous completed load continuation persisted600 ACKs/600 DOM observations (two waves), then expired
  moderator grant caused401 at wave3. Raw uncalibrated observed lag p50=2179,p95=4528,p99=4894,max=5026ms;
  ACK p50=3926,p95=5684,p99=6006,max=6099ms. This is NOT a passed latency gate. Historical proxy state RTT
  p95=272ms and verify p95=232ms; further measurement needed before changing production code.
- Harness now calibrates a conservative server/browser clock-offset interval using existing serverTime;
  refreshes expired grants through actual Meet with immutable binding checks; uses concurrent exact receipt
  replays as specified by load-test-plan. No expiry extension, cached authorization or fallback permissions.
- Real role upgrade/downgrade, privileged UI cleanup, membership revocation, navigation and deactivation
  PASS on the prior actual stack. Confirmed Manager STOPPED, activation_route row count0, Quiz STOPPED with
  authoritative call_end_confirmed_at; own lifecycle200 after route removal, foreign service grant404,
  missing roster scope403, direct shared ingress with valid credential403. Pending harness changes retained.
- Current stage settings: %TEMP%/quiz-platform-dtiu0k5p/browser.json (contains ephemeral credentials; NEVER
  commit/upload it). Dedicated load rooms/members already provisioned there. Reuse this dataset.
- Attendance published image4cf4f8f263c75dc812815afbca4e36a950ba5ca5 pulled (digest
  sha256:289ced04b613791329df8d206ed63e8d96a09c564165831833d1aec043fd61a9); owned test container created with
  unchanged application/SDK, test CA and real StreamAPI target. Its actual legacy UI smoke is next.
- Next: finish calibrated10x30 run; investigate measured bottleneck if still >1s; complete remaining real
  functional/recovery/Attendance checks, source/pin audit and PR metadata. No merge/production deployment.

Earlier entries below remain historical; their pending/running labels are superseded by this checkpoint.

# Current v2 implementation checkpoint (2026-12-11)

- SDK v2 implemented and published by existing pipeline: c05d5f44d7a03be8b3e7bfe707dcab94a580537e.
  Push CI48840435618 and PR CI48840449608 SUCCESS. Published package build.27.1;
  identical vendor bytes in Meet/Quiz, SHA256150affbd831c73328ac09fbecf295d0e26e2b47c283025e6318881d3551e3db9.
  21 local SDK tests + strict type check PASS; no Quiz dependencies in production SDK.
- Meet4dbfc943d1d13fc3851f6d6fe3902ceedd8afa08 pushed to existing branch/PR21.
  Generic facts, per-plugin config/credential/scopes, grant audience and activation ownership;
  ACTIVE roster, own stopped lifecycle via unchanged Manager GET; current access checks retained.
  Secure host fetches exact registered HTML with redirect:error and installs a document proof in sandboxed srcdoc.
  Navigation to another document cannot refresh without that proof; no grant on failed fetch/CORS/redirect.
  SDK v2 request has optional documentNonce for bootstrap; host requires installed proof before issuance.
  Legacy attendance path stays unchanged. Registered HTML and its script dependencies are trusted code.
- Meet local: targeted backend19 tests PASS (scope denial added); HTTP+actual Redis/Mongo5 integration tests PASS
  (Manager/LiveKit are HTTP fixtures, NOT full platform acceptance). Backend prod/test types and lint PASS.
  Shared frontend847 tests PASS before two additional navigation tests; targeted iframe12 including those tests PASS.
  Frontend full lint PASS after fixing file padding. Full backend unit:581 PASS,6 fail in existing Windows
  project-path/system-info tests (resolves C:/Users/package.json); Linux CI still to inspect, no unrelated rewrite.
- Quiz local check+bootJar PASS:27 Java unit tests,12 PostgreSQL tests,27 frontend tests, actual Chrome
  sandbox+REST/SSE/PG browser tests; concurrency/deadline/recovery/retention retained. Host verify in those
  browser/load tests is a fixture. Load10x30/300 streams+300 answers/replays PASS, ACK p50=2275,p95=3312,
  p99=3524,max=3728ms,1530 verifier calls. NOT commit-to-browser/full-chain acceptance.
- Quiz adapters now map generic facts through local QuizAccessPolicy, require exact configured public audience,
  use activationId-based roster/lifecycle, retain V1-V5/business API/domain/Java SDK/timers/SSE/recovery.
- Deployer config/routes updated locally; app remains disabled. User attendance changes untouched.

## Actual isolated platform checkpoint (2026-12-11, subsequent to the fixture checks)

- Published Meetc7fe8496e41d3bf11d66d3ed52dbd3d2a4f02af8, digest
  sha256:ed7b7b99eacd75d22021e2cf024abcf6f34049f21ac65ae94a5fb1fd71a36bf9.
  Delivery48845086720 SUCCESS; build/push PASS, deploy explicitly SKIPPED. Scope regression19 PASS.
  Backend/frontend/unit/webcomponent/host CI PASS; broad integration/E2E still being inspected.
- Deployer a6b9135b (full exact HEAD recorded in integration pins) pushed; app/public route disabled.
  Config/proxy/deny/overlay source-image pin updated, separate service key retained; attendance user edits untouched.
- Real isolated platform is running: published Meet above, actual unchanged Manager612e028, Registrye701781,
  StreamAPI06fae98, LiveKitf08b8d3, dedicated Redis/Mongo/PG17.7/MinIO/NATS. All credentials temporary;
  only loopback HTTPS/RTC ports published. No production service contacted or deployed.
- Actual production Meet UI, actual opaque iframe bridge, SDK build27.1, real membership/activation/verify,
  Quiz create/start, speaker answer, moderator answer, aggregates and final results PASS in Chrome.
  Subsequent real same-origin sibling navigation receives no grant; trusted srcdoc restores results PASS.
  Submit-to-visible observations368/373ms for TWO users, not the10x30 gate.
- Found real packaged UI defect: Spring default X-Frame-Options:DENY blocked bootstrap before any grant.
  Fixed in019e85fb38e67e4262597547ac2a90a3572eebf4: restrictive CSP frame-ancestors self replaces DENY for
  the agreed same-origin topology; default API authorization unchanged. SecurityBoundaryTest+bootJar PASS.
  Actual browser above uses the locally built fixed jar/image; publication CI48848238208/48848254267 SUCCESS; published image019e85fb digest sha256:5c3bf01b4db5775e1f3f911bb47e3c55ea26018f23f38c06a47f074570bdf9f8.
- New test-only scripts/platform-smoke.py and frontend/test/platform-integration.mjs reproduce the real
  stack and browser scenario without platform fixtures. Harness setup fixes: literal YAML spacing, absolute
  Windows mounts, same-origin Registry route, exact Registry description, bypass system proxy only for loopback
  test HTTP. TLS/hostname validation in applications remains enabled. No protected upstream source edits.
- Full-chain10x30 first attempt connected all300 authoritative participants/streams, then stopped BEFORE measurement on a harness Docker-log ENOBUFS (1MiB Node buffer), not an application failure. Collector now uses bounded since-timestamp logs; dataset reused only within the owned isolated environment. Second attempt is running. Full functional/security matrix, performance
  result, actual role revocation/stop/lifecycle, Attendance smoke and final PR evidence still OPEN.

- Additional review fix: QuizApi now aborts prior requests/SSE on context permission change or denial; stale privileged requests are not retried.28 frontend tests + production build PASS. Full browser regression scheduled after benchmark to avoid resource interference.
- Attendance existing frontend20 regression tests PASS without source/dependency changes. SDK legacy and Meet legacy bridge tests PASS; actual Attendance application smoke remains open.
- Meet real-Redis/Mongo integration5 PASS includes second independently provisioned valid service credential against foreign grant/roster/lifecycle, all404 with no foreign data.

- Full-chain10x30 second attempt reached the answer barrier and FAILED healthy availability: only27 ACKs
  observed before bounded retries exhausted;610 answer503 responses in the inspected interval. Meet proxy
  had2972 successful verify calls and no503; measured verify p50=158,p95=299,p99=378,max=517ms (38 later403
  coincide with closing browser membership). Local non-waiting16-slot Quiz semaphore rejected the burst
  before authority checks. No aggregate latency acceptance can be claimed from this failed run.
- Minimal correction: retain16 concurrent authority calls, add fair bounded admission wait using the existing
  host request timeout; timer includes admission. No cache, skipped checks, new queue infrastructure or
  permission fallback. Existing bounded-overload test and new short-burst17 independent checks test PASS.
  StreamPostgresTest actual HTTP/SSE/PG + browser regression PASS after frontend cancellation fix (57s run).
  Retrying benchmark after replacing only the owned Quiz image; previous owned calls stopped through real APIs,
  their Quiz answers/receipts retained. No shared/user data cleanup.

## Remaining concrete tasks

1. Save/push remaining test/deployer changes and inspect branch Meet image publication. Main Meet backend/frontend/integration CI PASS; E2E jobs still running.
2. DONE: v2 network smoke with actual unchanged Manager612e028 PASS: SIGKILL20.937s, PG backup/restore19.109s; host/Registry/StreamAPI fixtures. Published Quiz4eaa498 digest bed6dd6be609a30fa81a774f1ae5d0519475592a66bf992c8a543b1954b67837; push/PR CI48842586968/48842603192 SUCCESS.
3. Complete document-proof real navigation/reload/same-origin sibling browser evidence on actual host;
   verify trust boundaries/CORS in real topology, not merely a mock grant exchange.
4. Prepare full real Meet/Manager/Registry/Redis/Mongo/LiveKit/StreamAPI/Quiz/PG isolated chain using cached
   images; finish real-host browser and sustained10x30 commit-to-aggregate<=1s gate. Still OPEN.
Local actual Meet image4dbfc943 built using existing Dockerfile; Windows archive CRLF normalized only in scratch. Existing deployer MinIO image and NATS image acquired; no upstream code changed. New Meetc7fe8496 scope/error checks19 PASS; branch delivery configured without deployment dispatch.

5. Update existing PR descriptions/evidence. No merge or production deployment; protected upstream source unchanged.

Earlier checkpoint below is historical (v1), not current completion evidence.

# Implementation progress E2-E11

Current stage: E11 available acceptance and isolated full-platform integration preparation.
E0/E1/EXT-03 accepted. E2-E10 code is implemented; do NOT declare full project acceptance:
stage/real-host/full-chain performance and UI screen matrix gates remain open.

## Saved repositories / artifacts
- Plugins feature/42/plugin-quiz-backend:72ceba1dbfad5163033a771fa9655ec844115f4c.
  E7 hardening83e29204, E8 timers1493ddbd, E9 lifecycle/retentionc7ddb939,
  E10 packageaf0c50d, editor/library/browserd8e4aab, actual Manager compatibility60dfa324.
  Latest block adds300-stream capacity, safe after-commit audit and field validation.
- Meet feature/42/quiz-host-backend:476db0dace4abdfcedb3b2022636f3d952caa0c4.
  CI backend48739412129/frontend48739412119 PASS. Actual TCP source ACL added.
  Original local checkout remains fix/plugin-report-downloads986efa64 with user docs untouched.
- frontend-sdk feature/42/secure-launch-contract:27791d009be70cc4d328ad8048d4ef203439316f.
  Runtime b03ba796dfff7c99868fb5fd351963de150e954a; branch artifact0.1.0-build.22.1.
  Identical vendor tarball Quiz/Meet, SHA256ed7a4b7a108af50732f3dba3c6dcef6b51ea9d7b5fc7faf2242b5c8766343edf.
- Deployer feature/42/quiz-deployment:78006113e65ffbcf5b9b444110c6e2b622d6000c.
  App/public route DISABLED. User attendance vars/docs changes preserved, no production deployment.
- Published Quiz image60dfa324daa83f84acc8b463a4e30ffc9c7213f1,
  digestsha256:0b903d93fa30defe65607679c1f521293b10fc776aa0cfa42f5715b527794949.
  Newer audit/capacity branch image CI pending. Exact pins in contracts/v1/integration-pins.json.

## Verified
- Full local check+bootJar PASS:26 Java unit,11 PostgreSQL/integration,26 frontend tests;
  then added safe ProblemDetail regression PASS and27 frontend tests PASS.
- Actual PostgreSQL: model/library/receipts,30 parallel subjects and moderator/revision races,
  answer/close/deadline races, controlled clock/downtime/worker concurrency, privacy/reveal/grading,
  independent stopped/null-room lifecycle and24h retention (answers deleted before restrictive option FK).
- Actual HTTPS opaque sandbox Chrome contexts + published SDK + REST/SSE/PG. Latest expanded browser PASS:
  import, shared library/edit, deletion preserving server IDs, portable export, template run, countdown,
  automatic QUESTION finish, results/history; delayed library response across moderator downgrade,
  revocation clears privileged UI, restored access, new timed run with SSE rejected/polling fallback.
  Meet/host authentication in this test are fixtures, not a deployed platform E2E.
- LoadPostgresTest:10calls x30 subjects,300 sustained streams,300 concurrent answers+300 exact replays,
  role-specific reads AND actual300 hint readers/privacy checks PASS. Tomcat256 connection ceiling fixed
  to1024/backlog512; send queue128 now defers bounded dirty flags instead of closing healthy streams;
  concurrent already-recycled servlet completion is safe. Latest fixture submit->ACK millis:
  p50=1559,p95=2489,p99=2619,max=2674;1530 verifier calls incl reauth. Windows/JDK25.0.1;
  Docker18CPU/16.6GB RAM. This does NOT measure real Meet or commit-to-browser target.
- Populated PostgreSQL V4->V5 migration PASS with answer revision/selection and encrypted bytes/keyId retained.
- Isolated network-smoke --manager-app PASS: actual unmodified Manager612e028 resolves Registry fixture,
  private CA/hostname-validated HTTPS activate/deactivate, real Java SDK1.1.0/TLS test peer,
  packaged non-root Quiz, PG verify-full/least privileges; wrong caller403/public control401 and
  normalized public Meet service paths404. SIGKILL restart9.094s; pg_dump/restore12.563s;
  exact answer/receipt replay; no secret log matches. Meet/Registry/StreamAPI peers are fixtures.
  Found/fixed optional null/absent Manager initialContext. Old deployed Manager73f132f has no deactivate API;
  Quiz overlay pins agreed612e028 and provisions CA trust. No Manager source changes.
- Audit after-commit/rollback and no reflected data unit PASS; safe authoring fieldErrors/localized labels.
- CI af0c50d48742295517 check+repro/image PASS;60dfa32448743869035 PASS.
  Latest72ceba148745926186 pending; inspect read-only. Actions auto-publish branch image, deploy dispatch skipped.

## Open gates / next concrete work
- Full real Meet/Manager/Registry/Redis/Mongo/LiveKit/StreamAPI authorization chain, two-user Meet stage E2E
  and Q-09 sustained/full-chain performance remain OPEN. Fixtures never close these gates.
- Deployer private topology is prepared/isolated-tested, but host firewall/no-direct-port exposure,
  actual GitSail network name, cert/key provisioning and independently reconciled Manager/Meet overlays
  need installation/inspection on an isolated stage. See deployer/docs/quiz-deployment.md.
- Meet overlay now needs MEET_PLUGIN_MANAGER_URL=http://pluginmanager:8080 (baseline omitted it);
  legacy mock env must be false. Save this config after review. Stage still disabled.
- In progress: build actual Meet image from git archive476db0da using existing Dockerfile,
  local tag quiz-meet-local:476db0da; no new worktree/source edits. Inspect build result and use it to
  attempt isolated full-platform smoke. Pulling agreed StreamAPI image06fae98 as prerequisite.
- Next: save latest browser/upgrade/hint-reader tests; inspect latest CI, pin published image in deployer;
  continue available real platform checks and remaining screen/recovery/fault/load evidence.
- Current-session temporary Meet worktree and dedicated Mongo/Redis containers cleaned up safely.
  Older meet-quiz-e7 residual remains: recursive cleanup was rejected by automatic tool policy;
  do not bypass that restriction or touch user changes. No other session worktree remains.
