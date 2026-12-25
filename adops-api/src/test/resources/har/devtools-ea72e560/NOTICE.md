# Pinned DevTools HAR writer test fixture (synthetic only)

The upstream source files in `upstream/` are verbatim from ChromeDevTools/devtools-frontend commit [ea72e5609fa4c0441a917d9c1c24a9cf1ac278cb](https://github.com/ChromeDevTools/devtools-frontend/commit/ea72e5609fa4c0441a917d9c1c24a9cf1ac278cb), not a Chrome release. Copyright and BSD-style notices are preserved within each source file; the verbatim upstream `LICENSE` is included.

| Upstream path | Exact Git blob SHA |
|---|---|
| `front_end/models/har/Writer.ts` | `00e3d3e32c0afd5ebb3ce293ffb421d989c24bf4` |
| `front_end/models/har/Log.ts` | `939b5af18070e2a477e53436fa4f6eaca0dc0ac1` |
| `front_end/core/common/ResourceType.ts` | `90883e7291531255da802cd19342186d578bfffa` |
| `front_end/core/sdk/PageLoad.ts` | `76b8fd66aa4fe120d185f528d25c1cafa65c0b1e` |
| `LICENSE` | `513e8a6a0a1d9a42818b02fd46b31fe88c653400` |

The repository-local check `node --experimental-vm-modules scripts/check_pinned_devtools_har_writer.mjs` uses Node.js 24 (verified on v24.24.0). It reads and independently verifies each exact local source Git blob, transpiles the four source modules without editing them using Node's built-in TypeScript transform, then executes actual `Writer.harStringForRequests`, actual `Log`, actual `ResourceType` constants and actual `PageLoad.bindRequest` with synthetic mock `NetworkRequest` objects. It links only explicit local shims for localization, progress, SDK namespace, `ParsedURL.split` (the same one-line `String.split` behavior), a synthetic user-agent product and an empty-content adapter; it does not run the full upstream SDK/browser test environment. No browser, navigation, DNS, HTTP request, provider or owner HAR acquisition occurs. Upstream Writer output is compared byte-for-byte, never edited after generation.

`synthetic-writer-output.har.json` is exactly 16,053 bytes, SHA-256 `84da9d48e4871cf634fa72b19dad7715b043985944a4bd67aadf074ba7caa0a9`. Two independent executions of the harness regenerated identical bytes. It has one document GET 200, two associated image GET 404/410 candidates, and nine synthetic noneligible, unknown, unsupported or unassociated entries. The page timestamp is later than the document issue timestamp, which upstream Writer records independently. All example addresses use the reserved documentation namespace `example.com` and are never contacted; headers/cookies are empty, IP is empty, no request body or response content text is retained. The creator WebInspector/537.36 is the declared synthetic AppleWebKit product, not browser authenticity or release verification.

Reference-only upstream tests inspected at the same commit: `front_end/models/har/Writer.test.ts` blob `883c3d41a3ee5db80deb8168bf90d7f4b7fa5322`; `front_end/models/har/Log.test.ts` blob `cfe80b615107129ee702a76a90c4b257c5967584`; `front_end/models/har/Log.snapshot.txt` blob `9dfa0c8609802519cab11f9cc97084ff33f20fd9`; `front_end/core/sdk/NetworkRequest.ts` blob `e0ab6e0cf1cd839c17d92997827e61da8b2d36a8`; `front_end/core/common/ParsedURL.ts` blob `6e4bc441561e84d8393be88c4f8d0d2375c6898d`. The upstream negative snapshot includes sensitive-shaped fields and harness framing rather than a raw HAR; its bytes are not reproduced here. No actual user or third-party capture is included.

This fixture establishes the supported writer field grammar, not actual image availability, broken visual content, a current status, independent owner provenance, or a full audit result. Keep the fixture labeled synthetic.
