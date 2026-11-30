# Guardian engineering guidance

## Graphify-first codebase analysis

When `graphify-out/graph.json` exists, use Graphify before broad source-file searches for architecture, dependency, call-flow, and change-impact questions.

- Build or refresh the local code graph with `GRAPHIFY_BACKEND=none graphify extract . --code-only`.
- Ask focused questions with `graphify query "<question>"`.
- Trace dependencies with `graphify path "<source>" "<target>"`.
- Before changing a shared class, API handler, updater, signing or license component, inspect reverse dependencies with `graphify affected "<symbol-or-file>" --depth 3`.
- Use `graphify explain "<symbol>"` to inspect its callers and neighbors.
- Treat `EXTRACTED` edges as source-backed and `INFERRED` edges as hypotheses; verify important inferred relationships in source and tests.
- If the graph is absent or stale, rebuild it before relying on graph results. Do not treat a CI artifact from an older commit as current.

The Graphify CI workflow builds a deterministic code-only graph with `GRAPHIFY_BACKEND=none`. No LLM API key, hosted graph service, database connection, or paid Graphify service is required. The graph artifact is for engineering analysis and must not be treated as runtime application data.

## Guardian change and verification rules

- Keep Android, Windows, shared DNS/filter engine, license API, update delivery, and production signing as separate change-impact areas.
- Before editing, identify the owning module, callers, data contracts, security boundaries, and relevant tests.
- After editing, run only the tests affected by the change plus required integration checks; do not repeat already-passed unrelated checks.
- Never commit private keys, keystores, API tokens, signing passwords, customer license data, or production secrets.
- Never describe debug builds, emulator simulations, or temporary signing as production release verification.
- Keep PR #362 in Draft and do not merge it unless the user explicitly changes that instruction.
