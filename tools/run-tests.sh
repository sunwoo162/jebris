#!/usr/bin/env bash
# Jebris test runner — no Oracle, no Tomcat needed.
# 1) Compiles every main source that does not need the Servlet API, plus src/test/java.
# 2) Runs every *Test class (each test class has a main method that throws on failure).
# 3) If JEBRIS_SERVLET_API points at a servlet-api jar, also compiles the full main tree
#    as a compile-only check (catches broken controllers without a running server).
# Exit code: 0 all passed, 1 compile or test failure.
set -euo pipefail
cd "$(dirname "$0")/.."

OUT="build/test-classes"
rm -rf "$OUT" && mkdir -p "$OUT"

mapfile -t MAIN < <(find src/main/java -name '*.java' -print0 | xargs -0 grep -L -E 'jakarta\.servlet|javax\.servlet' | sort)
mapfile -t TESTS < <(find src/test/java -name '*.java' | sort)

echo "[run-tests] compiling ${#MAIN[@]} main sources (servlet-free) + ${#TESTS[@]} test sources"
javac -encoding UTF-8 --release 17 -d "$OUT" "${MAIN[@]}" "${TESTS[@]}"

if [[ -n "${JEBRIS_SERVLET_API:-}" ]]; then
  echo "[run-tests] full compile check with $JEBRIS_SERVLET_API"
  mapfile -t ALL < <(find src/main/java -name '*.java' | sort)
  javac -encoding UTF-8 --release 17 -cp "$JEBRIS_SERVLET_API" -d build/full-check "${ALL[@]}"
else
  echo "[run-tests] skip full compile check (set JEBRIS_SERVLET_API to a servlet-api jar)"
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
