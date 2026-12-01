#!/usr/bin/env bash
# =====================================================
#  J.E.B.R.I.S 배포 전 검사 (deploy_server.bat이 업로드 전에 실행)
#  네트워크를 쓰지 않는다. 로컬 refs/remotes/upstream/main 기준으로만 판단하므로
#  배포 전에 직접 `git fetch upstream`을 해 둔다.
#
#  통과 조건
#   1. 작업 트리가 깨끗하다 (수정·스테이징·추적 안 된 파일 없음)
#   2. 업로드 경로(src, sql)에 무시된 파일이 없다
#      (예외: WEB-INF/lib/ojdbc6.jar, config.properties — 후자는 업로드에서 제외됨)
#   3. HEAD가 upstream/main에 포함돼 있다
#      또는 --allow-unmerged "사유"를 줬고, HEAD가 적어도 하나의 원격 추적 브랜치에 있다
#
#  사용법: tools/deploy-guard.sh [--allow-unmerged "사유"] [--marker-out 경로]
#  종료 코드: 0 진행, 1 거부, 2 잘못된 사용
#  --marker-out을 주면 배포할 커밋 정보를 그 경로에 쓴다 (서버의 WEB-INF/DEPLOYED_COMMIT)
#  모든 판단은 <git 공통 디렉터리>/jebris-deploy-guard.log 에 한 줄씩 남는다.
# =====================================================
set -euo pipefail

UPSTREAM_REF=refs/remotes/upstream/main
PAYLOAD_PATHS=(src sql tools/server_deploy.sh)
ALLOWED_IGNORED=(
  src/main/webapp/WEB-INF/lib/ojdbc6.jar
  src/main/java/config.properties
)

say()  { printf '[deploy-guard] %s\n' "$*" >&2; }
usage() { sed -n '2,18p' "$0" | sed 's/^# \{0,1\}//' >&2; }

override=0
reason=""
marker=""
while (($#)); do
  case "$1" in
    --allow-unmerged)
      [[ $# -ge 2 ]] || { say "ERROR --allow-unmerged 뒤에 사유가 필요해요."; exit 2; }
      override=1; reason=$2; shift 2 ;;
    --marker-out)
      [[ $# -ge 2 && -n "$2" ]] || { say "ERROR --marker-out 뒤에 경로가 필요해요."; exit 2; }
      marker=$2; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) say "ERROR 알 수 없는 인자예요: $1"; usage; exit 2 ;;
  esac
done

if ((override)); then
  trimmed=${reason//[[:space:]]/}
  if [[ -z "$trimmed" || ${#reason} -gt 200 || "$reason" == *[[:cntrl:]]* ]]; then
    say "ERROR --allow-unmerged 사유는 비어 있지 않은 한 줄(200자 이하)이어야 해요."
    exit 2
  fi
fi

top=$(git rev-parse --show-toplevel 2>/dev/null) || { say "REFUSE Git 저장소 안에서 실행해 주세요."; exit 1; }
cd "$top"
logfile="$(git rev-parse --path-format=absolute --git-common-dir)/jebris-deploy-guard.log"
now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
head=$(git rev-parse --verify -q 'HEAD^{commit}' || true)

log() { printf '%s\t%s\t%s\n' "$now" "${head:-none}" "$*" >> "$logfile" 2>/dev/null || true; }
refuse() { say "REFUSE $1"; log "REFUSE $1"; exit 1; }

[[ -n "$head" ]] || refuse "HEAD 커밋이 없어요."

dirty=$(git status --porcelain=v1 --untracked-files=all --ignore-submodules=none)
if [[ -n "$dirty" ]]; then
  say "커밋되지 않은 변경 또는 추적되지 않은 파일:"
  printf '%s\n' "$dirty" | head -20 >&2
  refuse "작업 트리가 깨끗하지 않아요. 커밋하거나 지운 뒤 다시 배포해 주세요."
fi

stray=$(git status --porcelain=v1 --ignored=matching --untracked-files=all -- "${PAYLOAD_PATHS[@]}" \
  | sed -n 's/^!! //p' | sed 's/^"\(.*\)"$/\1/' \
  | grep -vxF -f <(printf '%s\n' "${ALLOWED_IGNORED[@]}") || true)
if [[ -n "$stray" ]]; then
  say "업로드될 무시된 파일:"
  printf '%s\n' "$stray" | head -20 >&2
  refuse "업로드 경로에 Git에 없는 무시된 파일이 있어요. 지운 뒤 다시 배포해 주세요."
fi

upstream=$(git rev-parse --verify -q "$UPSTREAM_REF^{commit}" || true)
contained=no
used=0
if [[ -n "$upstream" ]] && git merge-base --is-ancestor "$head" "$upstream"; then
  contained=yes
fi

if [[ $contained == no ]]; then
  if [[ -z "$upstream" ]]; then
    msg="$UPSTREAM_REF 이 없어요 (git fetch upstream 필요)."
  else
    msg="HEAD가 upstream/main(${upstream:0:12})에 병합되지 않았어요."
  fi
  ((override)) || refuse "$msg 병합 후 배포하거나 --allow-unmerged \"사유\"로 명시적으로 우회해 주세요."
  remotes=$(git for-each-ref --contains "$head" --format='%(refname:short)' refs/remotes)
  [[ -n "$remotes" ]] || refuse "$msg 우회하더라도 HEAD가 원격 브랜치에 push돼 있어야 해요 (push 후 git fetch)."
  used=1
  say "WARNING 우회 배포: $msg"
  say "WARNING 사유: $reason"
  say "WARNING HEAD가 있는 원격 브랜치: $(printf '%s' "$remotes" | tr '\n' ' ')"
  log "OVERRIDE reason=$reason remotes=$(printf '%s' "$remotes" | tr '\n' ',')"
fi

tags=$(git tag --points-at "$head" | sort | paste -sd, -)
describe=$(git describe --tags --always "$head")

say "OK 배포할 커밋: $head"
say "OK 태그: ${tags:-(없음)}  describe: $describe"
say "OK upstream/main: ${upstream:-(없음)}  포함: $contained"
log "PROCEED tags=${tags:-none} contained=$contained override=$used"

if [[ -n "$marker" ]]; then
  mkdir -p "$(dirname "$marker")"
  {
    printf 'commit=%s\n' "$head"
    printf 'tag=%s\n' "${tags:-none}"
    printf 'describe=%s\n' "$describe"
    printf 'upstream_main=%s\n' "${upstream:-none}"
    printf 'contained_in_upstream_main=%s\n' "$contained"
    if ((used)); then
      printf 'override=yes\noverride_reason=%s\n' "$reason"
    else
      printf 'override=no\n'
    fi
    printf 'guarded_at=%s\n' "$now"
  } > "$marker"
  say "OK 버전 기록: $marker"
fi
exit 0
