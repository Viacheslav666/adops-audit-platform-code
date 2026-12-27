# Synthetic Canonry v7.200.0 agent journey detail fixtures

These are **synthetic stored-event fixture outputs**, not customer logs, real
requests, actual classifier/verification execution, authenticated identity,
actual sessions/tasks, or genuine publisher manifest evidence. No network,
target, owner data, original IP, user agent, credential, provider account,
capture, or actual publisher IP-range content is used. The reserved example.com
and example.org hosts and all project/source/event/path strings are synthetic.
The publisher URI is the exact pinned lexical metadata label only; the manifest
version "synthetic-v1" and repeated hexadecimal digest are deliberately
synthetic, never obtained from a publisher. Original upstream source text is
licensed MIT; see unchanged upstream/LICENSE.

Pinned upstream Canonry/canonry tag v7.200.0, commit
34975dfa967fa1204868c8d7eb56cbce090c8b98. Run from repository root with Node 24:
```sh
node scripts/check_pinned_canonry_agent_journey_fixture.mjs
```
The check rereads exact source files, verifies each Git blob digest, executes
the pinned GET detail registration callback, readSequences/sequences/eventDto
and CLI trafficAgentJourney + actual printJson unmodified (imports bound by
the harness), executes actual resolveProject, activeMeasurementPlan's real
empty-plan lookup, requireAdminSession and typed error functions, and tests
actual SQLite SELECT filters/order/sums over synthetic rows. The original source
blocks used are exact substrings, TypeScript syntax is stripped in memory.
No fabricated response or hand-written native fixture is used.

Deliberate limitations: Node DatabaseSync in-memory tables are derived from
exact pinned Drizzle column declarations; the minimal query-builder and JSON
column adapter cover only traversed SELECT/where/order/limit/sum and synthetic
seeding, not Drizzle migrations, constraints or general database behavior.
A narrow Zod primitive stand-in runs the pinned query/enum declarations for
these UTC selectors; it is not the full upstream Zod validator. The app
registration/auth principal/client/CLI stdout sink run locally without HTTP or
actual Fastify middleware; real admin helper is exercised with synthetic admin
and viewer principals. Simple mode only: real empty measurement plan lookup,
advanced matcher/plan decoder deliberately unreachable. CLI JSON only, no
JSONL/field selection. Date.now is pinned locally for synthetic retention only.
No full upstream app.inject/ingestion/classification/provider suite claim.
The rule registry is used for reported labels, not to classify actual traffic.
The pinned metadata source text identifies the source literal and ID grammar
(ip-verify.ts 3b2bb2ba8bc1c4da1b297933c830f34de203c1b0 and
refresh-ip-ranges.ts 23c1a653113a9e6b8eff368e7fed45ec0d80bb9d); neither
publisher fetch nor actual prefix assets are used or copied here.

Exact traversed source pins under upstream/:
- packages/api-routes/src/agent-journeys.ts `f761e698c7e9644b3ee1c3dc06163399ca6c7333`
- packages/contracts/src/agent-journeys.ts `5b9b0994d659eec52199022f9cf6ae9c9d97740e`
- packages/canonry/src/commands/agent-journeys.ts `41950768e9695bbc94ec06b0db2d4adad0c5cf74`
- packages/api-routes/src/helpers.ts `1caf6163e41c0c336982a54fdcf2eebb7e493d50`
- packages/api-routes/src/auth.ts `b63d14df955a42f2f86088837ee5167eca2264b4`
- packages/api-routes/src/measurement-overview.ts `3e0e7654f76e43568d1427fcfc6e93c86088afa5`
- packages/contracts/src/traffic.ts `0f5b8123dcf64a8c7ebf34d673f433773b815cde`
- packages/contracts/src/text-order.ts `f5b9679f7708084132fed30d72db9a7499bcc95b`
- packages/contracts/src/errors.ts `9d90e2080753c58e5071fb14ee754337bafbbff0`
- packages/db/src/schema.ts `213ab96b313459760c64c3033d0331f2f3bc315f`
- packages/canonry/src/cli-error.ts `e2fbeeee44c8195ad1d5333271e15c2fa6070eb9`
- packages/canonry/src/cli-output.ts `5f456d6c8c994bc497ee120c0ae9dafe5158c58e`
- packages/integration-traffic/src/rules.ts `78c4715b118569f95132d220376f51bad092090d`
- LICENSE `6bb8c9e55c17b2ccb4b975e916b0f8ef0ca04289`

Exact native output bytes (including final newline):
- synthetic-agent-journey-positive.json: 4873 bytes, SHA-256 `3cbbcc7964140446cc7ff3830bf380235d51b274813fcf00f49b8e2539f4e3d9`, Git blob `3c1f50a1adf5cb6e2cdf892c0aa9356e73d32350`
- synthetic-agent-journey-ordinary.json: 4340 bytes, SHA-256 `c47ecec0115802afed68a45ed488ee01ba635affe040b3d3accde0f91bf514be`, Git blob `6116c4b48d4c28ae63f213c2c7b9f3d89a60bcea`
- synthetic-agent-journey-mixed.json: 4265 bytes, SHA-256 `725ad6750bdb3726cba5df81b14b37bc981555b3437ececade795d2ea6208ca2`, Git blob `f91a3074a83d09732ac0620abb605f7d740b6734`
- synthetic-agent-journey-paginated.json: 3805 bytes, SHA-256 `9c841d7ecfafbeddabe8f86c92fad0be972400f9bc46ef5c9408eb5444ec4ccf`, Git blob `bd96c4981e850c0bfcdcd1d33e84c277cce97114`
- synthetic-agent-journey-unlinked.json: 3078 bytes, SHA-256 `584755630df4e4f47af4a778fb39e959382a4368c823700899d06ca5e6398fa9`, Git blob `c18147a8cf18e38874491730c9f3082ac18caa11`
- synthetic-agent-journey-foreign.json: 3820 bytes, SHA-256 `c24fceb458c9eb525ec6594083b4ef040849d6507d2b8fa835cc8ee3942b2a17`, Git blob `86ac951bdadc77fd1eabc8d642cbcec6a8132f7e`

Each output is generated twice and compared byte-for-byte; the normal check
compares sealed fixtures against fresh output. Positive has original ordered
reported 200/404/200/500, all declared verified and non-null synthetic manifests,
with one repeated path. Ordinary has three reported 200s (not a success claim).
Mixed has reported verified/likely_real/unknown and null manifest cases.
Paginated is actual limit2 offset1 with total4, unlinked has a single event and
no inferred linkage, foreign has a second host example.org; these are rejected
by the narrow offline adapter profile in its separate gate. The fixture
exercises exclusion of other project/source/agent/out-of-window events,
an exactly 30-minute idle split, invalid offset and viewer rejection.
The fixture is a test of reported route output only; no actual status, operator
identity, task continuity, session identity, completeness or first error outside
the retained selected window is established.
