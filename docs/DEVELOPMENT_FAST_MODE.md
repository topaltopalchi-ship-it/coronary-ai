# CORONARY AI — Fast Development and Quality Gate

This policy applies to feature branches and pull requests. It does not authorize direct commits to `main`.

## Delivery unit

- Implement one complete, logically bounded feature per batch.
- Group related source, tests, documentation, and workflow changes in one feature commit where practical.
- Keep commits small enough to review and revert; do not combine unrelated features.
- Work on a dedicated feature branch. Preserve the existing PR base unless its dependency chain has been verified.

## Required developer cycle

1. Inspect the current branch, PR base/head, working diff, and relevant tests before editing.
2. State the intended change and acceptance criteria in the PR description or commit context.
3. Implement the feature and add/update automated tests in the same batch.
4. Re-fetch the committed files from GitHub and inspect the resulting diff.
5. Run targeted tests, then the relevant broader test suite and CI workflow.
6. Fix failures and repeat the checks. A queued, skipped, cancelled, or infrastructure-blocked workflow is not a pass.

## Auditor verdicts

- **PASS**: source/diff reviewed, required tests actually executed successfully, and relevant CI checks completed successfully.
- **FAIL**: a reproducible code, test, data-contract, or security defect exists.
- **NEEDS HUMAN REVIEW**: evidence is unavailable, an external service is blocked, or a decision requires domain/clinical judgment.

The internal developer checklist is not an independent AI model. The separate API reviewer in `.github/workflows/independent-supervisor.yml` becomes active only after `SUPERVISOR_API_KEY` and `SUPERVISOR_MODEL` are configured; until then the combined gate must report NEEDS HUMAN REVIEW. GitHub Actions provides execution evidence, not clinical validation.

## Risk gates

- **Green — routine changes:** may be batched and committed to a feature branch; targeted tests and CI remain required.
- **Yellow — architecture, data pipeline, model, or training changes:** require explicit design/diff review and regression tests before the PR is marked ready.
- **Red — clinical labels, medical interpretation, evaluation claims, privacy, security, or production release:** require documented evidence and qualified human review. Never represent research metrics as clinical validation.

## Merge policy

- Keep pull requests unmerged until all required checks pass and the auditor verdict is PASS.
- Keep PRs in draft while implementation or required evidence is incomplete.
- Never bypass branch protection or merge a failing/untested change for speed.

## Reporting

Each batch report must include: branch and commit, files changed, tests actually run and outcomes, CI run link/status, auditor verdict, remaining blockers, and whether training or model artifacts were genuinely produced. Never claim training completed without logs, metrics, and verifiable model weights.

## Dataset and model safeguards

- Preserve official dataset splits and disclose when patient-level separation cannot be audited.
- Require the documented mask-review process before training.
- A structurally valid mask is not proof of annotation correctness.
- A successful converter test is not evidence of model accuracy or clinical readiness.
