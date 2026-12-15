#!/usr/bin/env bash
# 반입본 시험(D-133): 망이 끊긴 이름공간(unshare -rn) 안에서 풀린 리눅스 묶음을 돌린다. 성공 줄은 "OK …".
# 쓰기: unshare -rn bash smoke.sh <풀린 묶음 폴더>
set -euo pipefail
B=$1; cd "$B"
unset JAVA_HOME JAVA_TOOL_OPTIONS _JAVA_OPTIONS HTTPS_PROXY HTTP_PROXY https_proxy http_proxy SYSMRI_VULN SYSMRI_BOMS SYSMRI_FONT
# 루프백 켜기(ip 명령이 없어도 되게 ioctl)
python3 -c '
import fcntl, socket, struct
s = socket.socket(); req = struct.pack("16sH", b"lo", 0)
flags = struct.unpack("16sH", fcntl.ioctl(s, 0x8913, req))[1]
fcntl.ioctl(s, 0x8914, struct.pack("16sH", b"lo", flags | 1))'
if curl -s -m 5 -o /dev/null https://repo1.maven.org/; then echo "망이 살아 있다 — 시험 무효"; exit 1; fi
echo "OK 망 끊김 확인(외부 접속 실패)"
J=./jre/bin/java; [ -x "$J" ] || J=../sysmri-jre/bin/java   # D-141: JRE 는 옆 폴더 sysmri-jre 로 따로
"$J" -version 2>&1 | head -1 | grep -q 'version "21' && echo "OK JRE 21 로 실행($J)"
W=$(mktemp -d)
./sysmri.sh analyze sample --out "$W/s.db" > "$W/a.log" 2>&1 || { cat "$W/a.log"; exit 1; }
echo "OK 샘플 분석 → 스냅샷($(du -h "$W/s.db" | cut -f1))"
./sysmri.sh vulns --db "$W/s.db" > "$W/v.log" 2>&1 || { cat "$W/v.log"; exit 1; }
grep -q '기준일' "$W/v.log" || { cat "$W/v.log"; echo "CVE 번들을 못 읽음"; exit 1; }
echo "OK CVE 번들 읽음 — $(grep -m1 '기준일' "$W/v.log" | cut -c1-90)"
# 외부 SAST 엔진(D-144): 묶은 SpotBugs + FindSecBugs 가 망 없이 도는지(앱 jar 하나를 클래스로 준다)
SB=$(ls lib/store-sqlite-*.jar | head -1)
./sysmri.sh sast --src sample --spotbugs "$SB" --out "$W/sb.json" > "$W/sb.log" 2>&1 || { cat "$W/sb.log"; exit 1; }
grep -q '외부 도구 SpotBugs' "$W/sb.log" || { cat "$W/sb.log"; echo "SpotBugs 결과를 못 읽음"; exit 1; }
echo "OK SpotBugs + FindSecBugs 엔진 실행 — $(grep -m1 '외부 도구 SpotBugs' "$W/sb.log" | cut -c1-80)"
./sysmri.sh mri-report --db "$W/s.db" --out "$W/r.pdf" > "$W/r.log" 2>&1 || { cat "$W/r.log"; exit 1; }
head -c 4 "$W/r.pdf" | grep -q '%PDF' && echo "OK 결과서 PDF($(du -h "$W/r.pdf" | cut -f1), 같이 든 나눔고딕)"
./sysmri.sh server --db "$W/s.db" --port 7399 > "$W/s.log" 2>&1 &
P=$!
for _ in $(seq 1 60); do curl -s -o /dev/null http://127.0.0.1:7399/ && break; sleep 1; done
curl -s http://127.0.0.1:7399/ | grep -q '<div id="root">' && echo "OK 웹 화면 http://127.0.0.1:7399/"
N=$(curl -s http://127.0.0.1:7399/api/vulns | python3 -c 'import json,sys; d=json.load(sys.stdin); print(len(d.get("vulnerabilities", d.get("items", []))))' 2>/dev/null || echo "?")
curl -sf -o /dev/null http://127.0.0.1:7399/api/stack && echo "OK 웹 API(/api/stack·/api/vulns, 취약점 $N건)"
R=$(curl -s -X POST http://127.0.0.1:7399/mcp -H 'Content-Type: application/json' -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"smoke","version":"1"}}}')
echo "$R" | grep -q '"serverInfo"' && echo "OK MCP /mcp initialize 응답"
kill $P; wait $P 2>/dev/null || true
rm -rf "$W"
