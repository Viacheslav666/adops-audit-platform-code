# Pinned Lighthouse native-format golden (TEST ONLY)

Unmodified public upstream test fixture:
- GoogleChrome/lighthouse tag v12.8.2, `core/test/results/sample_v2.json`
- https://github.com/GoogleChrome/lighthouse/blob/v12.8.2/core/test/results/sample_v2.json
- Original Git blob SHA-1: `e8088ba5059a9d368af7ab458b8f7b4f9d6e38d8` (exact copied bytes).
- Upstream Apache-2.0 LICENSE at the same tag, blob `d645695673349e3947e8e5ae42332d0ac3164cd7`, included alongside this fixture.
- Upstream contributing documentation: https://github.com/GoogleChrome/lighthouse/blob/v12.8.2/CONTRIBUTING.md (stored local dbw_tester artifacts).

This is a public **test artifact**, not an owner-supplied report, not evidence about a real
site, and never an input to an importer or evaluator in production. No local or remote site
is visited and no Lighthouse process is run. Native report URLs use localhost HTTP with an
explicit port; the production owner scope gate must reject the original bytes.

The Java unit test explicitly transforms only the four top-level navigation URL literals
to an own-scope synthetic HTTPS URL, preserving every other byte and native audit item.
That transformed variant is used solely to exercise the exact-version parser's full
native structure, original numeric tokens, audit states and configured viewport.
It does not represent a genuine report for the synthetic domain and never persisted as
a receipt or counted as a production evaluation path. The original fixture remains
unchanged and provenance is verified in the test via its Git blob hash.
