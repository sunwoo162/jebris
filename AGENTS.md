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

## 세션 분담 (D25, 2026-12-03 창업자 지시 · D24 대체) — 세션 시작 시 반드시 확인

Codex 두 세션이 **서로 기다리지 않고 따로** 일한다. 각자 자기 작업을 만들고, 검증하고, `develop`에 올리고, 기록까지 한다. 창업자가 "너는 A" 또는 "너는 B"라고 지정하면 아래 문서 두 개부터 읽는다. 문서는 구인윤 저장소 `GUINYOON/career-on-codex`에 있다.

- `docs/program/lanes/README.md`: 공통 규칙. 소유 범위, 통합·push 절차, 금지 사항
- 자기 브리프 `docs/program/lanes/A.md` 또는 `B.md`: 읽을 문서, 할 일 순서, 진행 기록

| 역할 | 담당 |
|---|---|
| **Codex A** 핵심 흐름 | 제브리스 전체와 구인윤 `/v1`·준비·기획안·승인. 작업 순서는 P2-H → P3-C → P3-B → P5-A |
| **Codex B** 공급·알림 | 구인윤 Discord·수집·알림·준비 일정·체크리스트. 작업 순서는 X-1 → F-7·F-9 → P1-F → F-10b → P1-J → X-10·X-9 → F-12 |

- 두 세션이 만나는 곳은 원격 `develop` 하나다. 먼저 올린 쪽의 커밋을 나중 쪽이 rebase로 받는다.
- 기준 worktree(`career-on-codex`, `jebris`)에는 직접 커밋하지 않는다.
- 진행 기록은 각자 자기 브리프 §8에 남긴다.

**방향:** P5-A 흐름 하나를 먼저 끝까지 완성한다. P5-A는 장학금 1건과 SW 대회 1건으로, 제브리스에서 공고를 보고 → 준비를 요청하고 → 기획안을 비교하고 → 승인한 뒤 → Discord 알림을 받는 흐름이다.

**동결 (P5-A 통과 전 착수 금지):** X-4·X-5·X-6·X-7, F-1·F-2·F-3·F-4·F-5, F-8, F-13·F-14·F-15, P4-B, P2-E, P2-F2, P1-H, P1-L, P1-K2, S0-16, S0-19. 이미 통합된 X-2·X-3·X-8·F-6·F-11·P1-I는 고장 수리만 한다.

- 승인 규칙은 구인윤 `docs/program/HANDOVER.md` §6 그대로 적용한다.
- Claude는 창업자가 지정한 단건만 한다.
- 이 절과 `lanes/README.md`는 창업자나 PM만 고친다.
