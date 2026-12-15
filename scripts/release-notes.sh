#!/usr/bin/env bash
# CHANGELOG.md 에서 태그 판의 절을 꺼낸다(릴리스 노트). 절이 없으면 실패 — 기록 없는 릴리스를 막는다(docs/releasing.md).
#   bash scripts/release-notes.sh v0.1.0       → "## [0.1.0]" 절 본문
#   bash scripts/release-notes.sh v0.2.0-rc1   → 시험판은 "## [0.2.0]" 절, 없으면 "## [Unreleased]" 절
set -euo pipefail
TAG=${1:?태그를 준다(예: v0.1.0)}
FILE=${CHANGELOG:-CHANGELOG.md}
[[ "$TAG" =~ ^v([0-9]+\.[0-9]+\.[0-9]+)(-.+)?$ ]] || { echo "✗ 태그 모양이 vMAJOR.MINOR.PATCH[-pre] 가 아니다: $TAG" >&2; exit 2; }
VER=${BASH_REMATCH[1]}; PRE=${BASH_REMATCH[2]}
section() { awk -v h="## [$1]" 'index($0,h)==1{on=1;next} on&&(/^## \[/||/^\[[^]]+\]: /){exit} on{print}' "$FILE"; }
body=$(section "$VER")
[ -z "$(printf '%s' "$body" | tr -d '[:space:]')" ] && [ -n "$PRE" ] && body=$(section Unreleased)
if [ -z "$(printf '%s' "$body" | tr -d '[:space:]')" ]; then
  echo "✗ $FILE 에 [$VER] 절이 없거나 비었다 — 릴리스 전에 Unreleased 를 [$VER] 로 옮긴다" >&2; exit 1
fi
printf '%s\n' "$body" | sed -e '/./,$!d'
