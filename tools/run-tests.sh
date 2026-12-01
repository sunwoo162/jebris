#!/usr/bin/env bash
# Jebris test runner — no Oracle, no Tomcat needed.
# 1) Compiles every main source that does not need the Servlet API, plus src/test/java.
# 2) Runs every *Test class (each test class has a main method that throws on failure).
# 3) With --fetch-servlet-api or JEBRIS_SERVLET_API, also compiles the full main tree
#    using the pinned Servlet API jar.
# Exit code: 0 all passed, 1 compile or test failure.
set -euo pipefail
cd "$(dirname "$0")/.."

verify_servlet_api() {
  local jar="$1" actual
  if [[ ! -f "$jar" ]]; then
    echo "[run-tests] Servlet API JAR not found: $jar" >&2
    return 1
  fi
  actual=$(sha256sum < "$jar") || return 1
  actual=${actual%% *}
  if [[ "$actual" != "$servlet_sha256" ]]; then
    echo "[run-tests] SHA-256 mismatch for $jar (expected $servlet_sha256, got $actual)" >&2
    return 1
  fi
}

fetch_servlet_api() (
  mkdir -p "$cache"
  temp_jar=$(mktemp "$cache/.servlet-api.XXXXXXXX")
  trap 'rm -f -- "$temp_jar"' EXIT
  url="https://repo.maven.apache.org/maven2/$servlet_artifact"
  echo "[run-tests] downloading $url"
  curl --disable --fail --silent --show-error --proto '=https' --max-time 60 --output "$temp_jar" "$url"
  verify_servlet_api "$temp_jar"
  mv -f -- "$temp_jar" "$servlet_api"
)

fetch=false
if [[ $# -eq 1 && "$1" == --fetch-servlet-api ]]; then
  fetch=true
elif [[ $# -ne 0 ]]; then
  echo 'Usage: bash tools/run-tests.sh [--fetch-servlet-api]' >&2
  exit 1
fi

servlet_api=${JEBRIS_SERVLET_API:-}
if [[ -n "$servlet_api" || $fetch == true ]]; then
  IFS=$' \t\r' read -r servlet_sha256 servlet_artifact < tools/servlet-api.sha256
  if [[ -z "$servlet_api" ]]; then
    cache='build/dependencies'
    servlet_api="$cache/${servlet_artifact##*/}"
    if [[ ! -e "$servlet_api" ]]; then
      fetch_servlet_api
    fi
  fi
  verify_servlet_api "$servlet_api"
fi

OUT="build/test-classes"
rm -rf "$OUT" && mkdir -p "$OUT"

mapfile -t MAIN < <(find src/main/java -name '*.java' -print0 | xargs -0 grep -L -E 'jakarta\.servlet|javax\.servlet' | sort)
mapfile -t TESTS < <(find src/test/java -name '*.java' | sort)

echo "[run-tests] compiling ${#MAIN[@]} main sources (servlet-free) + ${#TESTS[@]} test sources"
javac -encoding UTF-8 --release 17 -d "$OUT" "${MAIN[@]}" "${TESTS[@]}"

if [[ -n "$servlet_api" ]]; then
  mapfile -t ALL < <(find src/main/java -name '*.java' | sort)
  echo "[run-tests] compiling all ${#ALL[@]} main sources with verified ${servlet_artifact##*/}"
  javac -encoding UTF-8 --release 17 -proc:none -cp "$servlet_api" -d build/full-check "${ALL[@]}"
else
  echo '[run-tests] skip full compile check (use --fetch-servlet-api or set JEBRIS_SERVLET_API)'
fi

pass=0; fail=0
for f in "${TESTS[@]}"; do
  cls="${f#src/test/java/}"; cls="${cls%.java}"; cls="${cls//\//.}"
  [[ "$cls" == *Test ]] || continue
  if java -cp "$OUT" "$cls"; then pass=$((pass+1)); else echo "[run-tests] FAIL $cls"; fail=$((fail+1)); fi
done
echo "[run-tests] test classes passed=$pass failed=$fail"

# 배포 전 검사(tools/deploy-guard.sh) 테스트: 임시 Git 저장소만 쓰고 네트워크를 쓰지 않는다
if bash tools/test-deploy-guard.sh; then pass=$((pass+1)); else echo "[run-tests] FAIL deploy-guard"; fail=$((fail+1)); fi
[[ $fail -eq 0 && $pass -gt 0 ]]
