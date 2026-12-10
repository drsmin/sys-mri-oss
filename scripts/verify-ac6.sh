#!/usr/bin/env bash
# AC-6 수동 시나리오: 벤치마크에 sysmri MCP 서버를 붙인 Claude Code 에 실무 질문 5개를 묻고,
# 질문마다 호출된 도구·응답 크기·잘림·최종 답을 남긴다. 판정은 docs/verification/ac-6.md 의 정답과 사람이 비교한다.
#
#   bash scripts/verify-ac6.sh [출력 폴더]      (기본 build/ac6)
#
# 필요: JDK 21, python3, 로그인된 claude CLI. 질문 하나에 20~60초, 5개를 동시에 돌린다.
# Claude 는 sysmri 도구만 쓸 수 있다(Bash·Read 등 금지) — 소스를 직접 읽어 맞히는 일을 막는다.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$(mkdir -p "${1:-$ROOT/build/ac6}" && cd "${1:-$ROOT/build/ac6}" && pwd)"
SYSMRI="$ROOT/app/build/install/sysmri/bin/sysmri"

(cd "$ROOT" && ./gradlew :app:installDist -q)
rm -f "$OUT/bank.sysmri.db"
"$SYSMRI" analyze "$ROOT/benchmark" --out "$OUT/bank.sysmri.db" --system bank | tail -1
cat >"$OUT/mcp.json" <<EOF
{"mcpServers":{"sysmri":{"command":"$SYSMRI","args":["mcp","--db","$OUT/bank.sysmri.db","--system","bank","--root","$ROOT/benchmark"]}}}
EOF

QUESTIONS=(
  "bank 시스템에서 TB_ACCOUNT 테이블의 BALANCE 컬럼을 바꾸면 영향받는 화면과 거래코드는? 각각 CRUD 도 알려줘."
  "이체 화면(TR0201)에서 시작해 어떤 테이블까지 어떤 경로로 가는지 흐름을 보여줘."
  "MCI 전문 ACC0102 레이아웃을 바꾸면 함께 고쳐야 할 코드와 영향받는 화면은?"
  "LAST_TRN_DTM 컬럼을 쓰는 SQL 은 어디 있고, 그걸 쓰는 화면은?"
  "표준 흐름(화면→채널 컨트롤러→서비스→DAO→SQL→테이블)에서 벗어난 비정형 거래·화면을 찾아줘."
)

cd "$OUT"
for i in "${!QUESTIONS[@]}"; do
  q="q$((i + 1))"
  claude -p "${QUESTIONS[$i]}" --mcp-config mcp.json --strict-mcp-config \
    --allowedTools "mcp__sysmri__*" \
    --disallowedTools "Bash,Read,Grep,Glob,Edit,Write,WebFetch,WebSearch,Agent,Task" \
    --output-format stream-json --verbose <"/dev/null" >"$q.jsonl" 2>"$q.err" &
done
wait

python3 - "$OUT" <<'PY'
import json, pathlib, sys
out = pathlib.Path(sys.argv[1])
for f in sorted(out.glob("q*.jsonl")):
    calls, sizes, trunc, answer = [], [], 0, "(답 없음 — .err 확인)"
    for line in f.open(encoding="utf-8"):
        try:
            e = json.loads(line)
        except ValueError:
            continue
        msg = e.get("message", {})
        for c in msg.get("content", []) if isinstance(msg.get("content"), list) else []:
            if c.get("type") == "tool_use" and c["name"].startswith("mcp__sysmri__"):
                calls.append(c["name"][13:] + " " + json.dumps(c["input"], ensure_ascii=False))
            if c.get("type") == "tool_result":
                t = c["content"] if isinstance(c["content"], str) else "".join(x.get("text", "") for x in c["content"])
                if t:
                    sizes.append(len(t))
                    trunc += '"truncated":true' in t
        if e.get("type") == "result":
            answer = e.get("result") or answer
    report = [f"# {f.stem}", f"도구 호출 {len(calls)}회 · 최대 응답 {max(sizes, default=0)}자 · 잘림 {trunc}회", ""]
    report += [f"{n}. {c}" for n, c in enumerate(calls, 1)] + ["", "## 답", answer]
    (out / f"{f.stem}.md").write_text("\n".join(report), encoding="utf-8")
    print(f"{f.stem}: 도구 {len(calls)}회, 최대 {max(sizes, default=0)}자, 잘림 {trunc} → {out / (f.stem + '.md')}")
PY
