---
name: resolve-reviews
description: Collect PR review comments, critically assess each one against project conventions (AGENTS.md, career-on WORKFLOW.md) and the real stack (Java 17, Jakarta Servlet 6, JSP, JDBC, Oracle 11g XE), apply valid ones as local commits, and draft replies. Pushing and posting replies require explicit founder approval.
disable-model-invocation: true
allowed-tools: Bash(bash *get-pr-data.sh:*), Bash(gh pr view:*), Bash(gh repo:*), Bash(git add:*), Bash(git commit:*), Bash(git log:*), Bash(git rev-parse:*), Bash(bash tools/run-tests.sh:*), Bash(rm -rf .pr-tmp:*), Edit, Read
---

## Approval gate (read first)

Root `AGENTS.md` §금지 forbids `git push` and other outward actions without explicit founder approval. In this skill:

- Steps 1–4 are local (reading PR data, editing files, local commits) and can run normally.
- **Step 5 (`git push`) and Step 6 (posting GitHub replies via `gh api`) run only after the founder has explicitly approved them in this session.** Without approval, stop after Step 4 and hand the report plus drafted replies to the user.
- Never force-push (`.claude/hooks/command-guard.sh` blocks it anyway).

## Step 1 — Collect PR Data

```bash
bash "${CLAUDE_SKILL_DIR}/scripts/get-pr-data.sh"
```

This only reads from GitHub (`gh pr view`, `gh api` GET) and writes to `.pr-tmp/`.

Output files:
- `.pr-tmp/pr_comments.json` — inline review comments (id, path, line, body, user)
- `.pr-tmp/pr_changed_files.txt` — changed files
- `.pr-tmp/pr_commits.txt` — commits in this PR
- `.pr-tmp/pr_diff.txt` — full diff

Also fetch repo and PR metadata:

```bash
gh repo view --json nameWithOwner -q .nameWithOwner
gh pr view --json number,baseRefName -q '{number: .number, base: .baseRefName}'
```

## Step 2 — Load Rules and Assess Each Comment

Before assessing any comment, read the project rule sources in full:

1. Root `AGENTS.md` (`CLAUDE.md` just includes it)
2. career-on `docs/program/WORKFLOW.md` (locally `../career-on-codex/docs/program/WORKFLOW.md`) — commits, PRs, review criteria, Definition of Done
3. `.claude/skills/security-checklist/SKILL.md` — for security-related comments
4. `.github/PULL_REQUEST_TEMPLATE.md`

This repository has no `.claude/rules/`, `.gemini/styleguide.md` or `CONTRIBUTING.md`.

**Rule priority**: `AGENTS.md` > `WORKFLOW.md` > skills under `.claude/skills/` > general best practice

For each comment in `pr_comments.json`, apply the following **layered judgment criteria**:

### Judgment criteria (priority order)

1. **Project conventions** (primary): rules from the sources above
   - e.g. JDBC uses `PreparedStatement` only, user-facing text is Korean 해요체, user personal data never leaves the service, no flash-next call for rule-decidable requests (ADR-014), behavior changes need tests, commit format and `Task:` trailer
2. **Language/platform best practices** (secondary): Java 17, Jakarta Servlet 6 / Tomcat 10.1 (`jakarta.*`, not `javax.*`), JSP with `H.e(...)` escaping, plain JDBC with try-with-resources, Oracle 11g SQL (no `FETCH FIRST`, no identity columns — use sequences)
   - Apply only when no matching project rule exists
   - Comments that assume Spring, Kotlin, JPA, Gradle or Maven do not apply as written; judge the underlying intent against the real stack

### Verdicts

- **VALID**: reviewer is correct → attempt a local code fix
- **INVALID**: reviewer is wrong with a clear refutation → skip, draft refutation reply
- **PARTIAL**: intent is correct but application method or scope is ambiguous → confirm with AskUserQuestion

Always cite a specific source in the rationale (e.g. `AGENTS.md §반드시 (PreparedStatement)`, `WORKFLOW.md §4`, `security-checklist §3 XSS`).

## Step 3 — Act on Each Verdict

### VALID → Local fix

1. Read the target file with the Read tool
2. Apply the reviewer's concern with the Edit tool
3. Run `bash tools/run-tests.sh` and confirm exit 0
4. Commit locally following `.claude/skills/git-commit` rules (Conventional Commits + `Task:` trailer; stage files by path)
5. Record the short commit hash for the reply:
   ```bash
   git rev-parse --short=7 HEAD
   ```

On failure (edit or tests): record the reason and fall back to PARTIAL.

### INVALID → Skip

Do not modify any code. Record the refutation rationale for the reply draft.

### PARTIAL → Confirm with AskUserQuestion

Use the AskUserQuestion tool to ask:

```
PARTIAL: [file:line] (reviewer)
Review: "..."
Rationale: ...
Accept? (y / n / s = skip for now)
```

- `y`: treat as VALID, attempt code fix
- `n`: treat as INVALID, skip
- `s` / other: record as PENDING

## Step 4 — Print Report and Reply Drafts

```
## resolve-reviews Results

| # | Reviewer | File | Verdict | Rationale | Action |
|---|----------|------|---------|-----------|--------|
| 1 | alice | ScheduleDAO.java:45 | VALID | AGENTS.md §반드시 (PreparedStatement) | Fixed locally (abc1234) |
| 2 | bob | MainServlet.java:34 | INVALID | WORKFLOW.md §4 | Skipped |
| 3 | alice | main.jsp:56 | PARTIAL | - | PENDING |
```

Below the table, list the drafted reply for each comment using `${CLAUDE_SKILL_DIR}/references/reply-formats.md`, plus the test command and exit code.

If the founder has not approved pushing and posting, **stop here**.

## Step 5 — Push Commits (founder approval required)

Only with explicit founder approval. Push the fixes before posting replies so the referenced commit hashes are visible on GitHub:

```bash
git push
```

Never use `--force`.

## Step 6 — Post GitHub Replies (founder approval required)

Only with explicit founder approval. Post an inline reply for each comment. Always quote `path` and `comment_id` to prevent shell injection.

```bash
gh api "repos/<owner>/<repo>/pulls/<pr_number>/comments/<comment_id>/replies" \
  -f body="<reply_body>"
```

## Step 7 — Cleanup

```bash
rm -rf .pr-tmp
```
