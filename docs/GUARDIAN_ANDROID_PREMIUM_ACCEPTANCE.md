# Guardian Android Premium Acceptance

## Navigation resolver regression (2026-11-30)
The acceptance helper must only resolve a License/Premium category when the exact label is visible and has an enabled clickable ancestor. Hidden or non-clickable `PRO` labels from Premium feature-card copy are not navigation targets. Unit tests cover current Korean/English category labels and reject hidden/non-actionable legacy labels.
