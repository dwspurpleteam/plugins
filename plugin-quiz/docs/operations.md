# Quiz operations and recovery

Run one backend replica with stop/start replacement. PostgreSQL is the source of truth;
there is no in-memory answer queue, positive authorization cache or event replay log.
Database migrations use the separate migration role; the application role has no DDL.
No production deployment has been performed by this implementation task.

## Startup and degraded recovery

1. Provision the scoped Meet service key and AES-256 key files outside PostgreSQL.
   Import the private CA into the JVM truststore for BOTH Meet HTTPS and Java SDK TLS.
   Hostname verification remains enabled; do not use trust-all clients or TLS overrides.
2. Start the backend after PostgreSQL. Flyway/fence run before workers. SDK state is marked
   CONNECTING; persisted activations reconnect with bounded retries, generation guards
   and roster reconciliation. Timers catch up on the original timeline, without extending deadlines.
3. Readiness covers DB, migrations, singleton fence and local application startup. Meet/SDK
   outage is DEGRADED, not proof of call end. API verification still fails closed on every request.
   New START requires CONNECTED SDK state; existing accepted answers/receipts are preserved.
4. Check moderator platformStatus and activation.recovery_diagnostic (metadata only):
   RECOVERING, SDK_FAILURE, CREDENTIAL_UNAVAILABLE, RETRY_EXHAUSTED, ACTIVATION_CAPACITY.
   Correct keys/CA/credentials/network before restarting an exhausted recovery attempt.
   Never activate a replacement empty quiz to hide a recovery failure.
5. A lost singleton fence closes streams and stops work. The old instance does not elect itself
   again. Stop it, establish which DB is authoritative, then start a single replacement.

## Key rotation

Add the new key file while retaining old keyIds, select the new activeKeyId and restart.
Recovered credentials are decrypted with their stored keyId and re-encrypted atomically using
AES-GCM, a new random nonce and activation/call AAD before SDK reuse. New activations use the new key.
Verify metadata with SELECT secret_key_id,count(*) FROM activation GROUP BY secret_key_id;
never select/print ciphertext, nonce, fingerprints, service keys or decrypted secrets for diagnostics.
STOPPED records can retain an old encrypted credential until retention. Keep old keys until all
retained rows AND retained backups needing them have expired. Back up keys separately from the DB.
A lost/missing old key blocks those subscriptions and new START; it never deletes persisted games.

## Lifecycle and retention

A separate durable poll examines all unconfirmed activations, including STOPPED/tombstones and
null roomId, at60s cadence plus bounded batch lag. Network I/O is outside SQL transactions.
Only authenticated ENDED establishes the immutable retention anchor: actual endedAt if available,
otherwise the first confirmation time from the DB clock. Outage/ACTIVE/unknown never authorize purge.
After24h, cleanup locks activation -> quizzes -> questions, deletes accepted answers/selections and
receipts, then remaining runtime data/credentials/activation. Batches are bounded to32 activations;
room templates survive. Retry after DB failure is safe. Unknown end can retain data beyond24h.

## Backups and restore

Use pg_dump --format=custom with a mounted PGPASSFILE/secret file (no password in a URL or command).
Encrypt and restrict access to dumps: they contain participant answers and encrypted credentials.
Back up the matching keyIds and application/configuration pins through a separate protected channel.
RPO is the verified backup/WAL interval; no fixed RPO/RTO has been measured or promised yet.

Restore into an isolated PostgreSQL instance; provision runtime/migration grants, restore the dump,
then validate/migrate with the pinned release. Stop the old application and remove its ingress BEFORE
cutover: advisory fences on two different database servers cannot protect against a split-brain restore.
Provision the scoped service key, all required encryption keyIds and TLS truststore independently.
Start one backend, wait for local readiness and inspect SDK recovery, roster age and timer catch-up.
Verify an accepted answer and its original requestId receipt, template independence and STOPPED
lifecycle observation. Exercise this procedure and record RTO before accepting production recovery.

## Capacity and telemetry

Provisional hard bounds:32 active activations (configurable downward via quiz.limits.active-activations),
64 concurrent actual Meet verifications including SSE, at most32 simultaneous WRITE verifications
(finite5s admission),1024 HTTP/1 connections with virtual servlet threads,512 SSE streams/4 per subject,
16MiB request body,4 simultaneous
large/chunked mutation bodies. Per trusted subject: writes4/s burst8; speaker reads4/s burst8;
moderator reads20/s burst40. Bucket map4096 with idle eviction. No raw client identity is used for limits.
These are resource protections, not measured capacity claims; the full Meet verification chain remains
an E11 load gate. Rejected requests do not create an optimistic ACK or weaken authentication.

Inspect quiz.host.verify.duration/requests/inflight, quiz.command.duration/outcomes,
quiz.db.activation.lock.duration/lock.waiters, quiz.sdk.attempts/subscriptions,
quiz.deadline.lag.seconds, quiz.roster.oldest.age.seconds, quiz.lifecycle.oldest.unconfirmed.seconds,
quiz.lifecycle.pending/observations, quiz.retention.removed, quiz.streams.active/events/rejected,
quiz.rate.rejected and built-in Hikari/Tomcat metrics. No subject/call/token is a metric label.
Actuator remains restricted to health; expose metrics only through a separately protected operator path.
Do not enable request/HTTP/gRPC body logging. Raw exceptions, grants and activation secrets are not logged.

Audit `quiz_event` records use only fixed event/outcome names, activation/call/quiz/question/request IDs,
with no subject, selections, correct keys, credentials, payloads or exception text. Lifecycle events
are emitted only after commit; rolled-back transitions produce none. Control characters in call IDs
are redacted. Keep these operational logs restricted and configure retention externally.
Tomcat limits1024 connections/backlog512 accommodate300 SSE plus REST; stream limits512 total/4 per
subject still apply. Send queue128 defers bounded dirty flags on pressure rather than closing healthy
streams; authentication expiry/failure still closes. Monitor quiz.streams.deferred for backlog.
