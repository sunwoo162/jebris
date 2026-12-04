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

## 세션 분담 (D28, 2026-12-04 창업자 지시 · D25·D27 레인 통합) — 세션 시작 시 반드시 확인

**Codex 한 명이 모든 작업을 한다.** 제브리스는 워크스페이스 없이도 반드시 독립 동작해야 하며, 워크스페이스 기능은 명령 확장으로만 붙인다 (D29). 예전 A·B·C 레인은 하나로 합쳤다. 시작할 때 구인윤 저장소 `GUINYOON/career-on-codex`의 아래 두 문서부터 읽는다.

1. `docs/program/PLAN.md`: 두 제품(①제브리스 독립 완결, ②워크스페이스=구인윤+이설+Studio 직접 사용)과 명령 카탈로그 연결, 원칙, 완성 순서
2. `docs/program/lanes/CODEX.md`: 읽을 문서, 할 일 순서, 통합·push 절차, 절대 규칙, 진행 기록(§8)

- 대상 저장소는 구인윤(`career-on-codex`), 제브리스(`jebris`), Portfolio Studio(`C:\Users\user\Documents\portfolio-studio`, 로컬 비공개 Git, 원격 금지)다.
- 작업은 `GUINYOON/.worktrees/` 안에서만 한다. 기준 worktree에는 직접 커밋하지 않는다.
- 승인 규칙은 HANDOVER §6과 GO-LIVE 그대로다. Claude는 창업자가 지정한 단건이나 기획만 맡는다.
- 이 절, `PLAN.md`, `CODEX.md` §0~§5는 창업자나 PM만 고친다. 옛 `lanes/A.md`·`B.md`·`C.md`·`README.md`는 이력이다.
