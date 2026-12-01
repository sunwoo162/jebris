# 제브리스 확장

이 디렉터리의 `<id>.json`은 구인윤 `contracts/v1/extension-manifest.schema.json`을 따라요.
파일명과 ID가 같아야 해요. 유효하지 않은 파일은 경고를 남기고 건너뛰어요.
`devlog.json`은 PR 요약 계약 예시를 사용해요.

명시적인 intent ID를 먼저 확인하고, 그다음 가장 긴 키워드를 찾아요.
길이가 같으면 확장 ID 순서로 고르고, 키워드로 고른 확장은 첫 intent를 기본으로 사용해요.
규칙이 맞지 않는 요청은 일정과 대화 처리로 이어져요.

기본 설정에서는 확장이 비활성화돼요. 연동을 승인받은 환경에 다음 값을 주입해요.

| 환경 변수 | 값 |
| --- | --- |
| `JEBRIS_EXTENSIONS_ENABLED` | `true` |
| `JEBRIS_EXTENSION_DIR` | 배포된 manifest 디렉터리의 절대 경로. 개발 기본값은 프로세스 작업 디렉터리 아래 `extensions`예요. |
| `JEBRIS_EXTENSION_USER_REFS_FILE` | 연결이 확인된 계정의 매핑 파일 경로. UTF-8 텍스트로 한 줄에 `회원ID=userRef`를 써요. |
| `CAREERON_API` | 승인된 백엔드 HTTPS 주소. 경로는 `/v1`이에요. |
| `JEBRIS_EXTENSION_TOKEN_DEVLOG` | `activity:read`만 허용된 개발 기록 확장 토큰. 확장 ID가 다르면 별도 환경 변수를 사용해요. |

예시 매핑은 `42=usr_synthetic-link`예요. 실제 매핑 파일은 Git과 웹 공개 경로 밖에 두고
제브리스 서비스 계정에만 읽기 권한을 주세요. 백엔드가 발급한 참조와 해당 회원의 동의를
확인한 뒤 연결해요. 같은 회원 또는 참조가 두 번 등장하거나 파일이 유효하지 않으면
어떤 계정도 연결하지 않아요. 설정과 manifest는 서비스 시작 시 읽어요.

요청에는 선택한 intent, 불투명 계정 참조, 빈 슬롯, 언어, 출력 설정을 넣어요.
회원 ID, 실명, 원래 발화, 일정과 대화 기록은 로컬에 남아요. 백엔드가 반환한
`speech`는 채팅 화면의 텍스트로 표시해요. 서버 음성 합성과 카드 UI는 별도 연동이에요.
계정, 토큰, 엔드포인트, 응답 오류 또는 제한 시간 초과로 실패하면 해당 확장에만
안내를 표시해요. 비활성화하려면 `JEBRIS_EXTENSIONS_ENABLED`를 제거하고 서비스를 재시작해요.
