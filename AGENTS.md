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

**방향 (한 줄):** 제브리스에서 학생이 공고를 보고 → 준비 요청 → 기획안 비교 → 승인하고, Discord로 알림을 받는 흐름 하나를 먼저 끝까지 완성한다 (P5-A: 장학금 1건 + SW 대회 1건). 이 흐름에 붙지 않는 작업은 P5-A 통과 전까지 새로 시작하지 않는다.

**동결 (P5-A 통과 전 착수 금지):** X-4·X-5·X-6·X-7, F-1·F-2·F-3·F-4·F-5, F-8, F-13·F-14·F-15, P4-B, P2-E, P2-F2, P1-H, P1-L, P1-K2, S0-16, S0-19. 이미 통합된 X-2·X-3·X-8·F-6·F-11·P1-I는 고장 수리만 한다.

### Codex A — 흐름·통합 담당 (제브리스 + 구인윤 `/v1`)
- **유일한 통합·push 담당.** 기준 worktree(`career-on-codex`, `jebris`)의 `develop`과 `docs/program/*`(feature-list·PROGRESS·HANDOVER·ROADMAP)은 A만 고친다.
- 소유: 제브리스 저장소 전체, 구인윤 `src/api-v1/`, `src/server.mjs`, `src/v1-staging.mjs`, `src/proposal-drafts.mjs`, `contracts/`.
- 순서:
  1. 정리: 제브리스 `develop` 미push 3커밋(P4-C `ab5ecbc` 포함) push 승인 요청. 통합 끝난 worktree 제거(`career-on-P4-A`, `career-on-P4-C`, `jebris-P4-C`, `career-on-prep-integration-check`). `career-on-P3-A`는 P2-H 브랜치에 흡수됐는지 확인 뒤 제거.
  2. P2-H 준비 요청 (구인윤 API + 제브리스 클라이언트) 통합.
  3. P3-C 승인 멱등·버전 검증.
  4. P3-B 기획안 비교 화면 마무리 (Tomcat 확인).
  5. B의 X-1이 들어오면 P5-A 통합 검수.
  6. P5-A 뒤: S0-02~S0-05·S0-11·S0-12 문서 검수, P3-D·P3-E, F-10.

### Codex B — 공급·알림 담당 (구인윤 백엔드 주변 + Discord)
- `.worktrees/` 안에서만 작업한다. 기준 worktree, `docs/program/*`(단, `API.md`의 자기 절은 예외), A 소유 파일은 고치지 않는다.
- 소유: `apps/discord/`, `src/intake/`, `src/notify/`, `src/outbox-*.mjs`, `src/prep-plan.mjs`, `src/prep-checklist.mjs`, 그리고 `src/` 아래 새 파일.
- `router.mjs`·`server.mjs` 연결이 필요하면 모듈과 테스트까지만 만들고 커밋 메시지에 "연결 요청"을 적는다. 연결은 A가 한다.
- 순서:
  1. X-1 Discord 웹훅 outbox (P5-A 선행, risk:external-effect).
  2. F-7 마감 역산 일정, F-9 서류 체크리스트.
  3. P1-F 중복 후보 그룹.
  4. F-12 수집 상태판.
  5. X-10 → X-9 Discord 입력 (운영 명령 재등록은 승인).
  6. P1-J, F-10b, F-7b.
- 작업이 끝나면 최신 `develop`에 rebase하고 `npm run verify`를 통과시킨다. 커밋 메시지에 `Task:`, verify 수치, risk, 남은 일을 적는다. 이것이 "통합 대기" 신호다. A가 재검증하고 squash한다.

### 공통
- 진행 중 브랜치는 세션당 2개까지. 하나를 통합한 뒤 다음을 시작한다.
- 공유 파일 `package.json`, `package-lock.json`, `apps/discord/package.json`의 테스트 목록을 B가 바꾸면 커밋 메시지에 적는다. A가 통합할 때 합친다.
- 승인 규칙(push, risk 통합, 운영 DB·배포·봇 전환, 실제 AI Hub 호출, 키)은 그대로다. 구인윤 저장소 `docs/program/HANDOVER.md` §6 참고.
- Claude는 창업자가 지정한 단건만 하고, A·B 소유 파일 중 진행 중인 것은 피한다.
- 분담이 바뀌면 이 절(구인윤·제브리스 AGENTS.md 둘 다)과 HANDOVER §2 D25를 함께 고친다.
