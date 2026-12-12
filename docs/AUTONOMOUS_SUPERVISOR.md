# Autonomous Supervisor

## Purpose
Reduce routine user approvals by allowing safe, reversible engineering steps to proceed automatically while preserving hard stops for uncertain or high-impact decisions.

## Authority
The supervisor may:
- Continue to the next planned engineering task after all required checks pass.
- Retry transient CI failures within a bounded retry policy.
- Prepare corrective commits on the current feature branch when a reproducible defect is understood and covered by tests.
- Update the PR with evidence, test results, and remaining blockers.

The supervisor must not:
- Merge to the default branch, deploy, publish a medical model, or alter production data automatically.
- Treat missing, skipped, queued, cancelled, or infrastructure-blocked checks as PASS.
- weaken validation thresholds or delete failing tests merely to obtain a green result.
- fabricate, relabel, or pair medical images/annotations without verified identity and provenance.
- start model training until dataset validation and required annotation review are complete.
- claim clinical validity from software tests or research metrics.

## State machine
1. INSPECT: verify branch, PR base/head, current commit, diff, and workflow status.
2. DEVELOP: implement one bounded task on the existing feature branch.
3. TEST: run syntax checks, focused unit tests, regression tests, and applicable CI.
4. AUDIT: review the diff, data contracts, security implications, and test evidence separately from implementation.
5. DECIDE:
   - PASS: continue to the next safe task.
   - FAIL: stop the pipeline, report the defect, and correct only when root cause is established.
   - NEEDS_HUMAN_REVIEW: pause for decisions involving clinical meaning, uncertain annotation correspondence, privacy, security, production release, or unavailable evidence.
6. REPORT: record commit SHA, tests, CI links, verdict, and next action.

## Approval policy
Routine reversible code changes do not require a separate user message when the task is already authorized. User silence is not consent for irreversible actions or clinical decisions. The supervisor must pause for those actions.

## Independence and evidence
The deterministic checks and developer review are not independent AI models. The separate API reviewer becomes active only after its credentials and model identifier are configured. Until then, its verdict is NEEDS_HUMAN_REVIEW and the combined gate cannot PASS. GitHub Actions is an execution check. A PASS requires successful, completed checks on the exact commit being evaluated, plus the external review verdict and source/diff evidence.

## Operational limitation
This document defines repository policy. It does not itself create a continuously running AI agent or grant background access to GitHub. Background execution requires a configured agent/automation runner with repository permissions and explicit schedule or trigger.


## Independent AI reviewer (GitHub Actions)

The repository now includes `.github/workflows/independent-supervisor.yml` and
`tools/independent_supervisor.py`. On relevant pushes to the ARCADE converter
branch, the workflow compiles the Python sources, runs the full Python
regression suite and synthetic smoke test, then requests a separate review
from an OpenAI-compatible chat-completions endpoint.

### One-time connection

In GitHub, open **Settings → Secrets and variables → Actions** for this
repository and configure:

- Repository secret `SUPERVISOR_API_KEY`: API key from the independent model
  provider. Never put this key in source code, a commit, or a chat message.
- Repository variable `SUPERVISOR_MODEL`: exact model identifier supported
  by that provider.
- Optional repository variable `SUPERVISOR_API_BASE_URL`: HTTPS API base
  URL. If omitted, the runner uses `https://openrouter.ai/api/v1`.

The endpoint must implement the OpenAI-compatible
`POST /chat/completions` contract. API usage may be billed separately by the
chosen provider. The repository does not contain or provision an API key.

Until the secret and model variable are configured, the external-review
verdict is **NEEDS_HUMAN_REVIEW** and the workflow fails closed. Passing local
tests alone is not a PASS for this combined gate.

### Privacy and limits

The reviewer receives only diffs for allow-listed source, test, workflow, and
documentation file types. Files under data/dataset/annotation/patient-data
paths and common medical-image/model-artifact formats are not sent. A change
that adds such artifacts is blocked by static checks. Do not commit credentials
or identifiable medical information to any repository path.

The AI reviewer is advisory and can make mistakes. Static checks and tests
cannot establish anatomical correctness or clinical validity. Its PASS is
evidence for code review only; it does not authorize dataset pairing, model
training, clinical use, deployment, or PR merge. The workflow has read-only
repository permissions and does not merge or deploy.
