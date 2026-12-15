#!/usr/bin/env python3
"""반입본 라이선스 목록(D-133). lib/ 의 외부 jar 는 jar 안 pom.properties 로 좌표를 찾고 Maven 저장소(미러) pom 의
<licenses>(없으면 부모)를 읽는다. 화면 빌드물에 든 npm 패키지는 node_modules 의 package.json license.
쓰기: licenses.py <lib 폴더[:더 볼 폴더…]> <frontend 폴더> <저장소 URL> <캐시 폴더> <출력 csv>
lib 뒤 폴더(lib/spotbugs 등, D-144)는 "jar(<lib 기준 경로> 엔진, 따로 실행)" 종류로 적는다.
못 찾은 줄은 '확인 필요' — 반입 신청 전에 사람이 채운다."""
import csv, json, os, re, sys, urllib.request, zipfile
import xml.etree.ElementTree as ET

lib, front, repo, cache, out = sys.argv[1:6]
# jar 안에 pom.properties 가 없으면(Gradle 로 만든 Spring·Tomcat 등) Gradle 캐시 경로 group/artifact/version/해시/파일 로 좌표를 찾는다.
GCACHE = os.path.join(os.environ.get("GRADLE_USER_HOME", os.path.expanduser("~/.gradle")), "caches/modules-2/files-2.1")
BYNAME = {}
if os.path.isdir(GCACHE):
    for dp, _, fs in os.walk(GCACHE):
        for f in fs:
            if f.endswith(".jar"):
                parts = os.path.relpath(dp, GCACHE).split(os.sep)
                if len(parts) == 4:
                    BYNAME.setdefault(f, (parts[0], parts[1], parts[2]))
OWN = re.compile(r"^(app|core|mcp|web|agent|lang-[a-z]+|store-sqlite|report-pdf|llm-[a-z]+)-\d")
os.makedirs(cache, exist_ok=True)

def pom(g, a, v):
    p = os.path.join(cache, f"{g}_{a}_{v}.pom")
    if not os.path.exists(p):
        url = f"{repo}/{g.replace('.', '/')}/{a}/{v}/{a}-{v}.pom"
        try:
            with urllib.request.urlopen(url, timeout=30) as r:
                data = r.read()
        except Exception:
            data = b""
        with open(p, "wb") as f:
            f.write(data)
    with open(p, "rb") as f:
        data = f.read()
    if not data:
        return None
    try:
        root = ET.fromstring(re.sub(rb'\sxmlns="[^"]+"', b"", data, count=1))
    except ET.ParseError:
        return None
    return root

def licenses(g, a, v, depth=0):
    root = pom(g, a, v)
    if root is None or depth > 6:
        return "", ""
    ls = root.findall("./licenses/license")
    if ls:
        names = "; ".join((l.findtext("name") or "").strip() for l in ls)
        urls = "; ".join((l.findtext("url") or "").strip() for l in ls)
        return names, urls
    par = root.find("parent")
    if par is not None:
        return licenses(par.findtext("groupId"), par.findtext("artifactId"), par.findtext("version"), depth + 1)
    return "", ""

def coord(jar):
    base = os.path.basename(jar)[:-4]
    found = []
    with zipfile.ZipFile(jar) as z:
        for n in z.namelist():
            if n.startswith("META-INF/maven/") and n.endswith("pom.properties"):
                props = dict(
                    l.split("=", 1) for l in z.read(n).decode("utf-8", "replace").splitlines()
                    if "=" in l and not l.startswith("#"))
                found.append((props.get("groupId", ""), props.get("artifactId", ""), props.get("version", "")))
    for g, a, v in found:
        if base == f"{a}-{v}":
            return g, a, v
    if len(found) == 1:
        return found[0]
    return BYNAME.get(os.path.basename(jar))

rows = []
DIRS = lib.split(":")
for i, d in enumerate(DIRS):
    kind = "jar" if i == 0 else f"jar({os.path.relpath(d, DIRS[0])} 엔진, 따로 실행)"
    for j in sorted(os.listdir(d)):
        if not j.endswith(".jar") or OWN.match(j):
            continue
        c = coord(os.path.join(d, j)) or BYNAME.get(j)
        if not c:
            rows.append([kind, j, "", "", "확인 필요", ""])
            continue
        n, u = licenses(*c)
        rows.append([kind, j, f"{c[0]}:{c[1]}", c[2], n or "확인 필요", u])

pkg = json.load(open(os.path.join(front, "package.json")))
for name in sorted(pkg.get("dependencies", {})):
    pj = os.path.join(front, "node_modules", name, "package.json")
    lic, ver = "확인 필요", ""
    if os.path.exists(pj):
        d = json.load(open(pj))
        lic, ver = d.get("license") or lic, d.get("version", "")
        if isinstance(lic, dict):
            lic = lic.get("type", "확인 필요")
    rows.append(["npm(화면에 묶임)", name, name, ver, lic, f"https://www.npmjs.com/package/{name}"])

with open(out, "w", newline="", encoding="utf-8-sig") as f:
    w = csv.writer(f)
    w.writerow(["종류", "파일·패키지", "좌표", "버전", "라이선스", "근거 URL"])
    w.writerows(rows)
miss = sum(1 for r in rows if r[4] == "확인 필요")
print(f"라이선스 {len(rows)}줄 · 확인 필요 {miss}")
