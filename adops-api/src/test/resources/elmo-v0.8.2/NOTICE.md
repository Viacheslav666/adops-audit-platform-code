# Synthetic pinned Elmo Agent Readiness report fixtures

Upstream: elmohq/elmo v0.8.2, commit f680348d5a57a319335ce1148ebf168541645cea. Original MIT LICENSE.md retained verbatim under upstream; original source blobs listed below and independently verified before execution by scripts/check_pinned_elmo_agent_readiness_fixture.mjs. No upstream app main or audit CLI version notification is invoked. No upstream test fixture or owner capture copied. No calls to example.com, elmohq.com, providers, DNS, a browser or other site. All synthetic content, URLs and HTML are generated in memory by the test-only harness; the official default user agent includes the upstream documentation URL as inert text. No secrets, real customer or private catalog.

The harness uses Node 24 (tested v24.24.0) registerHooks and stripTypeScriptTypes(transform). Actual pinned auditSites, Fetcher (budget/cache/redirect/composition), resolveHosts, gatherSite, samplePages, parsePage, parseSitemap, markdown helpers, bot registry, all 39 check definitions and result functions, and exact runAudit JSON emitter are executed unmodified. The original HTTP transport (not loaded or executed, upstream blob a15517cd42647950ec815445c6cc2400f6d2fd43) is replaced by a deterministic in-memory function supplying only enumerated synthetic responses for reserved example.com URLs and rejecting unexpected requests. No network/client socket package is imported. linkedom unavailable: a deliberately tiny synthetic DOM adapter validates the exact generated HTML grammar and supplies only the explicit selectors actually used; the pinned parsePage operates on that synthetic DOM and computes text, headings and other fields. This is not a real HTML parser test nor full upstream integration. robots-parser unavailable: the module shim throws if called; robots response is 404 so actual parseRobots is not called. UI-only @clack/prompts spinner throws, picocolors identity functions are inert; JSON path never invokes text UI. Only actual pinned source files below and node:crypto/node:zlib are allowed as runtime dependency imports. Fixed synthetic UTC clock 2026-01-02T11:00:00.000Z solely for deterministic test output; no claim of actual report capture or acquisition. No dependencies downloaded/installed.

Run from repository root: `node scripts/check_pinned_elmo_agent_readiness_fixture.mjs` (Node 24.24 tested). Default checks exact Git SHA for each pinned source and compares each complete byte-for-byte JSON file; two runs per variant are compared. The in-memory test injection used when filesystem is read-only supplies the same pinned source content and captures the exact producer JSON line plus LF. The harness independently validates exact schemaVersion, userAgent, single direct site/host with no aliases, three sampled URLs and 39 ordered id/group entries, finite check statuses, actual content-no-js ordinal 12 and reported pages, no pages/fix in pass/not_checked, bounded request counters and deterministic repeat. WARN/fail: homepage text+headings normal; synthetic-one thin (<500 warn, <100 fail), synthetic-two lacks headings; both reported page refs appear in original inventory order 2,3. PASS: all three synthetic text/headings healthy; NOT_CHECKED: all three synthetic responses non-HTML (no parsed pages). None implies actual readiness, independent site assessment, absence of issues or provider identity. The captured report includes pinned check evidence/fix text only from local synthetic inputs. Raw native is fixture-only; application upload must remain masked canonical format.

## Original upstream SHA inventory (git blob SHA1)
- LICENSE.md `617b14af6ca92c7dc8c155c81bb5eba5287eb606`
- packages/site-audit/package.json `7a72d9a1381380c58d7431226228d2b23e3bb10c`
- packages/site-audit/src/audit.ts `9cd716160af2f61de30f6a0c65c836533bd231af`
- packages/site-audit/src/types.ts `04b9ec07f690814a9e9c8fc6eb8bcf60f8a848fb`
- packages/site-audit/src/checks/reach.ts `27b5423b23b580cc557b3000a933a74b2bd0aa41`
- packages/site-audit/src/checks/read.ts `50e1ea122d7b449da1972c7c49065005dddb998f`
- packages/site-audit/src/checks/understand.ts `9ca09950e5c6f4c832cfc9984a63af3ece306d14`
- packages/site-audit/src/checks/result.ts `289e6437f4c5cc4601687603437c2ccfba1bb8e9`
- packages/site-audit/src/gather.ts `52295764c7383c0d4a10223f1c72237680641fd6`
- packages/site-audit/src/resolve.ts `595bf97ed8140355a828d5b02696e00833c4c13c`
- packages/site-audit/src/hosts.ts `016fd25cc0fce0236e9b7a8950a828237a00875c`
- packages/site-audit/src/fetcher.ts `213af3e090db4486825a3ca2a2d4d14eee6b4d90`
- apps/cli/src/commands/audit.ts `5f46993c4a60bc1045d54dbcd4def9439a0f28c4`
- packages/site-audit/src/bots.ts `1de87d000573fd0df9d5dbc8f54595e6de02e5c8`
- packages/site-audit/src/parse/markdown.ts `5758a7d9eef5eb5528fe350b274c9b4a5b7ea533`
- packages/site-audit/src/parse/robots.ts `0b8bde8c8e5679162efd486e40168a660515bc6b`
- packages/site-audit/src/parse/sitemap.ts `9b553ce52561e1418bf4d5087ebdf13475df3e0e`
- packages/site-audit/src/sample.ts `c710780af5d2e69fa99258159db7cdbc6d1c3f32`
- packages/site-audit/src/parse/html.ts `3461e53f2ab04b6ff7d35aba4901cf739ea319ee`

## Exact native fixture files (UTF-8 LF including one terminal newline)
- synthetic-agent-readiness-warn.json — 14109 bytes SHA256 `2f3b1320a23efd2d7ceff96a19b17d06d5466f9a1eb3b4e74b17ea38f536193e`.
- synthetic-agent-readiness-fail.json — 14109 bytes SHA256 `cce980e925e8cf0a0cf8556a341b49f9b97e2bc9d2668299dc0bd2b90de742f7`.
- synthetic-agent-readiness-pass.json — 13649 bytes SHA256 `cfefc1f474a352296e0b5a07d0d0d462e8a2b34eb4e9580fad75ab5e853b9c94`.
- synthetic-agent-readiness-not_checked.json — 11858 bytes SHA256 `c862658a97c902b5c53f94ca1aff7e536fb01fd870dff1147cbf9529213a8752`.
