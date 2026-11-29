# Guardian signed filter manifest server

## Endpoints

- `GET /ready/filters` — reports readiness only when the filter signer pair, at least one approved source, and `guardian_filter_manifests` table are available.
- `GET /v1/filters/{sourceId}.manifest` — fetches an immutable upstream source, checks size and minimum rule count, stores a monotonic manifest version in Postgres, signs the manifest with RSA-SHA256, and returns the signature in `X-Guardian-Signature`.
- `GET /v1/filters/{sourceId}/{commitSha}.txt` — serves the bytes from the verified snapshot for that immutable source commit.

## Fail-closed publication rules

A source is not served unless its configuration explicitly records all of the following:

- `redistributionApproved: true`
- `thirdPartyProvenanceReviewed: true`
- a full immutable Git commit SHA embedded in the raw.githubusercontent.com or cdn.jsdelivr.net source URL
- upstream repository, license identifier and HTTPS license URL
- minimum rule count
- a traceable `redistributionApprovalRef` and `complianceEvidenceRef`

Unapproved entries are omitted from the public source map. A missing signer, mismatched key pair, missing database table, unapproved source, upstream redirect, oversized file, too few rules, immutable-version hash change, or excessive clock rollback fails closed.

The filter manifest RSA key is independent from the PRO license-signing RSA key. Never reuse either private key for APK signing.

## Required server environment

- `GUARDIAN_FILTER_SIGNING_PRIVATE_KEY` — RSA PKCS#8 PEM, server-side only
- `GUARDIAN_MANIFEST_PUBLIC_KEY` — Base64 X.509 SPKI public key matching that private key
- `GUARDIAN_FILTER_API_BASE_URL` — public HTTPS function origin
- `GUARDIAN_FILTER_SOURCES_JSON` — source metadata and explicit approval records
- `GUARDIAN_FILTER_MANIFEST_CACHE_MS` — optional per-isolate snapshot cache duration

The server uses the existing `DATABASE_URL` pool. The `guardian_filter_manifests` table stores the last source version, generated timestamp, hash, size and rule count. A transaction-scoped advisory lock serializes concurrent manifest generation for each source.

## Rollout status

The API route, approval gate, signature generation, content endpoint, deployment environment declarations, migration, and unit tests are implemented in this branch. The migration was tested on a disposable Neon child branch and that branch was discarded; the production table has not been created by this change.

No upstream third-party source is approved or published by this change. The app's existing direct upstream filter mode remains active until the owner approves source-specific redistribution evidence, the production migration is applied, the manifest key is provisioned, and Android is explicitly configured with both the manifest URL and matching public key.
