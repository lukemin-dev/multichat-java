#!/bin/bash
# Claude Code가 답을 끝낼 때마다 테스트를 돌리는 Stop 훅.
# 실패하면 한 번 되돌려 보내 고치게 하고, 그래도 실패하면 알리고 멈춘다.
VERIFY='./scripts/test.sh'

input=$(cat)
cd "${CLAUDE_PROJECT_DIR:-.}" || exit 0

# 바뀐 파일이 없으면(질문만 한 경우) 돌리지 않는다.
[ -n "$(git status --porcelain 2>/dev/null)" ] || exit 0

log=$(mktemp)
trap 'rm -f "$log"' EXIT
if bash -c "$VERIFY" >"$log" 2>&1; then
  exit 0
fi

# 이미 한 번 되돌려 보낸 뒤라면 다시 막지 않는다. 끝없이 도는 것을 막기 위해서다.
if printf '%s' "$input" | grep -Eq '"stop_hook_active"[[:space:]]*:[[:space:]]*true'; then
  printf '{"systemMessage":"테스트가 아직 실패합니다. 직접 확인해 주세요."}\n'
  exit 0
fi

{
  echo "테스트가 실패했습니다. 원인을 고친 뒤 끝내세요. 테스트를 지우거나 건너뛰지 마세요."
  echo "명령: $VERIFY"
  tail -n 40 "$log"
} >&2
# stdout이 비어 있고 stderr에 "No such file"이 있으면 Claude Code는 훅 파일이 없다고 보고 막지 않는다.
echo "테스트 실패"
exit 2
