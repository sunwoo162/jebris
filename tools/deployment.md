# 제브리스 태그 배포

학교 서버 배포에는 별도 승인이 필요하다. 승인된 작업자는 원본 `upstream/main`을 갱신하고, 배포하려는 태그의 커밋을 깨끗한 작업 트리에 체크아웃한다.

```bat
deploy_server.bat v1.2.3
```

스크립트는 태그가 현재 HEAD를 가리키고 해당 커밋이 로컬에 확인된 원본 `upstream/main`에 포함돼 있을 때만 릴리스를 준비한다. 업로드는 커밋에서 추출한 아카이브와 태그·커밋 SHA 기록으로 이루어진다. Oracle JDBC 드라이버는 서버 운영자가 관리하는 `/etc/jebris/lib/ojdbc6.jar`에서 읽는다. 사전에 이 경로와 드라이버 사용 권한을 확인한다.

새 애플리케이션의 컴파일과 파일 준비가 끝난 뒤 Tomcat을 중단한다. 기존 애플리케이션은 `/opt/tomcat/.jebris-rollback.*/JEBRIS`에 보존한다. 전환 또는 상태 점검이 실패하면 스크립트가 이전 파일을 복원하고 Tomcat을 다시 시작한다. 성공한 경우 `/var/lib/jebris/release.txt`에 태그, SHA, 이전 파일의 위치를 기록한다.

성공으로 기록된 배포를 되돌리려면 운영자 승인 후 마지막 정상 태그를 같은 명령으로 배포한다. 이전 태그에 새 도구가 없는 첫 전환이라면 `previous_directory`의 내용을 확인하고 Tomcat을 정지한 다음 현재 `/opt/tomcat/webapps/JEBRIS`를 별도 경로로 옮긴다. 보존된 `JEBRIS` 디렉터리를 원래 위치에 복원하고 Tomcat 작업 캐시를 비운 뒤 다시 시작한다. `/JEBRIS/login`이 200이면 되돌린 태그의 `/var/lib/jebris/release.txt`를 감사용 경로에 보관한 뒤, 이전 디렉터리에 기록이 있는 경우 이를 활성 기록으로 복원한다. 이전 기록이 없으면 활성 기록을 비운 상태로 두고 태그 도구 도입 전 배포를 복원했다고 운영 일지에 남긴다. 이 절차는 애플리케이션 파일에만 적용된다.

서버 접속 없이 아카이브를 확인하려면 `deploy_server.bat v1.2.3 -PrepareOnly C:\path\to\new-release-directory`를 실행한다. 결과 폴더는 새 경로여야 한다. 회귀 테스트는 `powershell -NoProfile -File tools/test-prepare-deployment.ps1`로 임시 저장소에서 실행한다.
