---
name: write-pr
description: Draft PR title, body, and labels from commits since the base branch (develop), following career-on WORKFLOW.md §5 and .github/PULL_REQUEST_TEMPLATE.md. Creating the PR on GitHub (push + gh pr create) requires explicit founder approval; without it, stop at the draft.
allowed-tools: Bash(git branch:*), Bash(git log:*), Bash(git diff:*), Bash(git status:*), Bash(cat *:*), Read, Write
---

## Approval gate (read first)

Root `AGENTS.md` §금지 forbids `git push` and PR creation without explicit founder approval, and career-on `docs/program/WORKFLOW.md` §5.1 says that until push is approved, work is integrated locally instead of via PRs.

- Steps 1–4 (draft) are local and can always run.
- **Step 5 (push + `gh pr create`) runs only after the founder has explicitly approved it in this session.** Without approval, stop after Step 4 and give the draft to the user so the coordinator can use it for the local integration report.
- Never run `publish_github.bat` or `deploy_server.bat` from this skill.

## Step 1 — Gather Context

```bash
git branch --show-current
git log develop..HEAD --oneline 2>/dev/null || git log --oneline -15
git diff develop...HEAD --stat 2>/dev/null || git diff HEAD~5...HEAD --stat
git diff develop...HEAD 2>/dev/null || git diff HEAD~5...HEAD
```

Use the local `develop` (task branches start from it). If `origin/develop` is newer and already fetched, you may compare against it instead; do not fetch or push without need.

Also read the PR template:

```bash
cat .github/PULL_REQUEST_TEMPLATE.md
```

## Step 2 — Determine Labels

Read `${CLAUDE_SKILL_DIR}/references/labels.md`: one type label, one or more area labels, and `risk:*` labels when applicable.
Read `${CLAUDE_SKILL_DIR}/references/commit-conventions.md` for type and scope naming rules.

## Step 3 — Generate PR Content

**Title** — Generate 3 options in the commit-subject format `type(scope): description` (WORKFLOW §5):
- Type: `feat` / `fix` / `docs` / `test` / `refactor` / `perf` / `chore` / `ci` / `build` / `revert`
- Scope: domain name inferred from what changed (`notify`, `schedule`, `sec`, ...), not a layer name like `dao` or `controller`. Use `global` only for truly cross-cutting changes
- Description: Korean or English, concise, no emojis, no period, max 72 characters total
- A squash merge turns this title into the commit, so it must stand alone in `git log --oneline`

**Body** — Fill every section of `.github/PULL_REQUEST_TEMPLATE.md`; required ones (WORKFLOW §5):
- Task ID and REQ ID, 목적, 변경 요약, 트레이드오프·고려한 대안
- **검증 증거**: the exact command(s) actually run, exit code and pass/fail/skip counts (e.g. `bash tools/run-tests.sh` → exit 0). Write "미실행" for anything not run. Never invent results
- 실패 모드·영향 범위, 롤백, 문서, and the 보안 체크 section (required when any `risk:*` label applies: auth, secrets, external effects, AI calls, personal data, DB schema)
- Style: Korean 합쇼체 (`~하였습니다`, `~되었습니다`), no emojis, max 2500 characters
- Wrap identifiers in backticks: class names (`ScheduleDAO`), methods, annotations (`@WebServlet`), file names (`config.properties`), config keys, SQL objects
- Never paste API keys, passwords, `config.properties` contents or personal data

## Step 4 — Write Body & Show Preview

Write the body to `PR_BODY.md` (do not commit this file), then display:

```
## PR 제목 후보
1. [title1]
2. [title2]
3. [title3]

## 선택된 라벨
- label1, label2

## PR 본문 미리보기
[body content]
```

Use AskUserQuestion to ask which title to use (options 1/2/3).

If founder approval for push + PR creation has not been given, **stop here** and leave `PR_BODY.md` for the user (or remove it after the user has copied it).

## Step 5 — Create PR (founder approval required)

Only with explicit founder approval. The branch must already be pushed with that approval. Run the creation script with the confirmed title and labels:

```bash
bash "${CLAUDE_SKILL_DIR}/scripts/create-pr.sh" "<confirmed-title>" "PR_BODY.md" "<label1>,<label2>"
```

The script targets `develop` for task branches and `main` for `develop` (release). Check the base it prints before confirming.

After creation, display the PR URL.
Cleanup: remove `PR_BODY.md`.
