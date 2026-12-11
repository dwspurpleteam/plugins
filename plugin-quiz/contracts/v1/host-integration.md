# Host integration — secure context v2

This contract supersedes the unused secure v1 implementation. Browser business API, portable definitions,
Manager control messages and Quiz PostgreSQL V1-V5 remain unchanged. No dual protocol or migration layer.
Canonical shapes/paths: host.schema.json and host.openapi.json. Product rules remain in policies.json.

## Identity and authority

roomId = LiveKit room.name; runtimeCallId = Room.sid = Manager.callId. session.id is the current
LiveKit participant identity. Meet derives a plugin/call-scoped stable subject from verified account
userId or personal-member memberId; anonymous has session-scoped identity. Names/IP/browser role are
never authority. Meet returns current platformRole/platformPermissions, not quiz:* permissions.
QuizAccessPolicy locally requires identified account/personal-member, meetingJoin and speaker/moderator;
manage requires moderator. Moderator can answer. Anonymous gets Quiz's own identification error.

## Secure iframe document and MessageChannel

SDK init retains flat hostOrigin/activationId and adds expected pluginId. getLaunchContext always
requests a fresh grant; destroy disposes pending ports. Legacy getLaunchParams is unchanged.

WindowProxy/event.source survives document navigation. Source + origin:null alone cannot authorize
a new document. Before issuing any secure context, the Meet host fetches the exact registered frontend
entry with credentials:omit/cache:no-store/redirect:error, checks successful HTML and unchanged URL,
and renders it in the existing sandbox as srcdoc. It installs a random256-bit meta plugin-document-nonce
and a base URL carrying the non-secret activation hint. Quiz reads bootstrap hints from document.baseURI.
HTML and its script dependencies are trusted registered code; arbitrary user HTML is never injected.
Cross-origin entry fetch requires CORS permission for the trusted host; existing opaque asset CORS remains.

SDK carries optional documentNonce in the v2 request when the host-installed meta is present. A request
without the installed proof can only trigger loading the registered entry; it never receives a grant.
A navigated document cannot inherit the proof from the previous opaque document, URL or window.name.
Initial redirects, failed fetch/CORS and mismatched final URLs fail closed. Legacy attendance never
requests secure context and keeps its existing iframe loading path.

Request: PluginGetLaunchContext/schemaVersion2/requestId/nonce/activationId[/documentNonce]. requestId
and nonce are independent random256-bit base64url43 values, not the document proof. Result/error echo
version/requestId/nonce on the transferred MessagePort only. Exact parent HTTPS targetOrigin, concrete
iframe source, opaque null origin, current registration/plugin/SID/session and generation guards remain.
No credential window message or wildcard reply; one fresh port per request, bounded32/timeout5s.
Refresh binds plugin/activation/room/call/session/subject/API base; changing binding requires reinit.

## HTTP

- POST /internal-api/v1/rooms/{roomId}/plugin-activations/{activationId}/launch-context:
  X-Room-Member-Token bearer only, body {schemaVersion:2}. Current token/epochs/revocation/participant,
  meetingJoin/SID/Manager ACTIVE and trusted configured destination are checked. Main token stays parent.
- POST /internal-api/v1/plugin-services/activations/{activationId}/grants/verify:
  separate per-plugin service bearer, scope grant.verify; body {accessToken}. Hash-only Redis grant TTL
  <=300s/source expiry. Stored binding includes plugin/activation/room/call/session/subject/selection/audience.
  Every verify rechecks current access and Manager state; no positive authorization cache.
- GET /internal-api/v1/plugin-services/activations/{activationId}/roster:
  service scope call.roster.read, Manager ownership and ACTIVE required. callId comes from Manager.
  Minimal current platform sessions/facts, including anonymous; no names/profile/access links/quiz eligibility.
- GET /internal-api/v1/plugin-services/activations/{activationId}/lifecycle:
  service scope call.lifecycle.read and Manager ownership, STOPPED allowed. No browser grant/SDK required.
  Full successful LiveKit SID lookup determines ACTIVE/ENDED. Unknown Manager binding/404, dependency
  failure or partial lookup never implies ENDED. Caller cannot select an arbitrary room/call.

All responses no-store. Separate 256-bit service key per plugin, configured TCP sources and scopes;
constant-time digest comparison, TLS CA/hostname validation and private/public routing isolation remain.
Config supplies one canonical HTTPS API base per plugin on its registered frontend origin; Manager/Registry
supply selection/frontend URL. No version catalogue or shared all-plugin service key. User grant binds
pluginId+audience even when two API prefixes share one origin. Never forward credentials on redirect.
Errors:401 invalid credential/grant,403 current access/scope denied,404 binding not found,422 invalid
request,503 unavailable authority. No dependency messages or credentials in responses/logs.

## Roster, cohort and retention

Mongo counter reserves durable per-SID observation order before reading participants; majority writes,
gaps allowed, apply only greater version. capturedAt/observedAt bound the observation interval, not an
atomic historical census. Never reset counters of retained consumers on restart/Redis loss. No platform
cohort: Quiz filters/deduplicates subjects and retains existing admission while OPEN, no closed backfill,
leave does not remove admission, accepted answer may admit its own verified subject before roster poll.
Downtime catch-up uses persisted last-known cohort and existing freshness/basis semantics.

After stop, Quiz closes SDK but continues durable lifecycle polling, including unknown-room tombstones.
Manager retains activation ownership/call binding after route cleanup. First authoritative ENDED anchors
24h run/answers/receipts/credential retention; templates survive. Errors preserve data/backlog/alert.
Historical endedAt unavailable means first end confirmation, not fabricated end time. No age-only purge.

Manager control contract is unchanged. The first activationSecret does not authenticate its sender:
Manager-exclusive private HTTPS listener/TCP ACL and absence of public/direct/shared ingress bypass are
mandatory. Existing retries/generation/STOPPED tombstones and encrypted credential recovery remain.
Java SDK1.1.0 receives scoped platform events as reconciliation triggers, not authoritative roles/replay.
Fixtures and local browser/load tests do not establish full real-platform or sustained latency acceptance.
