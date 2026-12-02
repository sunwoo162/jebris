---
name: git-commit
description: Create local Git commits by splitting changes into logical units following the project conventions (Conventional Commits + required Task trailer, see AGENTS.md and career-on docs/program/WORKFLOW.md §4). If on develop, creates a task branch first. Never pushes.
allowed-tools: Bash
---

Rules source: root `AGENTS.md` (wins on conflict) and `guinyoon/career-on` `docs/program/WORKFLOW.md` §2 (branches) and §4 (commits). Locally: `../career-on-codex/docs/program/WORKFLOW.md`.

This skill only creates **local** commits. `git push`, PR creation, `publish_github.bat` and `deploy_server.bat` need explicit founder approval (`AGENTS.md` §금지) and are not part of this skill.

## Step 0 — Branch Check (Required)

Check the current branch first:

```bash
git branch --show-current
```

**If current branch is `develop` (or `main`):**

All task work branches off `develop` and goes back via review. Do not commit directly on `develop` or `main`.

1. Analyze all changes with `git status` and `git diff`
2. Infer a branch name:
   - Format: `<type>/<TASK-ID>-<short-english-slug>` — TASK-ID is the `id` in career-on `docs/program/feature-list.json`
   - Examples: `feat/P2-C-opportunity-inbox`, `fix/P0-07-deploy-committed-only`, `docs/S0-14-skills-guide`
   - If no task ID is known, ask the user instead of inventing one
3. Create and checkout the branch:
   ```bash
   git checkout -b <type>/<TASK-ID>-<slug>
   ```
   For parallel work, prefer a separate worktree: `git worktree add ../.worktrees/jebris-<TASK-ID> -b <branch> develop`
4. Proceed with the commit flow below

**If current branch is NOT `develop`/`main`:** proceed directly to the commit flow.

---

## Commit Message Rules

Format ([Conventional Commits](https://www.conventionalcommits.org/)):

```
<type>(<scope>): <description>

<optional body: why, and what was verified>

Task: <TASK-ID>
Co-Authored-By: <AI tool name> <noreply@...>   (only when an AI helped write it)
```

- **Types**: `feat` / `fix` / `docs` / `test` / `refactor` / `perf` / `chore` / `ci` / `build` / `revert`
  - The team's older `add` / `update` types are still accepted (read as `feat` and `feat|refactor`), but prefer the standard types for new commits
- **Scope**: domain name, not module name — read `${CLAUDE_SKILL_DIR}/references/scope-guide.md`; for type/scope conventions read `${CLAUDE_SKILL_DIR}/references/commit-conventions.md`
- **Description**: Korean or English, imperative/noun form, no period, max 72 characters
  - Good examples: `fix(notify): expire timed deadlines at the Seoul cutoff`, `feat(sec): CSRF 토큰과 로그인 제한 추가`
- **`Task:` trailer is required.** A body is allowed (and encouraged for the "why" and verification)

## Commit Flow

1. Inspect changes: `git status`, `git diff`
2. If behavior changed, run `bash tools/run-tests.sh` (or `powershell tools/run-tests.ps1`) and confirm exit 0 before committing (`AGENTS.md` §반드시)
3. Categorize into logical units (feature / bug fix / refactoring / etc.); each unit should pass the tests
4. For each group:
   - Stage only the relevant files by path with `git add <path>...` — never a blanket `git add -A` / `git add .`
   - Never stage `config.properties`, `local.bat`, `*.jar`, or anything containing API keys, passwords or personal data
   - Write a commit message following the rules above
   - Commit with a message file or multiple `-m` flags so the `Task:` trailer is on its own paragraph
   - Do not use `--no-verify`
5. Verify with `git log --oneline -n <count>`
6. Stop. Do not push.
