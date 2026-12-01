#!/usr/bin/env bash
# tools/deploy-guard.sh 회귀 테스트. 임시 폴더의 가짜 저장소만 쓰고 네트워크를 쓰지 않는다.
# (원격 URL을 설정하지 않고 refs/remotes/* 는 git update-ref로 만든다)
# 종료 코드: 0 전부 통과, 1 실패
set -euo pipefail
GUARD="$(cd "$(dirname "$0")" && pwd)/deploy-guard.sh"
WORK=$(mktemp -d "${TMPDIR:-/tmp}/jebris-guard-test.XXXXXXXX")
trap 'rm -rf -- "$WORK"' EXIT

# 사용자 전역 설정(서명, 훅 등)이 섞이지 않게 격리한다
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1 GIT_TERMINAL_PROMPT=0
export GIT_CEILING_DIRECTORIES="$(dirname "$WORK")"
export GIT_AUTHOR_NAME=Synthetic GIT_AUTHOR_EMAIL=synthetic@example.invalid
export GIT_COMMITTER_NAME=Synthetic GIT_COMMITTER_EMAIL=synthetic@example.invalid
# 혹시 ssh/scp가 호출되면 실패로 기록하는 가짜 명령
mkdir -p "$WORK/bin"
for c in ssh scp; do printf '#!/bin/sh\ntouch "%s/NETWORK_CALLED"\nexit 99\n' "$WORK" > "$WORK/bin/$c"; chmod +x "$WORK/bin/$c"; done
export PATH="$WORK/bin:$PATH"

pass=0; fail=0
check() { # 이름 기대코드 [guard 인자...]   (현재 디렉터리의 저장소에서 실행)
  local name=$1 want=$2; shift 2
  local got=0
  bash "$GUARD" "$@" > "$WORK/out.txt" 2>&1 || got=$?
  if [[ $got == "$want" ]]; then
    pass=$((pass+1)); echo "  ok   $name (exit $got)"
  else
    fail=$((fail+1)); echo "  FAIL $name: expected exit $want, got $got"; sed 's/^/       /' "$WORK/out.txt"
  fi
}
expect() { # 이름 조건(명령)
  local name=$1; shift
  if "$@"; then pass=$((pass+1)); echo "  ok   $name"; else fail=$((fail+1)); echo "  FAIL $name"; fi
}

new_repo() {
  local d="$WORK/$1"
  mkdir -p "$d/src/main/java" "$d/src/main/webapp/WEB-INF/lib" "$d/sql" "$d/tools"
  cd "$d"
  git init -q -b main
  printf 'src/main/java/config.properties\n*.jar\n*.class\n' > .gitignore
  echo 'class A {}' > src/main/java/A.java
  echo '-- schema' > sql/01.sql
  echo 'echo deploy' > tools/server_deploy.sh
  git add -A && git commit -qm base
  git update-ref "refs/remotes/upstream/main" HEAD
}

echo "[deploy-guard tests] $WORK"

new_repo clean
check "clean, HEAD in upstream/main" 0 --marker-out "$WORK/m1/DEPLOYED_COMMIT"
expect "marker has commit SHA" grep -qx "commit=$(git rev-parse HEAD)" "$WORK/m1/DEPLOYED_COMMIT"
expect "marker says no override" grep -qx "override=no" "$WORK/m1/DEPLOYED_COMMIT"
git tag -a -m release v1.0.0
check "tagged release" 0 --marker-out "$WORK/m2/DEPLOYED_COMMIT"
expect "marker has tag" grep -qx "tag=v1.0.0" "$WORK/m2/DEPLOYED_COMMIT"
expect "guard prints SHA" grep -q "$(git rev-parse HEAD)" "$WORK/out.txt"
# 허용된 무시 파일(ojdbc6.jar, config.properties)은 통과
touch src/main/webapp/WEB-INF/lib/ojdbc6.jar src/main/java/config.properties
check "allowed ignored files (ojdbc6.jar, config.properties)" 0
# HEAD가 upstream/main의 조상이어도 포함으로 본다 (이전 커밋 재배포 = 롤백)
echo 'class B {}' > src/main/java/B.java && git add -A && git commit -qm next
git update-ref refs/remotes/upstream/main HEAD
git checkout -q v1.0.0
check "rollback: older commit contained in upstream/main" 0
git checkout -q main

new_repo dirty
echo changed >> src/main/java/A.java
check "modified tracked file" 1 --marker-out "$WORK/m3/DEPLOYED_COMMIT"
expect "no marker when refused" test ! -e "$WORK/m3/DEPLOYED_COMMIT"
git add -A
check "staged change" 1

new_repo untracked
echo new > src/main/java/New.java
check "untracked file" 1
expect "refused listing the untracked file" grep -q "?? src/main/java/New.java" "$WORK/out.txt"
rm src/main/java/New.java
echo x > notes.txt
check "untracked file outside payload" 1

new_repo ignored
touch src/main/java/A.class
check "ignored stray file in payload" 1
expect "refused for the ignored file" grep -q "src/main/java/A.class" "$WORK/out.txt"

new_repo unmerged
echo 'class C {}' > src/main/java/C.java && git add -A && git commit -qm local
check "clean but not in upstream/main" 1 --marker-out "$WORK/m4/DEPLOYED_COMMIT"
expect "refused because not merged" grep -q "upstream/main(" "$WORK/out.txt"
expect "no marker when not merged" test ! -e "$WORK/m4/DEPLOYED_COMMIT"
check "override but HEAD not on any remote branch" 1 --allow-unmerged "hotfix test"
git update-ref refs/remotes/origin/fix/hotfix HEAD
check "override with pushed HEAD" 0 --allow-unmerged "hotfix test" --marker-out "$WORK/m5/DEPLOYED_COMMIT"
expect "override warning printed" grep -q "WARNING" "$WORK/out.txt"
expect "override logged with reason" grep -q "OVERRIDE reason=hotfix test" "$(git rev-parse --git-common-dir)/jebris-deploy-guard.log"
expect "marker records override" grep -qx "override_reason=hotfix test" "$WORK/m5/DEPLOYED_COMMIT"
check "override with empty reason" 2 --allow-unmerged "  "
check "override without reason" 2 --allow-unmerged
check "unknown argument" 2 --force

new_repo noupstream
git update-ref -d refs/remotes/upstream/main
check "missing upstream/main ref" 1

cd "$WORK"
check "outside a git repository" 1
expect "ssh/scp never called" test ! -e "$WORK/NETWORK_CALLED"

echo "[deploy-guard tests] passed=$pass failed=$fail"
[[ $fail -eq 0 ]]
