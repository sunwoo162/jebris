# Commit & PR Conventions

Source of truth: `guinyoon/career-on` `docs/program/WORKFLOW.md` §4 (commits) and §5 (PRs). Root `AGENTS.md` wins on conflict.

## Commit Message Format

```
<type>(<scope>): <description>

<optional body: why, and what was verified>

Task: <TASK-ID>
Refs: <REQ-ID>                                  (optional)
Co-Authored-By: <AI tool name> <noreply@...>   (when an AI helped write it)
```

- **Types** (English): `feat` / `fix` / `docs` / `test` / `refactor` / `perf` / `chore` / `ci` / `build` / `revert`
  - Older team types `add` / `update` are still accepted (read as `feat` and `feat|refactor`)
- **Scope**: domain name (not module name)
- **Description**: Korean or English, imperative/noun form, no period, max 72 characters
  - Good examples: `fix(notify): expire timed deadlines at the Seoul cutoff`, `feat(inbox): 회원별 기회 알림 저장`, `refactor(schedule): 일정 검색 SQL 정리`
- **`Task:` trailer is required**; a body is allowed
- Each commit is a logical unit that passes `bash tools/run-tests.sh` (a TDD `test: ... red` commit is allowed)
- Forbidden: secrets or personal data in a commit, blanket `git add -A`, `reset --hard`/`clean` over uncommitted work, `--no-verify`

## Scope Rules

Use **domain names** as scope, not module or layer names:

```
// CORRECT
fix(notify): 마감 지난 알림 만료 처리
feat(schedule): 일정 검색 필터 추가
feat(sec): CSRF 토큰 검증 추가

// WRONG — module/layer names as scope
fix(dao): 버그 수정
update(controller): 서블릿 수정
```

Use cross-cutting scope **only** when a change really spans many domains:

```
refactor(global): 공통 오류 응답 처리 정리
ci(build): Servlet API 고정 버전으로 컴파일 검사
```

## PR Title

Same format as a commit subject, e.g. `fix(notify): 복수 마감 알림 판단 수정`. A squash merge turns the PR title into the commit.
