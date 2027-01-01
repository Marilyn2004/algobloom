# Public demo AI cost protection

The public Render demo uses backend-only OpenAI access. All real outbound calls must pass a
PostgreSQL reservation before HTTP is sent. No key, prompt or private reply is logged by this guard.
The UI displays **Today's free AI quota is used up; showing sample replies.** when exhausted.
Saved plans, practice feedback and journals still work; canned replies never count as solved practice.

## Defaults and configuration

- `COACH_AI_SESSION_MESSAGE_LIMIT=10`: unique real-AI messages per server visitor session.
- `COACH_AI_DAILY_REQUEST_LIMIT=100`: all outbound OpenAI attempts across everyone, per UTC day.
- `COACH_AI_LIFETIME_BUDGET_USD=0.50`: non-resetting conservative reservation budget for this database.
- `COACH_OPENAI_MODEL=gpt-6-luna`: cheapest currently available suitable model verified against the
  official model/pricing pages. Other models are rejected at startup until their bound is reviewed.
- `COACH_OPENAI_MAX_OUTPUT_TOKENS=600`: sent on every call, including tool continuations and reviewers.
- `COACH_OPENAI_MAX_REQUEST_BYTES=32000`: entire UTF-8 JSON request, including policies, tools and history.
- `COACH_DAILY_MESSAGE_LIMIT=200`: existing per-user anti-spam limit includes canned replies. This is
  independent of paid-call accounting. Render's previous value of 10 must be changed to allow fallback chat.

Zero session/daily/budget limits intentionally disable paid AI. Negative/oversized settings reject
startup. A request with no trusted session/message identity, an unavailable counter store or an
oversized body cannot make a paid call. Local demo mode makes no provider calls, even with a key set.

## What is counted

A visitor session is the server's HTTP login session, not a conversation, study session, browser
local-storage flag or client-supplied identifier. A random identifier is stored in that session and
used in `coach_ai_visitors`. Its unique admitted message IDs are in `coach_ai_admitted_messages`.
Changing conversations does not refill the allowance. Signing out, cookie removal, timeout or a
server restart may start a new HTTP session; global and lifetime protection still apply.

Only the first provider attempt for a message consumes one visitor-message slot. Every subsequent
provider attempt for that message consumes another global request: tool round trips, tutoring safety
reviews and rewrites all count. Retrying a completed application request returns its saved reply and
makes no call. Failed, timed-out or interrupted provider attempts remain charged against the limits;
we cannot know whether a failed network response was billed, so reservations are never refunded.

`coach_ai_daily` stores one row per UTC calendar date. The day is the instant the call is reserved,
from 00:00:00 inclusive to the next midnight exclusive. A new day creates a new row; old rows remain.
`coach_ai_budget` stores the lifetime reserved amount in integer millionths of a dollar. It is not
cleared at midnight, restart or deployment. A short row lock serializes reservations across processes;
checks and updates commit together before the network call. No lock is held during HTTP.

## Monetary boundary and model

[GPT-6 Luna](https://developers.openai.com/api/docs/models/gpt-6-luna) currently lists Standard text
rates of $0.10 input and $0.50 output per million tokens. The guard uses deliberately higher rates
of $0.50 input and $1.00 output per million, with a 4,096-token framing allowance:

`reserved millionths of a dollar = ceil((UTF-8 request bytes + 4096) × 0.50 + max output tokens × 1.00)`

UTF-8 bytes conservatively bound text token counts; the framing allowance covers API/tool overhead.
Only text and our own function tools are permitted; no billed web/image/audio tools are enabled.
Reasoning is disabled and the Standard/default service tier is explicit. Under these reviewed rates
and bounds, the application stops before total reservations would exceed $0.50. Actual spending is
normally much lower because reservation amounts deliberately overestimate each call. The maximum
reservation per default-size call is $0.018648; the lifetime guard takes priority over a daily count.

**This is an application guard, not an OpenAI account-wide billing guarantee.** It does not cover
usage before this release, other applications using the same key, provider price changes or provider
billing behavior outside this application. Use a dedicated project/key, avoid auto-recharge, and
review the [official pricing](https://developers.openai.com/api/docs/pricing) when changing models.
Raising the lifetime setting is an explicit budget increase; redeploying alone never refills it.

## Persistence, verification and compatibility

Flyway V6 only adds the four quota tables; no user, password, journal, attempt or existing review
record is altered. The separate unpublished account-recovery branch also has a V6 migration; that
migration must be renumbered/rebased before a future combined release. It is not deployed here.

Tests use a fixed loopback `leetcode_cost_test` PostgreSQL database, separate from the unpublished
account branch's test database. Create it with `createdb -h 127.0.0.1 -p 5432 leetcode_cost_test`, then
run `./mvnw test`. No tests can redirect the pinned pool to Render, Neon or Railway through env values.
Frontend: `cd frontend && pnpm test && pnpm build` (includes TypeScript).

Regression verification: 153 backend tests and 15 frontend tests, zero failures, plus TypeScript/build.
Tests cover visitor/global limits, same-message internal calls, UTC rollover, lifetime exhaustion,
restart persistence, both concurrent caps, denied calls never reaching HTTP, failure reservations,
review fallback labels, server-issued session identity, authenticated quota status and cached retries.

Deployment verification temporarily sets the daily cap to 2, uses only synthetic accounts/messages,
checks real replies and the visible fallback banner, then restores 100 without deleting counters.
`GET /api/v2/ai/quota` returns authenticated non-secret usage/availability for that session and UTC day.
No Railway service, trigger or database is changed. `main` must not be merged automatically.

## Public rollout evidence

- Final app commit: `6fda4e88c186fe22e387b19d691fde15967d420f`; live deployment
  `dep-dcrgqih42hec73abo9lg` on `codex/demo-cost-protection`.
- Temporary cap-2 deployment: `dep-dcrglhss728c73cirdg0`; Flyway V6 added quota tables successfully.
- The page and authenticated chat loaded. After two reserved attempts, REST and browser chat returned
  explicitly labelled sample replies; the exact quota banner was visible on the public page.
- A fresh synthetic visitor was also denied real calls; the shared counter remained exactly 2.
- Initial real-AI smoke correctly failed on OpenAI HTTP 401. The user updated the backend secret
  securely; it was not printed or committed. No fallback was falsely reported as a real AI pass.
- Final real-AI smoke passed with the normal cap of 100. The same-day request count was 2 after
  restart, then increased to 3 after a genuine provider reply, proving counter persistence.
- Browser SSE chat also returned a genuine one-sentence FIFO explanation. The stale quota banner
  cleared after restoration; the sample message remained explicitly labelled in saved history.
- Normal live settings are 10 visitor messages, 100 daily requests, $0.50 lifetime reservation budget,
  600 output tokens, and 32,000 request bytes. Automatic deploys remain disabled. The synthetic
  browser account was logged out after verification; the public page is ready for user login.
- Reproduction: `python3 scripts/coach_quota_public_smoke.py cap-two` or `restored`, using only the
  fixed demo URL. The script never reads the API key; synthetic reports are under ignored `target/`.
  It exits unsuccessfully if no genuine provider reply is observed, even when fallback checks pass.
