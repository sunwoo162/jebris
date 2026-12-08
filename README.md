# J.E.B.R.I.S (제브리스)

말로 묻고 음성으로 답을 듣는 AI 비서 웹 서비스
Java · JSP/Servlet · JDBC · Oracle Database · HTML/CSS/JavaScript · 제브 AI Hub

F-14 개발 기록 질의는 활성화된 devlog 확장에서 최근 PR·이번 주 팀 활동·공모전 진행·디자인 변경·남은 업무·CI 기록을 조회합니다. `PRJ-1 공모전 어디까지 됐어?`처럼 프로젝트 ID를 말하면 그 ID만 전송하고, 여러 프로젝트가 연결되면 먼저 선택을 요청합니다. 원 발화·개인 일정·대화 기록은 보내지 않습니다. 확장 답변은 LLM·TTS로 보내지 않습니다.

F-1 원장에 없는 필드는 기본 모드에서 미확인으로 답합니다. 백엔드에서 `CAREERON_V1_DEVLOG_GITHUB_PUBLIC=true`를 명시하면 승인된 토큰 없는 공개 GitHub GET으로 PR 작성자·상태·head SHA·CI 상태를 읽습니다. 한도 초과 시 확인 시각을 밝힌 이전 공개 캐시 또는 대기로 답하며 PR과 CI의 확인 시각은 구분합니다. 실패 로그·원인은 조회하지 않습니다. 규칙 템플릿으로 AI 0회이며 Figma·AI Hub 실호출은 연결하지 않았습니다. 운영 설정·배포는 별도 승인이고 기존 확장 설정·사용자 연결 파일·devlog 토큰·`CAREERON_V1_DEVLOG_BINDINGS`와 같은 workspace의 활동·업무 범위도 필요합니다. 요청·제한·복구 절차는 구인윤 `docs/program/API.md` §2.2.10에 있습니다.

```
크롬 마이크 ──(Web Speech API)──▶ 텍스트
   └─▶ /api/chat (Servlet) ─▶ AssistantService ─▶ 제브 flash-next (답변 + 일정 추출)
                                   │                └▶ 제브 supertonic (음성 mp3)
                                   └─▶ DAO + JDBC ─▶ Oracle (MEMBER / SCHEDULE / CHAT_LOG)
```

---

## 바로 실행하기 (이 PC 기준: Tomcat 10.1 · Oracle 11g XE)

### 원클릭 실행 (이클립스 없이)

`start_jebris.bat` 더블클릭 → DB 확인/설치 → 컴파일 → Tomcat 배포 → 서버 시작 → 크롬 열기까지 자동으로 해요. 진행 기록은 `run_log.txt`.

처음 받은 PC라면:
- `src/main/java/config.properties.example` → `config.properties`로 복사하고 `jeb.apiKey`에 키 넣기 (bat이 없으면 자동 복사해 줘요)
- `local.bat`을 만들어 `set "SYS_PW=SYSTEM비밀번호"`를 적어 두면 비밀번호를 묻지 않아요 (없으면 실행할 때 물어봐요)
- `ojdbc6.jar`는 Git에 없어요. bat이 Oracle 설치 폴더(`jdbc\lib`)에서 자동으로 복사해요
- Oracle XE가 8080 포트를 쓰기 때문에 Tomcat은 **8090** 포트로 바꿔서 써요 (`C:\tomcat\conf\server.xml`)

> `config.properties`, `local.bat`, `*.jar`는 `.gitignore`에 들어 있어 Git에 올라가지 않아요.

### 이클립스로 실행

**1. DB 만들기** — `setup_db.bat` 더블클릭

**2. 제브 API Key 넣기** — 제브 대시보드에서 `새 키` 발급 → `src/main/java/config.properties`의 `jeb.apiKey=` 뒤에 붙여 넣기

**3. 이클립스로 가져오기** — `File > Import > General > Existing Projects into Workspace` → `바탕화면\J.E.B.R.I.S` 선택 → Finish

**4. 실행** — 프로젝트 우클릭 → `Run As > Run on Server` → Tomcat v10.1 → **크롬**에서 `http://localhost:8090/JEBRIS/`

> 3번에서 "Apache Tomcat v10.1 런타임이 없다"는 오류가 나면: `Window > Preferences > Server > Runtime Environments > Add` → Apache Tomcat v10.1 → 폴더 `C:\tomcat` 지정.
> 다른 이름으로 이미 등록돼 있다면: 프로젝트 우클릭 > `Properties > Targeted Runtimes`에서 그 Tomcat을 체크하세요.

> API Key는 서버(Java)에서만 쓰고 브라우저로 보내지 않아요. config.properties를 Git이나 단톡방에 올리지 마세요.
> 마이크는 `localhost`에서만 http로 허용돼요. 다른 컴퓨터에서 IP로 접속하면 https가 필요해요.

### 학교 서버에 배포하기

학교 온프레미스 서버(`ssh.gsmsv.site`, 포트 24182)에 이미 설치되어 있어요: Java 17, Tomcat 10.1(`/opt/tomcat`, systemd `tomcat`), Docker의 Oracle XE 11(`oracle-xe`, 서버 내부 1521만 열림).

**코드를 고친 뒤 다시 배포** — 변경이 원본(`upstream/main`)에 병합된 뒤 `git fetch upstream` → 배포할 커밋을 체크아웃 → `deploy_server.bat` 실행
→ 업로드 전에 `tools/deploy-guard.sh`가 검사하고, 통과하면 서버로 올려 컴파일 → Tomcat 배포 → 응답 확인까지 해요. 서버 쪽 작업은 `tools/server_deploy.sh`.

- **배포 전 검사(네트워크 사용 안 함)** — 작업 트리가 깨끗해야 하고(추적 안 된 파일 포함, `src`·`sql`의 무시된 파일도 `ojdbc6.jar`·`config.properties` 외에는 거부), HEAD가 로컬의 `refs/remotes/upstream/main`에 포함돼야 해요. 하나라도 어기면 아무것도 올리지 않고 멈춰요.
- **긴급 우회** — `deploy_server.bat --allow-unmerged "사유"`. HEAD가 원격 브랜치에 push돼 있을 때만 허용되고, 경고와 사유가 `.git/jebris-deploy-guard.log`와 서버 버전 기록에 남아요.
- **버전 기록** — 배포한 커밋 SHA·태그가 서버의 `/opt/tomcat/webapps/JEBRIS/WEB-INF/DEPLOYED_COMMIT`에 남아요.
- **되돌리기(롤백)** — 이전 태그나 커밋을 체크아웃한 뒤 다시 배포해요. 예: `git fetch upstream` → `git switch --detach v1.2.2` → `deploy_server.bat` → `git switch -`. 이전 커밋은 `upstream/main`의 조상이라 검사를 통과해요. 이 검사가 들어오기 전 커밋으로 되돌리면 그 시점의 `deploy_server.bat`이 실행되므로 검사와 버전 기록 없이 올라가요.
- 검사 테스트: `bash tools/test-deploy-guard.sh` (임시 저장소만 사용, `bash tools/run-tests.sh`에도 포함)

- SSH **키**가 등록된 PC에서만 동작해요 (`~/.ssh/id_ed25519`, 비밀번호 입력 없음)
- `config.properties`는 올라가지 않아요. 서버의 API Key·DB 비밀번호는 `/etc/jebris/*.env`(root만 읽기 가능)에 환경변수로 들어 있어요
- DB 테이블은 건드리지 않아요 (데이터 유지)

**접속** — 서버가 학교 NAT 안에 있어 웹 포트가 밖에서 안 보여요. SSH 터널을 열고 `http://localhost:8091/JEBRIS/` 로 접속하세요 (localhost라 마이크도 동작해요).

```bash
ssh -N -o ServerAliveInterval=30 -p 24182 -L 8091:localhost:8080 ubuntu@ssh.gsmsv.site
```

> 다른 사람에게 공개하려면 학교 쪽에서 도메인 + HTTPS 프록시를 연결해 줘야 해요 (담당 선생님 문의).

---

## 시연 시나리오

1. 회원가입(목소리 선택) → 로그인
2. "안녕, 제브리스" → 이름을 부르며 음성으로 대답
3. "이번 주 금요일 저녁 7시에 축구 추가해줘" → 왼쪽 일정 패널에 바로 반영
4. "금요일에 무슨 일정 있어?" → DB 일정을 근거로 대답
5. 일정 메뉴 → 검색, 수정, 완료 처리, 삭제 (CRUD)
6. 대화 기록 메뉴 → 검색, 삭제
7. 내 정보 → 이름·목소리 변경 후 다시 대화해서 바뀐 목소리 확인

## 폴더 구조

```
src/main/java
├─ config.properties.example      DB·제브 설정 예시 (복사해서 config.properties로)
└─ jebris
   ├─ controller   Servlet (Login, Join, Logout, Main, Schedule, History, MyPage, ChatApi, TodayApi)
   ├─ filter       EncodingFilter(UTF-8), LoginFilter(로그인 확인)
   ├─ service      JebService(제브 API 호출), AssistantService(대화·일정 처리)
   ├─ dao          MemberDAO, ScheduleDAO, ChatLogDAO (PreparedStatement)
   ├─ dto          Member, Schedule, ChatLog
   └─ util         DBUtil, AppConfig, Json, PasswordUtil, H(화면 출력), Web
src/main/webapp
├─ index.jsp
├─ css/style.css   js/common.js   js/jarvis.js
└─ WEB-INF
   ├─ web.xml
   ├─ lib/         ojdbc6.jar 넣는 곳 (Git 제외)
   └─ views/       login, join, main, schedule, history, mypage, error (+ common/*.jspf)
sql/               01_create_user.sql, 02_schema.sql
```

## 주요 주소

| 주소 | 설명 |
|---|---|
| `/login`, `/join`, `/logout` | 로그인, 회원가입, 로그아웃 |
| `/main` | 제브리스 메인 (음성 대화) |
| `/schedule` | 일정 CRUD + 검색 |
| `/history` | 대화 기록 조회·검색·삭제 |
| `/mypage` | 이름·목소리·비밀번호 변경, 탈퇴 |
| `POST /api/chat` | 질문 → 답변 JSON (+ base64 mp3) |
| `GET /api/today` | 7일 안의 일정 JSON |

## 기기 알림 구독

알림함의 Web Push 구독은 기본 비활성입니다. 이 기능의 합성 검증은 브라우저 대역과 메모리 저장소를 사용하는 `node src/test/js/inbox-push.cjs` 및 `tools/run-tests.sh`로 실행합니다.

별도 승인된 격리 Tomcat·Oracle 환경에서 구독을 확인할 경우 `sql/05_push_subscriptions.sql`이 필요합니다. 구독 UI는 `push.enrollmentEnabled=true`와 `push.publicKey`가 설정된 경우에만 활성화됩니다. 공개 키를 바꾼 경우 알림함에서 기존 구독을 해제한 뒤 다시 연결합니다. 이 설정은 알림 발송을 활성화하지 않습니다.

## 문제 해결

포스터 후보 접수는 `JEBRIS_POSTER_ENABLED=true`와 검토한 공식 호스트 목록 `JEBRIS_POSTER_OFFICIAL_HOSTS`가 있을 때만 서버에서 허용합니다. 호스트는 소문자·쉼표 구분이며, `JEBRIS_CAREERON_SERVICE_TOKEN`에는 `candidate:ingest`가 필요합니다. 사진과 인식한 전체 문장은 브라우저 안에 두고 검토한 URL만 전송합니다. 현재 1단계는 쿼리·프래그먼트·인코딩된 경로가 없는 HTTPS 주소만 접수합니다. 그런 형태의 주소가 필요한 공고는 수동 원문 검토가 필요합니다.

QR은 브라우저의 BarcodeDetector, 인쇄 문자는 TextDetector가 있는 경우에만 기기에서 읽습니다. 지원되지 않으면 인쇄된 URL을 직접 입력합니다. AI 인식은 비활성입니다. 합성 검증은 감지기 대역과 후보 전송 대역을 사용하며 실기기 인식률은 미검증입니다.
학사일정은 서버 환경의 `NEIS_API_KEY`가 없으면 비활성입니다. 키는 나이스 교육정보 개방 포털에서 직접 발급하고 환경 변수로만 제공합니다. 내 정보 화면에서 회원이 직접 연결을 켤 때만 교육청 코드·학교 코드·학년을 저장하며, 끄면 삭제합니다. 준비용 `sql/06_school_calendar_optin.sql`은 운영 적용 전에 별도 확인이 필요합니다.

현재 학년의 시험·고사 행사 날짜에 일상 추천 브리핑을 보류하고 중요·긴급 알림은 기존 규칙을 유지합니다. 백그라운드 조회 중에는 일상 브리핑만 잠시 보류하고 1분 뒤 재확인합니다. 조회 실패 시에는 시험일을 추측하지 않습니다. 월 100행 초과나 불완전 응답은 조회 실패로 표시합니다. 실제 학교 코드와 NEIS 호출·Oracle 환경은 합성 검증 범위 밖입니다.

응답 형식 기준은 [나이스 학사일정 공식 API](https://open.neis.go.kr/portal/data/service/selectServicePage.do?infId=OPEN17220190722175038389180&infSeq=2)입니다.

| 증상 | 확인할 것 |
|---|---|
| `ClassNotFoundException: oracle.jdbc.OracleDriver` | WEB-INF/lib에 ojdbc6.jar가 있는지 |
| 로그인 시 "데이터베이스에 연결하지 못했어요" | 서비스(services.msc)에서 OracleServiceXE, OracleXETNSListener가 실행 중인지 |
| `ORA-01017` | DB 아이디·비밀번호 |
| "제브 API Key가 없어요" | config.properties의 jeb.apiKey |
| 429 오류 | 제브 하루 사용량(TTS 600초, LLM 1,800 크레딧) 소진 또는 동시 요청 |
| 마이크 버튼이 비활성화 | 크롬/엣지로 열었는지, 마이크 권한 허용했는지 |
| 한글 깨짐 | Eclipse `Window > Preferences > General > Workspace > Text file encoding`을 UTF-8로 |
| `jakarta.servlet` 빨간 줄 | 프로젝트 Properties > Targeted Runtimes에서 Tomcat 10 체크 |

## Tomcat 9로 바꾸기

Tomcat 9 이하는 `javax.servlet`을 써요.
1. 모든 Java 파일에서 `jakarta.servlet` → `javax.servlet` 으로 바꾸기 (Eclipse `Search > File...`의 Replace)
2. `error.jsp`의 `jakarta.servlet.error.status_code` → `javax.servlet.error.status_code`
3. `web.xml` 첫 부분을 Servlet 4.0 형식(`http://xmlns.jcp.org/xml/ns/javaee`, version="4.0")으로 바꾸기

## 워크스페이스 대화 명령 (J-1)

기본 비활성입니다. 연결 설정이 없거나 장애가 나면 대화에서 사용할 수 없다고 안내하며, 개인 일정·대화 경로는 계속 동작합니다. AI 의도 판단은 추가하지 않았고 기존 devlog manifest 경로를 유지합니다. `opportunity.get`은 준비 전 최신 공고 확인에, `proposal.get`은 기존 비교 클라이언트 내부 조회에 사용합니다. 별도 직접 조회 명령은 제공하지 않습니다. portfolio 명령은 Studio 연결 검증까지 사용할 수 없습니다.

승인된 운영 설정에서만 다음 서버 환경을 구성합니다. 이 문서는 운영 활성화 승인이 아닙니다.

- `JEBRIS_WORKSPACE_COMMANDS_ENABLED=true`, `JEBRIS_WORKSPACE_COMMAND_CATALOG`: 검수한 W-3 `contracts/v1/commands/catalog.json`의 절대 경로.
- `CAREERON_API`: 기존 HTTPS `/v1` 백엔드. `JEBRIS_CAREERON_SERVICE_TOKEN`은 필요한 `opportunity:read`, `prep:write`, `proposal:read`, `decision:write`, `activity:read` 범위만 부여합니다.
- `JEBRIS_EXTENSION_USER_REFS_FILE`: 기존 `회원번호=usr_식별자` 연결. 대화·프로필·일정 원문은 전송하지 않습니다.
- `JEBRIS_WORKSPACE_SCRUM_ACTOR_REFS_FILE`: 별도 승인된 `회원번호=opaque:actor-a` 형식의 활동 actor 연결. `gh:octocat` 같은 계약 식별자를 허용하며 연락처·중복·잘못된 파일은 연결하지 않습니다. 백엔드의 해당 principal·project·actor grant도 필요합니다.
- `JEBRIS_WORKSPACE_COMPANY_READ_TOKEN`, `JEBRIS_WORKSPACE_COMPANY_USER_REFS_FILE`: 회사 `work:read` 전용 Enterprise 토큰과 명시적 회원 연결. v1 토큰과 같은 토큰은 거부합니다.

예: `공고 찾아줘` → `OPP-… 준비해` → `확인` → `기획안 보여줘 PRQ-…` → `1번 기획안 보완` 또는 `1번 기획안 승인` → `확인`. 반려·보류도 같은 방식입니다. 확인은 같은 로그인 세션·회원에서 5분 안에만 유효합니다. 결과가 불명확하면 자동 재전송하지 않으며 `다시 확인`만 기존 입력과 멱등 키를 재사용합니다. 새로고침·로그아웃·서버 재시작 뒤에는 포털 원장을 먼저 확인하세요. 결정 응답은 생성된 업무 식별자 또는 업무 연결 대기 영수증을 보여 줍니다.

`스크럼 초안 PRJ-…`, `회사 현황`도 규칙으로 선택합니다. 스크럼 요약의 출처 날짜·인용·부분 결과 표시 개선은 후속 검토 항목입니다. 실제 Tomcat·Oracle·연결 자격·마이크/브라우저 연동 검수는 합성 테스트 범위 밖입니다.
## 워크스페이스 장애 격리 검증 (J-2)

`tools/run-tests.sh --fetch-servlet-api`는 워크스페이스 비활성·연결실패·잘못된 응답·응답 지연 네 상황에서 실제 서비스 조합을 검증합니다. 개인 일정 조회/등록·합성 대화/음성·저장된 알림의 조회/읽음·회원 격리·브리핑 1회성을 검사합니다. 지연 중에는 명령과 알림 동기화가 둘 다 미완료임을 확인한 상태로 본체 동작을 끝냅니다. 외부 응답·AI/TTS·Oracle 저장소만 테스트 대역입니다. 실제 서버·브라우저·AI 호출 성공을 뜻하지 않습니다.

확장이 꺼져 있어도 알려진 개발 기록 명령은 로컬 사용 불가·수동 재요청 안내를 반환합니다. 활성 확장의 기존 manifest/최장 키워드 우선순위와 쓰기 결과 불명 재확인 규칙은 유지합니다. 네트워크 요청이나 재전송을 자동으로 추가하지 않습니다.

단독 체크아웃의 신규 명령/D26 테스트는 `src/test/resources/contracts/v1`의 합성 fixture를 사용합니다. 출처 커밋은 `provenance.json`에 고정합니다. `JEBRIS_CONTRACTS_DIR`를 명시하면 반드시 그 원본을 사용하고, 잘못된 경로는 실패합니다. `TestContractsTest`가 소비하는 카탈로그 필드와 두 fixture를 원본과 비교하므로 통합 검수에서는 공유 계약 경로도 지정합니다. 기존 공유 fixture 전체 검사의 선택 실행 규칙은 유지합니다. 테스트용 fixture가 운영 카탈로그 설정을 대신하지 않습니다.

갱신 명령: `node tools/sync-test-contracts.mjs <승인된 contracts/v1 경로> <원본 40자리 커밋 SHA>`. 생성 뒤 공유 경로 검증과 단독 체크아웃 검증을 모두 실행합니다. 새 패키지는 추가하지 않습니다. 운영 활성화는 계속 별도 승인 대상입니다.

## 전날 활동 스크럼 초안 (F-3)

승인된 워크스페이스 연결에서 `스크럼 초안 PRJ-…`라고 요청하면 서버의 회원별 actor 매핑과 백엔드 프로젝트/actor grant로 전날 KST 활동을 조회합니다. 기존 기본 비활성 설정을 유지하며 새 설정이나 grant 파일을 만들지 않습니다.

읽기 전용 카드에 작성일·활동 출처일·기록의 activityId와 완전한 근거 URL·부분 결과 여부를 표시합니다. 빈 결과는 해당 기간에 **기록된 활동이 없음**을 뜻합니다. 짧은 음성 요약과 별개로 카드에는 전체 근거를 보존하며, URL은 문자로만 표시합니다. 저장·Discord 발송은 수행하지 않습니다. 실패하면 같은 명령을 수동 재요청하도록 안내하며 AI를 호출하지 않습니다.

응답 구조·날짜·AI=false·고정 활동 문구·20건 상한·중복 활동 ID·인용 URL을 검사합니다. 공유 합성 fixture는 백엔드 실제 HTTP 응답과 대조하고 단독 CI용으로 고정합니다. `tools/run-tests.sh --fetch-servlet-api`와 `node src/test/js/workspace-commands.cjs`에서 서비스 직렬화·카드·잘못된 응답/URL을 검증합니다. 합성 Chrome 카드 검수는 실제 Tomcat/Oracle·계정 연결·Discord 전체 응답 시간 검수를 대신하지 않습니다.

## AI 사용 증빙 조회 (F-4 로컬 후보)

기존 워크스페이스 명령이 활성화되고 `activity:read`와 정확한 프로젝트 연결이 승인된 환경에서 `AI 사용 증빙 PRJ-…` 또는 `AI 사용 증빙 PRJ-… SUB-…`로 조회합니다. 기본 비활성 상태에서는 로컬 사용 불가·수동 재요청 안내를 유지합니다. 이번 변경은 토큰·설정·운영 활성화를 수행하지 않습니다.

카드는 커밋/디자인과 네이티브 산출물을 구분해 선언 hash·true/false/미확인·미확인 비율을 보여 줍니다. 제출본을 선택하면 파일 식별자와 제공자가 선언한 파일 hash, 정확히 연결된 증빙의 집계를 표시합니다. 미확인 비율은 기록 수의 비율이며 AI가 작성한 코드/문장의 비율이 아닙니다. 원문 대화·이름·프로필·개인 일정·파일 바이트는 전송하지 않습니다.

규정은 사람 검토 대상으로 남기고 제출 권한을 부여하지 않습니다. 파일 hash나 AI 선언의 진실을 시스템이 측정했다고 표시하지 않습니다. 서버 응답은 중첩 타입·길이·집계를 검증하고 문자 노드로만 표시하며, 전체 프로젝트/선택 제출본 모두 실제 AssistantService 응답 직렬화 경계를 검증했습니다. 제브리스에 산출물 선언·제출본 연결 쓰기 명령은 추가하지 않았습니다.

검증: `tools/run-tests.sh --fetch-servlet-api`와 `node src/test/js/workspace-commands.cjs`. 공유 계약 경로 지정 검사와 단독 fixture 검사를 모두 수행합니다. 별도의 합성 Chrome 데스크톱/390px 카드 렌더링도 확인했지만 Tomcat·Oracle·실제 계정 연동 검수는 GO-LIVE 대기입니다.

증빙 조회에는 추가로 서버의 JEBRIS_WORKSPACE_EVIDENCE_PROJECT_GRANTS_FILE이 필요합니다. 형식은 `[{"memberId":7,"projectId":"PRJ-…"}]`이며 본인 계정 연결과 정확한 프로젝트 허용을 모두 확인합니다. 파일 미설정·읽기 실패·잘못된 행/중복·64KB/256행 초과는 전체 차단합니다. 이 파일과 backend grant 설정은 운영 승인 후 담당자가 구성하며 에이전트가 실제 파일을 생성하거나 계정을 연결하지 않았습니다.

## PS-I5 portfolio 명령 (로컬 후보)

`config/portfolio-extension.json`과 공유 commands/catalog.json을 검증하는 별도 Studio 확장이다. 기본 비활성이며 AssistantService에서 AI/대화 저장/외부 음성 경로 전에 처리한다. `경험 검색 검색어`, `portfolio.experience_search 검색어`, `portfolio.preview 문서식별자`와 `portfolio.build {"postingId":"posting-test","postingVersion":"1","templateId":"template-test","templateVersion":"1"}`를 지원한다. build는 고정된 입력을 표시한 뒤 같은 대화의 `Studio 초안 확인`으로만 비공개 빈 초안을 저장한다. `Studio 취소`, 결과 불명 시 같은 멱등키의 `Studio 다시 확인`을 제공한다. 새 공고 패키지의 실제 내용 작성·검수는 Studio에서 한다.

응답은 검색 건수/처리 상태뿐이다. 경험 제목/문장/PR URL/원문 preview/서버 오류를 대화 응답이나 로그에 전달하지 않는다. 고정 공고/양식 식별자는 확인 문구에만 표시하며 JSON 본문을 escape한다. 기존 Studio DRAFT 생성 API는 공고/양식 상태를 unknown/unreviewed로 남긴다. 내용 검증·공개 승인·실제 지원서 생성 완료를 뜻하지 않는다.

활성화 코드는 `JEBRIS_PORTFOLIO_ENABLED=true`와 manifest/catalog 위치, `JEBRIS_STUDIO_API`(정확한 `http://127.0.0.1:port`, 끝 슬래시 없음), 명시적 `JEBRIS_STUDIO_MEMBER_ID`, 별도 `JEBRIS_STUDIO_SCOPED_TOKEN`을 모두 요구한다. **이 후보에서는 실제 설정/토큰 발급·연결을 하지 않는다.** Career-on service/extension token을 재사용하지 않는다. 필수 scope는 검색 experience:read, preview draft:read, 초안 draft:write다. owner는 Studio가 토큰으로 결정한다. 학교 서버에서 개인 PC로 이어지는 네트워크/운영 배치는 미확인·창업자 결정 대기이며 외부 주소/터널은 허용하지 않는다. 회원에게 공개하지 않는다.

HTTP는 JDK HttpClient(추가 의존성0), loopback 고정·redirect 금지·요청3초/연결2초·응답64KiB 제한이다. 로컬 문서 preview는 path-safe 식별자만 받는다. 쓰기 자동 재시도는 없다. 세션 확인은5분, 결과 불명 요청은 최대128개 메모리 상태로 보존하며 프로세스 재시작 뒤에는 Studio에서 상태를 확인해야 한다. 프로세스 재시작은 멱등 확인 상태 복구를 제공하지 않으므로 같은 초안을 새로 실행하기 전 Studio를 확인한다. 운영 사용 전 이 제한과 배치 결정을 다시 검토한다.

검증: baseline44→최종46 test classes/실패0, Servlet 전체94소스 컴파일, 배포가드30/30, 집중59 checks, 실제 합성 loopback HTTP(search/redirect/body-limit), 기존 독립 동작 검증 통과. Studio의 i5-roundtrip.mjs는 실제 이 Java 어댑터로 합성 SQLite의 검색/preview/멱등draft/member/owner/무인증/private7건을 확인한다. 실제 AI/토큰/개인DB/배포0. 로그 TEMP/ps-i5-jebris-{baseline,test1,test2}.log. 독립 검토 Important1 계약 경계 수정 후 재검토 Important0. rollback은 portfolio flag 미설정 유지 및 이 PS-I5 커밋 되돌림이다. upstream PR/배포/운영 활성화는 별도 승인이며 이번 후보에 포함하지 않는다.

PS-I5 승인 기록 (2026-12-05): 창업자가 후보08b8f9c/집계a3761c2의 privacy/develop push를 명시 승인했다. 통합 프로그램 evidence.founderConfirmed는2026-12-05. 기본 비활성 및 실제 토큰/설정/운영 연결 금지는 유지한다. 배치 미확인·catalog planned는 그대로이며 실제 게시/제출/외부배포/학교 서버 배포/실제 principal·actor grant 설정을 허용하지 않는다.

## 모바일 워크스페이스 명령 (MRO-03 로컬 후보)

Jebris는 공통 모바일 명령 entry `POST /v1/mobile/entry`를 통해 `factory.status`, `factory.pause`, `team.tasks`, `review.results`, `task.resume`, `task.stop`을 요청할 수 있습니다. 지원 문구 예: `공장 상태`, `공장 일시정지`, `작업 목록 PRJ-123`, `검수 결과 TASK-123`, `작업 이어하기 TASK-123 버전 4`, `작업 중지 TASK-123 버전 4`, `작업 상태 <요청 ID>`. 입력은 규칙으로만 분류합니다. AI 호출·원문 대화·개인 일정 전송은 없습니다.

작업 재개·중지·공장 변경은 공통 원장에 승인 대기로 기록됩니다. Jebris 자격에는 `command:approve` 권한이 없으므로 Discord 또는 승인 화면에서 작업 ID/버전을 확인해야 합니다. 상태 응답은 안전한 상태·명령명만 보여 주고 원시 payload는 출력하지 않습니다. 같은 호출의 transport 재시도에는 한 요청 ID/멱등 키를 재사용하며, 타 입구와 합치려면 호출자가 같은 key를 전달해야 합니다.

기본 비활성입니다. 사용하려면 서버와 Jebris 프로세스 양쪽에 `MOBILE_OPS_JEBRIS_API_TOKEN`, Jebris에는 `JEBRIS_MOBILE_COMMANDS_ENABLED=true`, `JEBRIS_MOBILE_COMMAND_OWNER_MEMBER_IDS`, `JEBRIS_MOBILE_COMMAND_API=https://.../v1`이 필요합니다. Jebris member ID allowlist가 비어 있으면 켜지지 않고, 서버도 별도 owner 승인 identity 없이는 token을 허용하지 않습니다. API URL은 mobile entry를 호스팅하는 integration server의 HTTPS 주소여야 합니다. 기본 서버 bind는 loopback이며 외부 연결에는 별도 승인된 HTTPS proxy가 필요합니다. 변수만 추가했으며 실제 ID/token·서버 연결·운영 활성화는 하지 않았습니다. HTTP client는 JDK 17 `HttpClient`와 기존 JSON 유틸을 사용하며 새 패키지는 추가하지 않았습니다.

이 후보는 모바일 요청 접수/상태 조회 경계까지입니다. 실제 공장 worker, 원격 네트워크, 모바일 실기기, Discord·포털·CLI/MCP 전체 parity는 아직 검증하지 않았습니다. `opportunity.search`는 기존 J-1과 mobile payload 계약이 다른 점을 확인해 이 entry에서 임의로 연결하지 않았습니다. 공통 카탈로그 계약을 정렬한 뒤 연결합니다.

로컬 합성 검증은 `tools/run-tests.ps1 -FetchServletApi`와 공유 `JEBRIS_CONTRACTS_DIR` 경로를 사용합니다. servlet API는 저장소에 고정된 SHA256을 검사한 뒤 build cache에만 내려받습니다. HTTP caller는 주입 transport를 사용하며 실제 token이나 외부 API를 호출하지 않습니다.
