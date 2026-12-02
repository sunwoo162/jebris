# GitHub Labels Reference

Source of truth: `.github/labels.yml` (shared by career-on, iseol-bot and jebris). If this file and `labels.yml` disagree, `labels.yml` wins.

Per career-on `docs/program/WORKFLOW.md` §5: **one type label + at least one area label**, plus `risk:*` / `priority:*` when needed. Labels are applied on GitHub only after the founder approves PR creation.

## Type (pick exactly 1)

| Label                  | When to use                                               |
|------------------------|-----------------------------------------------------------|
| `enhancement:개선작업`   | New feature, improvement to existing feature, refactoring |
| `bug:버그`              | Bug fix                                                   |
| `documentation:문서화`   | Docs-only changes (README, AGENTS.md, `.claude/skills`, comments) |
| `test:테스트`            | Tests or test harness only                                |
| `chore:관리`            | Build, CI, settings, dependencies                         |
| `release:릴리즈`         | Release preparation or version bump                       |

## Area (pick 1 or more)

For this repository it is almost always `area:jebris`. Add others only when the change really touches them: `area:contracts` (shared v1 contracts/fixtures), `area:plugin` (extensions), `area:docs`, `area:intake`, `area:backend`.

## Risk (add every one that applies)

| Label                   | When to use                                            |
|-------------------------|--------------------------------------------------------|
| `risk:security`         | Auth, authorization, secrets, input validation, CSRF    |
| `risk:external-effect`  | Webhooks, submissions, mail, deploy-affecting changes  |
| `risk:ai-call`          | Adding or changing a Jeb / flash-next / supertonic call |
| `risk:data-migration`   | Oracle schema (`sql/`) or data changes                 |
| `risk:privacy`          | Handling of member profile, schedules or chat logs     |

A `risk:*` change is merged only after founder confirmation (WORKFLOW §5.1).

## Off-limits Labels (do NOT auto-assign)

| Label                          | Reason                                                       |
|--------------------------------|--------------------------------------------------------------|
| `waiting for review:검토 대기`   | Applied manually by the author after the PR is ready         |
| `blocked:차단됨`                 | Applied manually when blocked by another PR/approval         |
| `needs-approval:승인필요`        | Applied manually for founder approval items                  |

`priority:P0`–`P3` may be added when the task already has a priority; do not guess one.

## Quick Decision

```
Bug fix?                    → bug:버그
New feature or improvement? → enhancement:개선작업
Docs only?                  → documentation:문서화
Tests only?                 → test:테스트
Build / CI / settings?      → chore:관리
Release?                    → release:릴리즈
Unsure?                     → enhancement:개선작업
+ area:jebris
+ risk:* if security, AI call, DB schema, personal data or external effect
```
