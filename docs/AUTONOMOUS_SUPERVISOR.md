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
The developer and supervisor roles are separate review passes, not independent AI models. GitHub Actions is an execution check. A PASS requires successful, completed checks on the exact commit being evaluated, plus source/diff review.

## Operational limitation
This document defines repository policy. It does not itself create a continuously running AI agent or grant background access to GitHub. Background execution requires a configured agent/automation runner with repository permissions and explicit schedule or trigger.
