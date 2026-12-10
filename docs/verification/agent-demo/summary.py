"""데모 작업 폴더의 단계별 산출물을 읽어 판정 요약(SUMMARY.md)을 낸다. run.sh 가 부른다.

python3 summary.py <작업 폴더> <분석 초> <생성·검증 초> <assemble 초> <adapt 초> [<channel 초>]
"""

import pathlib
import re
import sys

W = pathlib.Path(sys.argv[1])
SEC = (sys.argv[2:] + [""] * 5)[:5]
TXS = ["ac0101", "tr0201", "bnkacc0102"]
ADAPTERS = [("realname", "RealNameVerifier"), ("sms", "NoticeSender")]


def read(p):
    p = W / p
    return p.read_text(encoding="utf-8") if p.exists() else ""


def first(pattern, text, default="?"):
    m = re.search(pattern, text, re.M)
    return m.group(1).strip() if m else default


def table_rows(md, header_start):
    """header_start 로 시작하는 마크다운 표의 본문 행(구분선 뒤)을 칸 목록으로."""
    lines = md.splitlines()
    for i, line in enumerate(lines):
        if line.startswith(header_start):
            rows = []
            for row in lines[i + 2 :]:
                if not row.startswith("|"):
                    break
                rows.append([c.strip() for c in row.strip().strip("|").split("|")])
            return rows
    return []


def took(i):
    return f" · {SEC[i]}초" if SEC[i] else ""


out = []
add = out.append
add("# 현대화 에이전트 전 과정 데모 — 판정 요약\n")
add("벤치 앱(가상 은행, `benchmark/`)을 `docs/verification/agent-demo/run.sh` 한 명령으로 끝까지 돌린 결과다.")
add("생성은 녹화 재생(`agent/src/test/resources/replay/`, LLM 없음)이라 몇 번 돌려도 같은 시도 차례가 나온다.\n")

verdicts = []

# ① 분석
a = read("01-analyze/analyze.txt")
pat = read("01-analyze/patterns.txt")
diff = read("01-analyze/difficulty.md")
add(f"## ① 분석{took(0)}\n")
add(
    f"- 파일 {first(r'^filesAnalyzed: (\d+)', a)}개 분석 → 노드 {first(r'^nodes: (\d+)', a)} · "
    f"엣지 {first(r'^edges: (\d+)', a)} (`01-analyze/graph.db`, 이후 단계가 이 그래프를 읽는다)"
)
add(f"- 거래 패턴: {first(r'^(거래 \d+개.*)$', pat)} (`patterns.txt`)")
add(f"- 현대화 순서(난이도 낮은 것부터, `difficulty.md`) — 이 데모가 옮기는 거래는 ✔\n")
add("| 순서 | 화면 | 총점 | 패턴 | 빠른 성과 |")
add("| --- | --- | --- | --- | --- |")
picked = {"accountList.jsp", "TR0201.xml", "ACC0102.xml"}
for r in table_rows(diff, "| 순서 |"):
    mark = " ✔" if any(r[1].endswith(p) for p in picked) else ""
    add(f"| {r[0]} | {r[2]}{mark} | {r[3]} | {r[8]} | {r[11] or '-'} |")
add("")
verdicts.append(("① 분석", "그래프 저장" if "saved:" in a else "실패"))

# ②③ 생성·검증
add(f"## ②③ 생성(녹화 재생)·검증{took(1)}\n")
add("거래마다 원본(Spring 4.3·iBATIS)을 H2 에서 실제로 돌려 특성 케이스(골든)를 남기고, 생성기가 낸 시도를 차례로 컴파일해")
add("같은 DB·입력으로 비교한다. 다르면 차이를 피드백으로 주고 다음 시도. 통과한 시도엔 JUnit 특성 테스트·pom 을 붙여 `mvn test`.\n")
add("| 거래 | 결과 | 시도별 원본과 같음 | 처음 걸린 것(시도 1 피드백) | JUnit | 생성 프로젝트 mvn test |")
add("| --- | --- | --- | --- | --- | --- |")
all_pass = True
for t in TXS:
    rep = read(f"02-generate/{t}/report.md")
    name = first(r"^# 현대화 에이전트 보고서 — (.+)$", rep)
    ok = "통과" in first(r"^- 결과: (.+)$", rep, "")
    all_pass &= ok
    tries = " → ".join(r[2] for r in table_rows(rep, "| 시도 |"))
    block = rep.split("## 시도 1 피드백", 1)[1].split("```", 2)[1] if "## 시도 1 피드백" in rep else ""
    m = re.search(r"^- (c\d+) \(([^)]*)\)", block, re.M)
    n = int(first(r"중 (\d+)개가", block, "0"))
    fb = f"{m.group(1)} {m.group(2)}" + (f" 외 {n - 1}건" if n > 1 else "") if m else "-"
    junit = first(r"^- 실행: (통과 \d+/\d+|.+?)(?: \(|$)", rep, "-")
    build = first(r"^- `mvn -B test` → (.+?)(?: — |$)", rep, "-")
    add(f"| {name} | {'통과' if ok else '**실패**'} | {tries} | {fb} | {junit} | {build} |")
add("\n시도별 차이·피드백 전문은 `02-generate/<거래>/report.md`, 원본 결과는 `golden.json`, 생성기에 준 브리프는 `brief.md`.\n")
verdicts.append(("②③ 생성·검증", f"거래 {len(TXS)}개 {'모두 통과' if all_pass else '일부 실패'}"))

# ④ assemble
asm = read("04-assemble/assemble.log")
add(f"## ④ assemble{took(2)}\n")
add(f"- 모은 거래: {first(r'^모은 거래: (.+)$', asm)} → `04-assemble/app` (Spring Boot {first(r'Spring Boot ([0-9.]+)', asm)})")
add(f"- 공통 포트: {first(r'^공통 포트: (.+)$', asm)} · 거래별 실행 클래스·단일 거래 호환 입구는 빼고 프로젝트 하나로")
add(f"- {first(r'^(파일 \d+개)', asm)}, 상태 파일 `sysmri/project.properties`")
prod = read("04-assemble/app/src/main/resources/application-prod.properties")
moved = re.findall(r"^#   원본 (\S+?)=.*\nspring\.datasource\.hikari\.([\w-]+)=(?:\$\{\w+:)?(.*?)\}?$", prod, re.M)
review = re.search(r"^# 검토.*\n((?:#   .*\n)*)", prod, re.M)
n_review = len(review.group(1).splitlines()) if review else 0
src = first(r"^# 커넥션 풀\(HikariCP\)\. 원본 (.+?) 에서 옮긴 값", prod, "")
pool = ", ".join(f"{a} → {b}={v}" for a, b, v in moved) or "옮긴 값 없음(기본값)"
add(f"- 운영 커넥션 풀(D-065): {('원본 `' + src + '` 의 ') if src else ''}{pool} · 검토 {n_review}건 (`application-prod.properties`)\n")
verdicts.append(("④ assemble", "완료" if "파일" in asm else "실패"))

# ⑤ adapt + mvn test
add(f"## ⑤ adapt + 모은 프로젝트 mvn test{took(3)}\n")
add("| 포트 | 결과 | 원본 구현 → 새 어댑터 | 시도별 같은 케이스 | 어댑터 JUnit |")
add("| --- | --- | --- | --- | --- |")
ad_ok = True
for d, port in ADAPTERS:
    rep = read(f"05-adapt/{d}/report.md")
    ok = "통과" in first(r"^- 결과: (.+)$", rep, "")
    ad_ok &= ok
    impl = first(r"^- 원본 구현: `([^`]+)`", rep).rsplit(".", 1)[-1]
    new = first(r"^- 어댑터: `([^`]+)`", rep)
    tries = " → ".join(r[2] for r in table_rows(rep, "| 시도 |"))
    add(f"| {port} | {'통과' if ok else '**실패**'} | {impl} → `{new}` | {tries} | {first(r'^- 어댑터 JUnit: (.+)$', rep, '-')} |")
mvn = read("05-adapt/mvn-test.log")
tot = re.findall(r"^\[\w+\] Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)$", mvn, re.M)
built = "BUILD SUCCESS" in mvn
if tot:
    n, f, e, s = tot[-1]
    add(f"\n모은 프로젝트 `mvn test`: **{'성공' if built else '실패'}** — 테스트 {n}개, 실패 {f} · 오류 {e} · 건너뜀 {s} (`05-adapt/mvn-test.log`)\n")
verdicts.append(("⑤ adapt·mvn test", f"어댑터 {'모두 통과' if ad_ok else '실패'} · mvn test {tot[-1][0] + '개 ' if tot else ''}{'성공' if built else '실패'}"))

# ⑥ channel-upgrade
cmp = read("06-channel/compare.txt")
add(f"## ⑥ channel-upgrade{took(4)}\n")
if cmp:
    same = re.findall(r"^같음\s+(\S+) \((.+)\)$", cmp, re.M)
    other = re.findall(r"^다름\s+(\S+)", cmp, re.M)
    add("남는 채널(`bank-channel`, Spring 4.3·JSP)을 OpenRewrite 로 기계 변환한 뒤 `sysmri channel-upgrade` 로 Boot 3 war 를 만들고,")
    add("분석 그래프에서 뽑은 요청(`sysmri channel-requests`)을 전(Tomcat 9)·후(Boot 3)에 같은 흉내 백엔드로 보내 견줬다.\n")
    add("| 요청 | 판정 |")
    add("| --- | --- |")
    for nm, st in same:
        add(f"| `{nm}` | 같음 ({st.replace('HTTP/1.1', '').strip()}) |")
    for nm in other:
        add(f"| `{nm}` | **다름** |")
    covered = re.findall(r"^덮은 화면 (\S+) ← (\S+)$", cmp, re.M)
    add(f"\n같음 {len(same)} · 다름 {len(other)} — 차이 전문은 `06-channel/compare/`")
    if covered:
        add("WEB-INF 화면(뷰로만 닿음)은 그리는 요청이 덮었다: " + " · ".join(f"`{v}` ← {r}" for v, r in covered))
    add("")
    verdicts.append(("⑥ channel-upgrade", f"요청 {len(same) + len(other)}개 중 같음 {len(same)}"))
else:
    add("건너뜀(SKIP_CHANNEL)\n")
    verdicts.append(("⑥ channel-upgrade", "건너뜀"))

head = ["## 한눈에\n", "| 단계 | 판정 |", "| --- | --- |"] + [f"| {k} | {v} |" for k, v in verdicts] + [""]
print("\n".join(out[:3] + head + out[3:]))
