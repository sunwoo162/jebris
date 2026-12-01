@echo off
setlocal
cd /d "%~dp0"
rem =====================================================
rem  J.E.B.R.I.S 학교 서버 재배포 (더블클릭)
rem  Git에 커밋되고 upstream/main에 병합된 HEAD의 소스만 서버로 올려
rem  컴파일 - Tomcat 배포 - 동작 확인까지 한다.
rem  config.properties 는 올리지 않음 (서버는 /etc/jebris/*.env 사용)
rem =====================================================
rem  사용법: deploy_server.bat [nopause] [--allow-unmerged "사유"]
rem  업로드 전에 tools\deploy-guard.sh 가 검사한다 (네트워크 사용 안 함):
rem   - 작업 트리가 깨끗해야 함 (추적 안 된 파일 포함)
rem   - HEAD가 refs/remotes/upstream/main 에 포함돼야 함 (먼저 git fetch upstream)
rem     아니면 --allow-unmerged "사유" 로 우회 (원격 브랜치에 push된 커밋만, 로그에 기록)
rem  배포한 커밋은 서버의 /opt/tomcat/webapps/JEBRIS/WEB-INF/DEPLOYED_COMMIT 에 남는다.
rem  되돌리기: 이전 태그/커밋을 checkout 한 뒤 다시 실행 (README 참고)
rem =====================================================
set "HOST=ubuntu@ssh.gsmsv.site"
set "PORT=24182"
set "TAR=%SystemRoot%\System32\tar.exe"
set "MARKER_REL=src/main/webapp/WEB-INF/DEPLOYED_COMMIT"
set "NOPAUSE="
set "OVERRIDE_REASON="
set "STAGE="

:parse_args
if "%~1"=="" goto args_done
if /i "%~1"=="nopause" (
  set "NOPAUSE=1"
  shift
  goto parse_args
)
if /i "%~1"=="--allow-unmerged" (
  if "%~2"=="" (
    echo !! --allow-unmerged 뒤에 사유를 따옴표로 적어 주세요.
    goto fail
  )
  set "OVERRIDE_REASON=%~2"
  shift
  shift
  goto parse_args
)
echo !! 알 수 없는 인자예요: %1
goto fail
:args_done

echo.
echo  ===== J.E.B.R.I.S 학교 서버 배포 =====
echo.

rem --- 배포 전 Git 검사 (네트워크 접속 전) ---
set "BASH_EXE=%JEBRIS_BASH%"
if not defined BASH_EXE for /f "delims=" %%G in ('where git 2^>nul') do (
  if not defined BASH_EXE if exist "%%~dpG..\bin\bash.exe" set "BASH_EXE=%%~dpG..\bin\bash.exe"
  if not defined BASH_EXE if exist "%%~dpG..\..\bin\bash.exe" set "BASH_EXE=%%~dpG..\..\bin\bash.exe"
)
if not defined BASH_EXE (
  echo !! Git Bash를 찾지 못했어요. Git for Windows를 설치하거나 JEBRIS_BASH에 bash.exe 경로를 지정해 주세요.
  goto fail
)
set "STAGE=%TEMP%\jebris-deploy-%RANDOM%%RANDOM%"
if exist "%STAGE%" rd /s /q "%STAGE%"
mkdir "%STAGE%" || goto fail
set "STAGE_FWD=%STAGE:\=/%"
chcp 65001 >nul
if defined OVERRIDE_REASON (
  "%BASH_EXE%" tools/deploy-guard.sh --marker-out "%STAGE_FWD%/%MARKER_REL%" --allow-unmerged "%OVERRIDE_REASON%"
) else (
  "%BASH_EXE%" tools/deploy-guard.sh --marker-out "%STAGE_FWD%/%MARKER_REL%"
)
set "RC=%errorlevel%"
chcp 949 >nul
if not "%RC%"=="0" (
  echo !! 배포 전 검사에서 거부됐어요. 위 메시지를 확인해 주세요.
  goto fail
)
if not exist "%STAGE%\src\main\webapp\WEB-INF\DEPLOYED_COMMIT" (
  echo !! 배포 버전 기록 파일을 만들지 못했어요.
  goto fail
)
if not exist "src\main\webapp\WEB-INF\lib\ojdbc6.jar" (
  echo !! src\main\webapp\WEB-INF\lib\ojdbc6.jar 가 없어요. start_jebris.bat 을 한 번 실행해 주세요.
  goto fail
)

echo [업로드] 소스를 서버로 보내는 중...
"%TAR%" -cf - --exclude=src/main/java/config.properties src sql tools/server_deploy.sh -C "%STAGE%" %MARKER_REL% | ssh -o BatchMode=yes -o ConnectTimeout=15 -p %PORT% %HOST% "rm -rf ~/jebris-src && mkdir -p ~/jebris-src && tar -xf - -C ~/jebris-src 2>/dev/null"
if errorlevel 1 (
  echo !! 업로드 실패. 인터넷 연결과 SSH 키 등록을 확인해 주세요.
  goto fail
)

chcp 65001 >nul
ssh -o BatchMode=yes -p %PORT% %HOST% "tr -d '\r' < ~/jebris-src/tools/server_deploy.sh | sudo bash -s"
set "RC=%errorlevel%"
chcp 949 >nul
if not "%RC%"=="0" goto fail

echo.
echo  이 PC에서 접속하려면 아래 명령으로 터널을 연 뒤 http://localhost:8091/JEBRIS/ 를 여세요.
echo    ssh -N -o ServerAliveInterval=30 -p %PORT% -L 8091:localhost:8080 %HOST%
echo  배포한 버전:
type "%STAGE%\src\main\webapp\WEB-INF\DEPLOYED_COMMIT"
echo.
if defined STAGE if exist "%STAGE%" rd /s /q "%STAGE%"
if not defined NOPAUSE pause
exit /b 0

:fail
echo.
echo !! 배포에 실패했어요. 위 메시지를 확인해 주세요.
if defined STAGE if exist "%STAGE%" rd /s /q "%STAGE%"
if not defined NOPAUSE pause
exit /b 1
