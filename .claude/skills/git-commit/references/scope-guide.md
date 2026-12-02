# Commit Scope Selection Guide

## Priority Rule

**Domain name > Module/layer name**

Always use a domain name. Only fall back to a cross-cutting name when the change genuinely affects many domains or the whole project.

## Discover Scope at Runtime

Do not rely only on a hardcoded list. Determine scope from:

1. `git diff --name-only` — look at changed file paths
2. What the change is about, not which layer it touches. Jebris is layered (`src/main/java/jebris/controller|service|dao|dto|filter|util`, `src/main/webapp/`), so the layer name is never the scope
3. Project conventions in root `AGENTS.md` and career-on `docs/program/WORKFLOW.md` §4 (this repository has no `.claude/rules/`)

Scopes already used in this repository's history (`git log --oneline`): `notify`, `inbox`, `interest`, `main`, `sec`, `ext`, `ai`, `contracts`, `deploy`, `ci`. WORKFLOW §4 also lists `opportunity`, `intake`, `plan`, `devlog`, `team`, `ops`, `academy`, `discord`, `docs`. Feature areas in the app itself: `member`, `schedule`, `chat`, `history`, `mypage`, `voice`.

## Cross-cutting Names (Secondary)

| Scope    | When to use                                           |
|----------|-------------------------------------------------------|
| `global` | Affects multiple domains or the whole project         |
| `ci` / `build` | Build, test runner (`tools/run-tests.*`) or CI workflows |
| `deploy` | `deploy_server.bat`, `tools/deploy-guard.sh`, `tools/server_deploy.sh` (changing them is fine; running the deploy needs founder approval) |
| `docs` / `skills` | Documentation or `.claude/skills/` only        |

## Examples

| Wrong | Correct | Reason |
|-------|---------|--------|
| `fix(filter): 로그인 리다이렉트 수정` | `fix(member): 로그인 리다이렉트 수정` | login belongs to the member domain |
| `feat(dao): 일정 검색 추가` | `feat(schedule): 일정 검색 추가` | DAO is a layer, schedule is the domain |
| `fix(service): 알림 마감 판단 수정` | `fix(notify): 알림 마감 판단 수정` | notification logic is the notify domain |

## Correct Cross-cutting Usage

```
refactor(global): 공통 오류 응답 처리 정리
build(ci): Servlet API 고정 버전으로 컴파일 검사
```
