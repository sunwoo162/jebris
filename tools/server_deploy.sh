#!/bin/bash
# =====================================================
#  J.E.B.R.I.S 학교 서버 재배포 (서버에서 root로 실행)
#  deploy_server.bat이 태그의 Git 아카이브를 이 릴리스 전용 경로에 올린다.
#  처음 설치(Java, Docker Oracle, Tomcat, /etc/jebris/*.env)는 이미 되어 있어야 한다.
# =====================================================
set -euo pipefail
SRC=${1:-}
if [[ ! "$SRC" =~ ^/tmp/jebris-release\.[A-Za-z0-9]{10}$ || ! -f "$SRC/release.txt" ]]; then
  echo "릴리스 경로 또는 메타데이터가 없어요." >&2
  exit 1
fi
mapfile -t release < "$SRC/release.txt"
if [[ ${#release[@]} -ne 2 || ! ${release[0]} =~ ^tag=[A-Za-z0-9][A-Za-z0-9._-]{0,79}$ ||
      ! ${release[1]} =~ ^commit=([0-9a-f]{40}|[0-9a-f]{64})$ ]]; then
  echo "릴리스 태그 또는 커밋 SHA가 올바르지 않아요." >&2
  exit 1
fi
T=/opt/tomcat
OJDBC=/etc/jebris/lib/ojdbc6.jar
exec 9>/run/lock/jebris-deploy.lock
flock -n 9 || { echo "다른 제브리스 배포가 진행 중이에요."; exit 1; }
B=$(mktemp -d "$T/.jebris-build.XXXXXXXXXX")
APP=$T/webapps/JEBRIS
previous=
stopped=0
installed=0

cleanup() {
  local result=$?
  trap - EXIT
  if (( result != 0 && stopped )); then
    systemctl stop tomcat || true
    if (( installed )); then mv -T -- "$APP" "$B/unhealthy" || true; fi
    if [[ -n "$previous" && -d "$previous/JEBRIS" ]]; then
      if mv -T -- "$previous/JEBRIS" "$APP"; then
        echo "이전 애플리케이션 파일을 복원했어요." >&2
      else
        echo "수동 복원이 필요해요: $previous/JEBRIS" >&2
      fi
    fi
    rm -rf -- "$T/work/Catalina/localhost/JEBRIS" || echo "Tomcat 작업 캐시를 수동으로 비워야 해요." >&2
    systemctl start tomcat || echo "Tomcat을 수동으로 시작해야 해요." >&2
  fi
  rm -rf -- "$B"
  if [[ -n "$previous" && ! -d "$previous/JEBRIS" ]]; then
    rm -f -- "$previous/release.txt"
    rmdir -- "$previous" || true
  fi
  exit "$result"
}
trap cleanup EXIT

echo "[1/3] 컴파일"
[ -f "$OJDBC" ] || { echo "!! ojdbc6.jar 가 없어요: $OJDBC"; exit 1; }
mkdir -p "$B/classes"
find "$SRC/src/main/java" -name '*.java' > "$B/sources.txt"
javac -encoding UTF-8 --release 17 -nowarn \
  -cp "$T/lib/servlet-api.jar:$T/lib/jsp-api.jar:$OJDBC" -d $B/classes @$B/sources.txt
# 비밀 값은 /etc/jebris/*.env 환경변수로 주입 → 설정 파일에는 비워 둔다
cp $SRC/src/main/java/config.properties.example $B/classes/config.properties
sed -i 's/^jeb\.apiKey=.*/jeb.apiKey=/; s/^db\.password=.*/db.password=/' $B/classes/config.properties

echo "[2/3] Tomcat 배포"
next=$B/JEBRIS
mkdir -p "$next/WEB-INF/classes" "$next/WEB-INF/lib"
cp -r "$SRC/src/main/webapp/." "$next/"
cp -r "$B/classes/." "$next/WEB-INF/classes/"
install -m 0644 "$OJDBC" "$next/WEB-INF/lib/ojdbc6.jar"
chown -R tomcat:tomcat "$next"

systemctl stop tomcat
stopped=1
if [[ -d "$APP" ]]; then
  previous=$(mktemp -d "$T/.jebris-rollback.XXXXXXXXXX")
  if [[ -f /var/lib/jebris/release.txt ]]; then
    cp -- /var/lib/jebris/release.txt "$previous/release.txt"
  fi
  mv -T -- "$APP" "$previous/JEBRIS"
fi
mv -T -- "$next" "$APP"
installed=1
rm -rf -- "$T/work/Catalina/localhost/JEBRIS"
systemctl start tomcat

echo "[3/3] 동작 확인"
CODE=000
for i in $(seq 1 30); do
  CODE=$(curl -s -o /dev/null -w '%{http_code}' http://localhost:8080/JEBRIS/login || true)
  [ "$CODE" = "200" ] && break
  sleep 2
done
echo " /JEBRIS/login 응답 코드: $CODE"
if [ "$CODE" != "200" ]; then
  echo "!! 서버가 응답하지 않아요. 최근 로그:"
  tail -20 $T/logs/catalina.out
  exit 1
fi
install -d -m 0755 /var/lib/jebris
{ cat "$SRC/release.txt"; printf 'previous_directory=%s\n' "$previous"; } > "$B/release.txt"
install -m 0644 "$B/release.txt" /var/lib/jebris/release.txt.new
mv -f /var/lib/jebris/release.txt.new /var/lib/jebris/release.txt
echo "배포 완료!"
