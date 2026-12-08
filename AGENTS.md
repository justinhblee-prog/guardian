# Guardian engineering guidance

## Graphify-first change impact

When a current graphify-out/graph.json exists, use Graphify before broad source searches for architecture, dependency, call-flow, and change-impact questions.

- Build a local-only graph with GRAPHIFY_BACKEND=none GRAPHIFY_QUERY_LOG_DISABLE=1 graphify extract . --code-only.
- Ask focused questions with graphify query "<question>".
- Trace dependencies with graphify affected "<symbol>" --depth 3 and graphify path "<source>" "<target>".
- Before changing shared Android, VPN/DNS, License API, signing, or updater code, inspect callers and reverse dependencies and identify related tests.
- After changes, inspect the CI regression-scope.json artifact and confirm that selected tests and any platform fallback are sensible.
- Treat Graphify as static analysis. Verify inferred edges against source and tests; never treat the graph as proof of runtime or production behavior.
- Graphify runs in a separate non-blocking workflow in parallel with baseline verification. Do not make the normal build, full tests, emulator E2E, or deployment wait for Graphify.
