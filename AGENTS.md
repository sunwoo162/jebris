# AGENTS.md — 제브리스 (J.E.B.R.I.S)

메인 제품. 말로 묻고 음성으로 답하는 학생용 AI 비서 웹 서비스.
여러 저장소에 걸친 기준(작업 목록, 아키텍처, 커밋·PR 규칙)은 `guinyoon/career-on` 저장소의 `docs/program/`에 있다. 로컬에서는 `../career-on-codex/docs/program/`이다. **세션을 시작하면 그 폴더의 README.md 루틴을 먼저 따른다.**

## 구조
- `src/main/java/jebris/` — `controller`(Servlet) / `service`(AssistantService, JebService, OpportunityBrief) / `dao`(JDBC) / `dto` / `filter` / `util`
- `src/main/webapp/` — JSP 뷰(`WEB-INF/views`), `js/`(jarvis·holo·gestures·vision·clap)
- `src/test/java/` — 테스트. 각 `*Test` 클래스는 `main`에서 실패 시 예외를 던진다
- `sql/` — Oracle 스키마 (MEMBER, SCHEDULE, CHAT_LOG)
- 확장 구조(계획): `docs/program/ARCHITECTURE.md §6`, ADR-013

## 명령
- 테스트: `bash tools/run-tests.sh` 또는 `powershell tools/run-tests.ps1` (Oracle·Tomcat 불필요. 종료 코드 0이 통과)
- 전체 컴파일 검사: 환경 변수 `JEBRIS_SERVLET_API=<servlet-api.jar>`를 설정한 뒤 위 명령
- 로컬 실행: `start_jebris.bat` (Tomcat 10.1, Oracle XE 필요)

## 반드시
- 사용자 개인 데이터(프로필, 일정, 대화)는 이 서비스 밖으로 보내지 않는다. 확장에는 최소 필드만 보낸다.
- 규칙으로 판단할 수 있는 요청에 flash-next를 호출하지 않는다 (ADR-014).
- JDBC는 `PreparedStatement`만 쓴다. 사용자 문구는 한국어 해요체로 쓴다.
- 동작을 바꾸면 테스트를 추가하고 `tools/run-tests`를 통과시킨다.

## 금지 (창업자 승인 없이)
- `deploy_server.bat` 실행 (학교 서버 운영 배포). P0-07 이후 `tools/deploy-guard.sh`가 깨끗한 작업 트리와 upstream/main에 합쳐진 HEAD만 허용한다. 검사를 우회하는 `--allow-unmerged`도 창업자 승인이 필요하다
- `publish_github.bat`, `git push`, PR 생성
- `config.properties`, `local.bat`, API 키를 커밋하거나 출력하는 것 (`.claude/hooks/secret-guard.sh`가 막는다)
- `sql/02_schema.sql` 재실행 (기존 테이블을 DROP한다)

## 세션 분담 (D22, 2026-12-02 창업자 결정) — 세션 시작 시 반드시 확인
여러 AI 세션이 동시에 일한다. 자기 영역 밖의 브랜치·worktree·문서 줄은 건드리지 않는다.

| 세션 | 맡는 영역 (feature-list ID) |
|---|---|
| Codex | 공고 준비·기획안·Discord: P2-H, P3-A~C, F-7, F-9, P1-F, X-1, X-9, X-10 |
| Claude | AI: P4-A, P4-B, P4-C와 제브리스 AI 연결 |

- 영역에 없는 새 작업은 착수 전에 창업자에게 어느 세션이 맡을지 묻는다.
- 다른 세션의 브랜치를 rebase·커밋·수정하지 않는다. 문제를 발견하면 PROGRESS에 리뷰 메모로 남긴다.
- `develop` 통합 직전에 최신 `develop`을 받아 다시 검증한다. 공유 파일(`JebService.java`, `ExtensionTransport.java` 등) 충돌은 나중에 통합하는 쪽이 해결한다.
- 인수인계 문서(구인윤 저장소 `docs/program/HANDOVER.md`, `PROGRESS.md`, `feature-list.json`)는 자기 영역의 줄·항목만 고친다. 커밋 전에 `git status`로 다른 세션의 미커밋 수정이 없는지 확인한다.
- GitHub push는 한 세션만 한다. 담당: **미정 (창업자 결정 대기)** — 정해지기 전에는 어느 세션도 push하지 않는다.
- 분담이 바뀌면 이 절과 구인윤 저장소 `docs/program/HANDOVER.md` §2 D22를 함께 고친다.
