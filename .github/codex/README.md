# Sol pull request review

The [workflow](../workflows/codex-review.yml) reviews pull requests to the default
branch with GPT-6.2 Sol on GitHub-hosted Linux. GitHub sends the text diff,
previous Sol findings and root AGENTS.md guidance to the OpenAI Responses API. The reviewer has no tools or repository access. Keep
private material and credentials out of commits. Never check out a proposed
revision in this privileged workflow. Authors without write access need a
maintainer to run **Actions → Sol PR review → Run workflow** on the default
branch for the PR number and its exact current head SHA. Use the same procedure
to retry after a failure. Leave both inputs blank to test the connection.

Each new commit needs its own successful **Sol Code Review** status once
enforced. Open a finding on the Files changed tab, push a correction or explain
why you accept it and select **Resolve conversation**. Sol may resolve outdated
threads it created when the new code demonstrates a fix and GitHub grants
permission. Only the isolated resolution job has contents write access in
this workflow. It runs trusted default-branch code with a short-lived GitHub
Actions token and receives no environment secrets. Check the linked threads
after each review. Sol skips threads with replies visible at the last check.
A reply can arrive during resolution. Reopen any discussion that still
needs attention. Builds, human reviews and rights checks remain independent.

Maintainers restrict the **codex-review** environment to the default branch and
set **OPENAI_API_KEY** there. Review changes to protected workflows carefully.
Sol reviews text changes. The final summary counts excluded binary files.
A successful review is neither a release decision nor a rights clearance.

## Review only the current change (SOL-3)

The first review compares the proposed tree with its merge base. On later
runs Sol compares the last fully published review on this PR with the exact
new head. The final bot summary must identify this repository, its run and
the reviewed commit. Earlier Sol summaries also qualify. Findings posted
before an interruption do not advance the checkpoint. Multiple pushes since
the last completed review stay together. The same tree needs no model call.

Both jobs independently find the checkpoint in the PR review history.
If the recorded commit cannot be fetched, or the checkpoint changes between
analysis and publication, the run fails. Recheck before each review write. Restore access to the snapshot and
retry. After a rebase use the two snapshots directly. Exclude files that only
changed on the target branch. For files modified on both branches, check
individual lines against both versions of the PR. In a shared hunk, target-only
lines carry a context label and cannot receive findings. The summary names the comparison
point. Compare its file count with the incremental change, which can be much
smaller than the Files changed tab.

Review each change for its effect on adjacent logic, callers, contracts and
tests. Use up to eight unchanged lines on each side for context. For Java and
Python the planner can also include short examples of qualified calls such as
`Foo.check(...)` to declarations visible in the patch. This is a text search
in the head tree. It takes up to 128 distinct names and four example lines
of at most 240 characters per changed file. Drop optional examples before
splitting an oversized file. Instance dispatch, aliases and
other indirect links may need a human check. Keep private data out of source
and tests. Only edited lines may anchor findings. An incremental deletion
is reported in a review body with the old commit ID because the GitHub LEFT
side refers to a different snapshot.

## Complete text coverage (SOL-1)

Review every changed text line in the SOL-3 comparison. Recover omitted
patches from Git blobs without checking out the proposed revision. Split by
file and, when needed, by line with absolute diff offsets. Each request must
fit within 500,000 UTF-8 bytes for the serialized HTTP body, including instructions, schema, guidance and previous
findings. Publish success only after every request completed and the combined
result was checked against the current diff. Never use a partial review as a
passing result.

Git must support `--attr-source`. Text classification follows the trusted base
commit, so a proposed attributes file cannot hide its own changes.
Both preparation and publication fetch the base, checkpoint and GitHub PR ref
into a temporary bare repository. The Git client reads no worktree, submodules,
external diff helpers or text conversion programs. The publisher checks the
head, base and digest of the reconstructed changes. The GitHub files endpoint
may omit a patch or report zero changes, so it is not the source of the text.

Run `python3 -IB .github/codex/test_review.py` locally. In the run log check
the file and part counts and one completion per part. The target is 200,000
bytes. Up to three requests run in parallel. Each may return up to 15 findings.
Transient failures and invalid responses have at most three retries. Review
cost grows with input size and retries. The model sees only the files and
previous findings in its request. Cross-file interactions across requests
still need human review. A split file cannot automatically close a thread.

Look for groups of up to 15 inline comments, followed by the completion
summary on the exact head. If GitHub refuses inline positions, the findings
appear in a review body with locations. Invalid UTF-8 text, an indivisible
changed line or history above the request budget, or a compressed report above
400,000 base64 characters stops the run. Reduce the change if it hits these
limits. If either revision moved, rerun with the current head. Keep manual
review separate from the automated completion status.

A file type change can have separate removal and addition patches for one
path. Both text sides are included. An empty comparison produces a zero-part summary
without a model call. On the first review Git and GitHub must agree on the
PR file count. On later reviews GitHub still counts the entire PR.

When splitting, Sol can omit oversized unchanged context.
Each added line carries its absolute RIGHT number. Each removed line carries
its original LEFT number. This lets Sol flag a deletion even when no new
line replaces it. The publisher validates both the location and the side.

## Resolving confirmed fixes (SOL-2)

After a complete review, the publisher selects open Sol threads on earlier
commits that GitHub marks outdated and the model explicitly identifies as
fixed in a complete file. Before posting any part of the review, it prepares the
complete list and a matrix of starting offsets. Each isolated `resolve` job
validates the full handoff and processes only its own slice. The review body may shorten its link list to fit the comment
budget. The job output carries the exact count and four chunks of compressed
data under the existing 400,000-character transport budget. The matrix has at most 256 jobs of up to
250 candidates each. Exceeding either budget fails before any review is posted. A missing chunk or mismatched count stops all writes.

The jobs run one at a time with independent timeouts and fail-fast disabled.
Inspect each offset's log in groups of 50. Before each write
the job checks the PR identity, open state, head and target branch, the
root author, marker and earlier commit, the outdated flag and the absence
of replies. The log gives the thread ID and outcome. A new head, a closed
or retargeted PR or a rate limit can stop processing. Individual failures
leave the remaining candidates in the queue and cause a failed job at the
end. The review status describes publication. Open conversations can still
block merging. Resolve current positions, replies and accepted findings
manually after verification.

Run the offline tests above first. For an interrupted run with valid
publisher outputs and the same PR revision, select the failed **resolve** matrix job in
the original Actions run and re-run that job after any cooldown. GitHub
reuses the publisher outputs. Only the selected slice is checked again. The job skips previously resolved threads.
It has no model key and makes no model request. Do not select the whole
workflow or the analysis job for this recovery. A retry uses the original
workflow revision and cannot recover candidates omitted by an older version.
Allow one second between writes and up to 150 minutes per slice. In a
multi-slice run, a resolver detecting a rate limit holds the serial slot for
at least one minute and respects longer retry or exhausted quota reset
deadlines before failing. This wait consumes runner time. If the job is
cancelled or times out, check the quota before retrying. GitHub quotas
and permissions still apply. If the outputs are incomplete, inspect the
publisher log and handle remaining conversations manually.
