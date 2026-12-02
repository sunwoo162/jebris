# Skills

Claude에서 `/skill-name` 으로 호출하는 재사용 가능한 작업 단위입니다.
이 표에는 `.claude/skills/` 아래에 실제로 있는 스킬만 적습니다. 스킬을 추가·삭제하면 이 표도 함께 고칩니다.

## 먼저 알아 둘 것

- 프로젝트 스택: Java 17(`--release 17`) · Jakarta Servlet 6 / Tomcat 10.1 · JSP · JDBC(`PreparedStatement`만) · Oracle 11g XE. Spring·Kotlin·JPA·Gradle·Maven은 쓰지 않습니다.
- 검증 명령: `bash tools/run-tests.sh` 또는 `powershell tools/run-tests.ps1` (Oracle·Tomcat 불필요, 종료 코드 0이 통과).
- 기준 규칙은 루트 `AGENTS.md`(`CLAUDE.md`가 이 파일을 불러옴)와 `guinyoon/career-on` 저장소의 `docs/program/WORKFLOW.md`입니다. 스킬 내용이 이 둘과 다르면 `AGENTS.md`가 우선합니다.
- **창업자 승인 없이 하지 않는 일** (`AGENTS.md` §금지): `deploy_server.bat`·`publish_github.bat` 실행, `git push`, PR 생성, `config.properties`·`local.bat`·API 키 커밋·출력, `sql/02_schema.sql`·`setup_db.bat` 재실행(기존 테이블 DROP). 아래 스킬 중 push·PR·GitHub 답글처럼 밖으로 나가는 단계는 승인이 있을 때만 진행합니다.

## Git 워크플로우

| 스킬                                            | 설명                                                                                                  |
|-----------------------------------------------|-----------------------------------------------------------------------------------------------------|
| [git-commit](./git-commit/SKILL.md)           | 변경사항을 논리적 단위로 나눠 Conventional Commits + `Task:` 트레일러로 로컬 커밋. `develop`에 있으면 작업 브랜치를 먼저 만듦. push는 하지 않음 |
| [write-pr](./write-pr/SKILL.md)               | base 브랜치 이후 커밋으로 PR 제목·본문·라벨 초안 작성. 실제 PR 생성(`gh pr create`)은 창업자 승인 후에만                      |
| [resolve-reviews](./resolve-reviews/SKILL.md) | PR 리뷰 코멘트를 `AGENTS.md`·WORKFLOW 기준으로 판단하고 유효한 지적은 로컬 커밋으로 반영. push·답글 게시는 창업자 승인 후에만              |

## 코드 품질

| 스킬                                                      | 설명                                                                              |
|---------------------------------------------------------|---------------------------------------------------------------------------------|
| [security-checklist](./security-checklist/SKILL.md)     | JSP·Servlet·JDBC·Oracle 보안 점검: 하드코딩 비밀값, SQL 인젝션, JSP XSS, 세션·권한·CSRF, 비밀번호 저장, 오류 노출 |
| [systematic-debugging](./systematic-debugging/SKILL.md) | 오류·스택 트레이스·`ORA-` 코드·HTTP 4xx/5xx가 나왔을 때 수정 전에 실행. 증상 → 가설 → 검증 → 최소 수정                |

## 설계

| 스킬                              | 설명                                                                   |
|---------------------------------|----------------------------------------------------------------------|
| [planning](./planning/SKILL.md) | 숨은 요구사항·트레이드오프·제약을 한 번에 한 질문씩 인터뷰로 찾아낸 뒤 구현 명세를 작성. 제품 코드는 쓰지 않음 |

## 스킬이 아닌 것 (참고)

- `.claude/hooks/` — `.claude/settings.json`에 등록된 PreToolUse 훅입니다. 호출하는 것이 아니라 도구 실행 전에 자동으로 돌며, 막을 때는 exit 2로 끝냅니다.
  - `secret-guard.sh` (Write·Edit·MultiEdit): API 키·토큰·개인 키·`jeb.apiKey=<실제 값>`처럼 보이는 내용을 파일에 쓰려 하면 막습니다. `.env` 류 파일과 `YOUR_`·`xxxx` 같은 자리표시자는 통과합니다.
  - `command-guard.sh` (Bash): `rm -rf /`·`~`·`*`·`.`, `git push --force`, `git reset --hard`, `git clean -f`, `DROP USER|TABLESPACE|DATABASE`, 디스크 포맷처럼 되돌릴 수 없는 명령을 막습니다. force 없는 `git push`, `deploy_server.bat`, `setup_db.bat`은 훅이 막지 않으므로 `AGENTS.md` 규칙으로 지킵니다.
- `.claude/agents/` — 서브에이전트 정의입니다. 목록은 `.claude/agents/README.md`를 봅니다.
- 이전 표에 있던 `code-review`, `test`, `api-design`, `kotlin-spring-arch`, `plan-deep-dive`, `migration-guide`, `kotest-guide`는 이 저장소에 없습니다(Kotlin/Spring 프로젝트에서 가져온 목록이었음). 테스트는 `bash tools/run-tests.sh`, 설계 인터뷰는 `planning`, 보안 점검은 `security-checklist`를 씁니다.
