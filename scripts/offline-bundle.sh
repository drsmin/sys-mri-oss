#!/usr/bin/env bash
# 내부망(폐쇄망) 반입본 만들기(D-133). 인터넷 되는 PC 에서 돌린다. 결과는 OUT(기본 build/offline-bundle)에:
#   sysmri-offline-<태그>-windows-x64.zip · sysmri-offline-<태그>-linux-x64.tar.gz   ← 1단계: 앱(JRE 없음)
#   jre/sysmri-jre-<JRE 판>-<플랫폼>.zip|tar.gz  ← JRE 는 따로(D-141): 앱 폴더 옆에 한 번 풀어 두면 판이 바뀔 때만 다시
#   server/sysmri-app-<태그>.zip · server/sysmri-deps-<지문>.zip                      ← 2단계: 서버용(앱/의존 jar 나눔)
#   SHA256SUMS.txt · LICENSES.csv · 반입신청서.md · 검증결과.txt
#
# 사용: bash scripts/offline-bundle.sh
# 환경 변수(모두 선택):
#   OUT=<폴더>            결과 폴더            CACHE=<폴더>   내려받은 것 보관(다시 돌릴 때 재사용)
#   MIRROR=<Maven URL>    pom·BOM 받을 곳(기본 Maven Central. 429 면 Google 미러)
#   JRE_VERSION=21.0.10+7 Temurin JRE 판      PLATFORMS="windows-x64 linux-x64"
#   BOOT_VERSIONS="…"     BOM 표에 담을 Spring Boot 판들(바꾸면 BOM 표를 다시 만든다, 약 7분)
#   FULL=1                풀버전: JRE 를 앱 폴더 안 jre/ 에 넣는다(이름 …-<플랫폼>-full, 따로 JRE 묶음 없음). 처음 반입·JDK 없는 PC 용
#   SPLIT=100m            7z 분할 압축본도 만든다 → OUT/7z/*.7z.001…·SHA256SUMS-7z.txt·풀기.txt(윈도우 7-Zip 으로 .001 만 풀면 됨)
#   JRE=0                 JRE 묶음(jre/sysmri-jre-<판>-<플랫폼>)을 만들지 않는다 — 판이 그대로면 앱 묶음만 반입(D-141)
#   SKIP_GATE=1           게이트(scripts/check.sh) 건너뜀 — 검증결과에 남는다
#   ALLOW_DIRTY=1         커밋 안 된 변경이 있어도 만든다 — 검증결과에 남는다
#   BUNDLE_TAG=v0.1.0     묶음 이름·README 의 판 표시(기본 <날짜>-<커밋>). 태그 릴리스(.github/workflows/release.yml)가 쓴다
#   SERVER=0              2단계 서버용(앱/의존 jar) 묶음을 만들지 않는다(PC 시험 반입만 할 때)
# 실데이터·비밀값은 넣지 않는다(D-003): 샘플은 가상 은행 앱(benchmark/bank-core·bank-channel)뿐이다.
set -euo pipefail
ROOT=$(git rev-parse --show-toplevel)
cd "$ROOT"
OUT=${OUT:-$ROOT/build/offline-bundle}
CACHE=${CACHE:-$ROOT/build/offline-cache}
MIRROR=${MIRROR:-https://repo1.maven.org/maven2}
JRE_VERSION=${JRE_VERSION:-21.0.10+7}
PLATFORMS=${PLATFORMS:-windows-x64 linux-x64}
BOOT_VERSIONS=${BOOT_VERSIONS:-1.5.22.RELEASE 2.0.9.RELEASE 2.1.18.RELEASE 2.2.13.RELEASE 2.3.12.RELEASE 2.4.13 2.5.15 2.6.15 2.7.18 3.0.13 3.1.12 3.2.12 3.3.13 3.4.5 3.4.13 3.5.0 3.5.16 4.0.10 4.1.3}
export LC_ALL=C.UTF-8

step() { printf '\n━━ %s\n' "$*"; }
CHECKS=()
ok() { CHECKS+=("✓ $*"); echo "  ✓ $*"; }
bad() { CHECKS+=("✗ $*"); echo "  ✗ $*" >&2; }
fetch() { [ -s "$2" ] || { echo "  받기 $1"; curl -fsSL --retry 3 -o "$2.part" "$1" && mv "$2.part" "$2"; }; }

COMMIT=$(git rev-parse --short=10 HEAD)
TAG=${BUNDLE_TAG:-$(date +%Y%m%d)-$(git rev-parse --short=7 HEAD)}   # 릴리스 워크플로는 git 태그(v0.1.0 등)를 넘긴다
DIRTY=$(git status --porcelain | grep -v '^??' || true)
if [ -n "$DIRTY" ] && [ "${ALLOW_DIRTY:-}" != 1 ]; then
  echo "✗ 커밋 안 된 변경이 있다 — 반입본 = 커밋 하나. 커밋하거나 ALLOW_DIRTY=1" >&2; exit 1
fi
rm -rf "$OUT"; mkdir -p "$OUT/server" "$CACHE"

step "① 게이트"
if [ "${SKIP_GATE:-}" = 1 ]; then CHECKS+=("△ 게이트 건너뜀(SKIP_GATE=1)"); else bash scripts/check.sh && ok "게이트(scripts/check.sh) 통과"; fi

step "② 빌드(외부 API 전용 llm-anthropic 뺌)"
VER_ARG=(); [[ "$TAG" =~ ^v([0-9]+\.[0-9]+\.[0-9]+.*)$ ]] && VER_ARG=(-Psysmri.version="${BASH_REMATCH[1]}")   # 태그 판이면 jar 판 번호도 맞춘다
./gradlew -q :app:installDist -Psysmri.offline=true "${VER_ARG[@]}"
DIST=app/build/install/sysmri
ls "$DIST"/lib | grep -q '^llm-anthropic' && { bad "llm-anthropic 이 남았다"; exit 1; }
ok "빌드 — jar $(ls "$DIST"/lib | wc -l)개"

step "③ 내려받기(JRE·OSV·글꼴)"
JF=${JRE_VERSION/+/_}; JT=${JRE_VERSION/+/%2B}
JB=https://github.com/adoptium/temurin21-binaries/releases/download/jdk-$JT
for p in $PLATFORMS; do
  case $p in
    windows-x64) f=OpenJDK21U-jre_x64_windows_hotspot_$JF.zip ;;
    linux-x64) f=OpenJDK21U-jre_x64_linux_hotspot_$JF.tar.gz ;;
    *) echo "모르는 플랫폼 $p" >&2; exit 1 ;;
  esac
  fetch "$JB/$f" "$CACHE/$f"; fetch "$JB/$f.sha256.txt" "$CACHE/$f.sha256.txt"
  (cd "$CACHE" && sha256sum -c --quiet "$f.sha256.txt") && ok "JRE $p 지문 일치($f)"
done
for e in Maven npm PyPI Packagist; do fetch "https://osv-vulnerabilities.storage.googleapis.com/$e/all.zip" "$CACHE/osv-$e.zip"; done
GF=https://raw.githubusercontent.com/google/fonts/main/ofl/nanumgothic
for f in NanumGothic-Regular.ttf NanumGothic-Bold.ttf OFL.txt; do fetch "$GF/$f" "$CACHE/$f"; done

step "④ 데이터 묶음(CVE 번들·BOM 표)"
SYSMRI="$DIST/bin/sysmri"
DATA="$OUT/.stage/data"; mkdir -p "$DATA"
"$SYSMRI" vuln-bundle --osv "$CACHE/osv-Maven.zip,$CACHE/osv-npm.zip,$CACHE/osv-PyPI.zip,$CACHE/osv-Packagist.zip" --out "$DATA/sysmri-vuln.tsv.gz" 2>&1 | grep -v '^Picked up' | tail -1
BOMS=$(for v in $BOOT_VERSIONS; do printf 'org.springframework.boot:spring-boot-dependencies:%s,' "$v"; done); BOMS=${BOMS%,}
BKEY=$(printf %s "$BOMS" | sha256sum | cut -c1-12)
if [ ! -s "$CACHE/sysmri-bom-$BKEY.txt.gz" ]; then
  "$SYSMRI" bom-bundle --bom "$BOMS" --central --central-url "$MIRROR" --out "$CACHE/sysmri-bom-$BKEY.txt.gz" 2>&1 | grep -v '^Picked up' | tail -1
fi
cp "$CACHE/sysmri-bom-$BKEY.txt.gz" "$DATA/sysmri-bom.txt.gz"
ok "CVE 번들 $(du -h "$DATA/sysmri-vuln.tsv.gz" | cut -f1) · BOM 표 $(du -h "$DATA/sysmri-bom.txt.gz" | cut -f1)(Boot $(echo $BOOT_VERSIONS | wc -w)판)"

step "⑤ 공통 틀"
COMMON="$OUT/.stage/common"; mkdir -p "$COMMON/lib" "$COMMON/fonts" "$COMMON/sample"
cp "$DIST"/lib/*.jar "$COMMON/lib/"
# 외부 SAST 엔진(D-144): SpotBugs + FindSecBugs(LGPL-2.1) — 앱 클래스패스(lib\*)와 섞지 않고 lib/spotbugs/ 에 따로
[ -d "$DIST/lib/spotbugs/plugin" ] || { bad "lib/spotbugs 가 없다(installDist)"; exit 1; }
cp -r "$DIST/lib/spotbugs" "$COMMON/lib/spotbugs"
cp -r "$DATA" "$COMMON/data"
cp "$CACHE"/NanumGothic-Regular.ttf "$CACHE"/NanumGothic-Bold.ttf "$COMMON/fonts/"; cp "$CACHE/OFL.txt" "$COMMON/fonts/OFL-NanumGothic.txt"
cp -r benchmark/bank-core benchmark/bank-channel "$COMMON/sample/"
cp scripts/offline/sysmri.sh scripts/offline/start.sh "$COMMON/"
for f in sysmri.cmd start.cmd; do sed 's/$/\r/' "scripts/offline/$f" > "$COMMON/$f"; done
chmod +x "$COMMON"/*.sh
sed -e "s/@TAG@/$TAG/g" -e "s/@COMMIT@/$COMMIT/g" -e "s/@JRE@/$JRE_VERSION/g" scripts/offline/README.md > "$COMMON/README.md"
python3 scripts/offline/licenses.py "$COMMON/lib:$COMMON/lib/spotbugs:$COMMON/lib/spotbugs/plugin" web/frontend "$MIRROR" "$CACHE/poms" "$OUT/LICENSES.csv"
{ echo '종류,파일·패키지,좌표,버전,라이선스,근거 URL'
  echo "JRE,Eclipse Temurin JRE,,$JRE_VERSION,GPL-2.0 WITH Classpath-exception-2.0,https://adoptium.net/about/"
  echo "글꼴,NanumGothic,,,SIL Open Font License 1.1,https://fonts.google.com/specimen/Nanum+Gothic"
  echo "데이터,OSV 취약점 데이터(Maven·npm·PyPI·Packagist),,$(date +%F),CC-BY-4.0 등 출처별,https://google.github.io/osv.dev/data/"
} | sed '1d' >> "$OUT/LICENSES.csv"
cp "$OUT/LICENSES.csv" "$COMMON/LICENSES.csv"
cp LICENSE NOTICE "$COMMON/"   # 공개 라이선스·제3자 고지(OSV 출처 표기 포함)를 묶음마다
{ echo "SYS-MRI 내부망 반입본 $TAG"; echo "커밋 $COMMIT ($(git log -1 --format=%cd --date=iso))"; echo "만든 때 $(date -Iseconds)"
  echo "JRE Temurin $JRE_VERSION"; echo "BOM 표 Boot: $BOOT_VERSIONS"
  echo "CVE 번들 머리말:"; { zcat "$DATA/sysmri-vuln.tsv.gz" 2>/dev/null || true; } | head -5 | { grep "^#" || true; } | sed "s/^/  /"
} > "$COMMON/BUILD-INFO.txt"

step "⑥ 플랫폼별 묶기"
NAMES=(); SUF=; [ "${FULL:-0}" = 1 ] && { SUF=-full; JRE=0; }
for p in $PLATFORMS; do
  n=sysmri-offline-$TAG-$p$SUF; d="$OUT/.stage/$n"; rm -rf "$d"; cp -r "$COMMON" "$d"
  if [ "${FULL:-0}" = 1 ]; then  # 풀버전: 앱 안 jre/ — 실행기가 SYSMRI_JAVA 다음으로 먼저 찾는다
    mkdir -p "$d/.jt"
    case $p in
      windows-x64) (cd "$d/.jt" && unzip -q "$CACHE/OpenJDK21U-jre_x64_windows_hotspot_$JF.zip") ;;
      linux-x64) tar -xzf "$CACHE/OpenJDK21U-jre_x64_linux_hotspot_$JF.tar.gz" -C "$d/.jt" ;;
    esac
    mv "$d"/.jt/*/ "$d/jre"; rmdir "$d/.jt"; echo "$JRE_VERSION" > "$d/jre/SYSMRI-JRE-VERSION.txt"
    ok "풀버전 $p: JRE $JRE_VERSION 을 앱 안 jre/ 에 넣음"
  fi
  sed -i -e "/<!--JRE-$([ -n "$SUF" ] && echo SPLIT || echo FULL)-->/,/<!--\/JRE-$([ -n "$SUF" ] && echo SPLIT || echo FULL)-->/d" -e '/<!--\/\?JRE-\(FULL\|SPLIT\)-->/d' "$d/README.md"
  # JRE 는 앱 묶음에 넣지 않고 따로(D-141): 압축 안 맨 위 폴더 sysmri-jre/ — 앱 폴더와 나란히 풀면 실행기가 찾는다
  j=sysmri-jre-${JRE_VERSION/+/_}-$p; jd="$OUT/.stage/jre-$p"; rm -rf "$jd"; mkdir -p "$jd/tmp" "$OUT/jre"
  case $p in
    windows-x64)
      rm -f "$d"/*.sh
      (cd "$OUT/.stage" && zip -qr -X "$OUT/$n.zip" "$n"); NAMES+=("$n.zip")
      if [ "${JRE:-1}" != 0 ]; then
        (cd "$jd/tmp" && unzip -q "$CACHE/OpenJDK21U-jre_x64_windows_hotspot_$JF.zip"); mv "$jd"/tmp/*/ "$jd/sysmri-jre"
        echo "$JRE_VERSION" > "$jd/sysmri-jre/SYSMRI-JRE-VERSION.txt"
        (cd "$jd" && zip -qr -X "$OUT/jre/$j.zip" sysmri-jre)
      fi ;;
    linux-x64)
      rm -f "$d"/*.cmd
      tar -czf "$OUT/$n.tar.gz" -C "$OUT/.stage" "$n"; NAMES+=("$n.tar.gz")
      if [ "${JRE:-1}" != 0 ]; then
        tar -xzf "$CACHE/OpenJDK21U-jre_x64_linux_hotspot_$JF.tar.gz" -C "$jd/tmp"; mv "$jd"/tmp/*/ "$jd/sysmri-jre"
        echo "$JRE_VERSION" > "$jd/sysmri-jre/SYSMRI-JRE-VERSION.txt"
        tar -czf "$OUT/jre/$j.tar.gz" -C "$jd" sysmri-jre
      fi ;;
  esac
  [ "${JRE:-1}" != 0 ] && ok "JRE $JRE_VERSION $p 따로 묶음 $(du -h "$OUT"/jre/"$j".* | cut -f1)"
  ok "$p 묶음 $(du -h "$OUT/${NAMES[-1]}" | cut -f1)"
done

step "⑦ 2단계 서버용: 앱 / 의존 jar 나누기"
if [ "${SERVER:-1}" = 0 ]; then CHECKS+=("△ 서버용 묶음 건너뜀(SERVER=0)"); else
OWN='^(app|core|mcp|web|agent|lang-[a-z]+|store-sqlite|report-pdf|llm-[a-z]+)-[0-9]'
S="$OUT/.stage/server"; mkdir -p "$S/deps/lib" "$S/app/lib"
for j in "$COMMON"/lib/*.jar; do b=$(basename "$j"); if [[ $b =~ $OWN ]]; then cp "$j" "$S/app/lib/"; else cp "$j" "$S/deps/lib/"; fi; done
cp -r "$COMMON/lib/spotbugs" "$S/deps/lib/spotbugs"   # 외부 SAST 엔진(D-144)은 의존 묶음 쪽 — 판이 바뀔 때만 다시
(cd "$S/deps/lib" && find . -name '*.jar' -print0 | xargs -0 sha256sum | sed 's| \./| |' | sort -k2) > "$S/deps/DEPS-SHA256.txt"
DEPKEY=$(sha256sum "$S/deps/DEPS-SHA256.txt" | cut -c1-12)
cp -r "$COMMON/data" "$COMMON/fonts" "$COMMON"/sysmri.sh "$COMMON/BUILD-INFO.txt" "$S/app/"; sed 's/$/\r/' scripts/offline/sysmri.cmd > "$S/app/sysmri.cmd"
echo "$DEPKEY" > "$S/app/DEPS-KEY.txt"; cp "$S/deps/DEPS-SHA256.txt" "$S/app/"
cp scripts/offline/SERVER.md "$S/app/SERVER.md"
(cd "$S/deps" && zip -qr -X "$OUT/server/sysmri-deps-$DEPKEY.zip" .)
(cd "$S/app" && zip -qr -X "$OUT/server/sysmri-app-$TAG.zip" .)
ok "서버용 앱 $(du -h "$OUT/server/sysmri-app-$TAG.zip" | cut -f1) · 의존 jar $(ls "$S/deps/lib" | wc -l)개 $(du -h "$OUT/server/sysmri-deps-$DEPKEY.zip" | cut -f1)(지문 $DEPKEY)"
fi

step "⑧ 검증 — 묶음 안 들여다보기"
if unzip -p "$COMMON/lib/web-"*.jar 'static/index.html' 'static/assets/*.css' | grep -Eiq '(src|href)="https?://|url\(https?://'; then
  bad "웹 화면이 외부 주소(CDN)를 부른다"; else ok "웹 화면에 외부 주소(CDN·웹 글꼴) 없음"; fi
LEAK=$(cd "$COMMON" && grep -rIlE '(AKIA[0-9A-Z]{16}|sk-ant-|sk-or-v1-|BEGIN (RSA |EC )?PRIVATE KEY)' . || true)
[ -z "$LEAK" ] && ok "비밀값 모양 문자열 없음(실행 파일·샘플·문서)" || bad "비밀값 모양: $LEAK"
MISS=$(grep -c ',확인 필요,' "$OUT/LICENSES.csv" || true)
[ "$MISS" = 0 ] && ok "라이선스 전부 확인됨" || CHECKS+=("△ 라이선스 확인 필요 $MISS줄 — LICENSES.csv 에서 채운다")

step "⑨ 검증 — 망 끊고 리눅스 묶음 실행(가능할 때)"
if [[ " $PLATFORMS " == *" linux-x64 "* ]] && unshare -rn true 2>/dev/null; then
  T=$(mktemp -d); tar -xzf "$OUT/sysmri-offline-$TAG-linux-x64$SUF.tar.gz" -C "$T"
  if [ -n "$SUF" ]; then :
  elif [ -f "$OUT/jre/sysmri-jre-${JRE_VERSION/+/_}-linux-x64.tar.gz" ]; then tar -xzf "$OUT/jre/sysmri-jre-${JRE_VERSION/+/_}-linux-x64.tar.gz" -C "$T"
  else tar -xzf "$CACHE/OpenJDK21U-jre_x64_linux_hotspot_$JF.tar.gz" -C "$T" && mv "$T"/jdk-*-jre "$T/sysmri-jre"; fi
  if unshare -rn bash scripts/offline/smoke.sh "$T/sysmri-offline-$TAG-linux-x64$SUF" > "$OUT/.smoke.log" 2>&1; then
    while IFS= read -r l; do ok "$l"; done < <(grep '^OK ' "$OUT/.smoke.log" | sed 's/^OK //')
  else bad "망 끊고 실행 실패 — $(tail -3 "$OUT/.smoke.log" | tr '\n' ' ')"; fi
  rm -rf "$T"
elif [[ " $PLATFORMS " == *" windows-x64 "* ]] && unshare -rn true 2>/dev/null && [ -n "${JAVA_HOME:-}" ]; then
  # 윈도우 묶음만 만들 때: 같은 zip 의 lib·data·글꼴·샘플을 이 PC 의 JDK 21 과 sysmri.sh 로 돌린다(.cmd·윈도우 JRE 는 윈도우에서 확인)
  T=$(mktemp -d); (cd "$T" && unzip -q "$OUT/sysmri-offline-$TAG-windows-x64$SUF.zip"); W="$T/sysmri-offline-$TAG-windows-x64$SUF"
  if [ -n "$SUF" ]; then [ -f "$W/jre/bin/java.exe" ] && grep -qx "$JRE_VERSION" "$W/jre/SYSMRI-JRE-VERSION.txt" && ok "(풀버전) zip 안 jre\\bin\\java.exe·판 $JRE_VERSION 확인" || bad "(풀버전) zip 안 jre 없음"; fi
  rm -rf "$W/jre"; ln -s "$JAVA_HOME" "$W/jre"; cp scripts/offline/sysmri.sh "$W/"; chmod +x "$W/sysmri.sh"
  if unshare -rn bash scripts/offline/smoke.sh "$W" > "$OUT/.smoke.log" 2>&1; then
    ok "(윈도우 zip 내용) 윈도우 JRE 대신 이 PC 의 JDK 21 로 실행 — .cmd 실행기는 윈도우에서 확인"
    while IFS= read -r l; do ok "(윈도우 zip 내용) $l"; done < <(grep '^OK ' "$OUT/.smoke.log" | grep -v 'JRE 21' | sed 's/^OK //')
  else bad "윈도우 zip 내용 망 끊고 실행 실패 — $(tail -3 "$OUT/.smoke.log" | tr '\n' ' ')"; fi
  rm -rf "$T"
else CHECKS+=("△ 망 끊고 실행 건너뜀(unshare 없음 또는 리눅스 묶음 안 만듦)"); fi

step "⑩ 지문·신청서"
(cd "$OUT" && shopt -s nullglob; sha256sum ./*.zip ./*.tar.gz jre/* server/*.zip LICENSES.csv | sed 's| \./| |') > "$OUT/SHA256SUMS.txt"
[ -n "$DIRTY" ] && CHECKS+=("△ 커밋 안 된 변경 포함(ALLOW_DIRTY=1)")
printf '%s\n' "SYS-MRI 반입본 $TAG (커밋 $COMMIT) 검증 결과" "${CHECKS[@]}" > "$OUT/검증결과.txt"
SIZES=$(cd "$OUT" && shopt -s nullglob && for f in ./*.zip ./*.tar.gz jre/* server/*.zip; do printf '| %s | %s | `%s` |\n' "${f#./}" "$(du -h "$f" | cut -f1)" "$(sha256sum "$f" | cut -c1-16)…"; done)
sed -e "s/@TAG@/$TAG/g" -e "s/@COMMIT@/$COMMIT/g" -e "s/@JRE@/$JRE_VERSION/g" -e "s/@DATE@/$(date +%F)/g" scripts/offline/APPLY.md \
  | awk -v sizes="$SIZES" '{ if ($0 == "@SIZES@") print sizes; else print }' > "$OUT/반입신청서.md"
if [ -n "${SPLIT:-}" ]; then
  step "⑪ 7z 분할 압축($SPLIT)"
  command -v 7z >/dev/null || { bad "7z 없음(apt install p7zip-full)"; exit 1; }
  mkdir -p "$OUT/7z"; V=()
  for n in "${NAMES[@]}"; do b=${n%.zip}; b=${b%.tar.gz}; (cd "$OUT/.stage" && 7z a -t7z -mx=9 "-v$SPLIT" "$OUT/7z/$b.7z" "$b" >/dev/null); V+=("$b"); done
  for f in "$OUT"/jre/*.zip "$OUT"/jre/*.tar.gz; do [ -f "$f" ] || continue; b=$(basename "${f%.zip}"); b=${b%.tar.gz}
    p=${b##*-$JF-}; (cd "$OUT/.stage/jre-$p" && 7z a -t7z -mx=9 "-v$SPLIT" "$OUT/7z/$b.7z" sysmri-jre >/dev/null); V+=("$b"); done
  for b in "${V[@]}"; do 7z t "$OUT/7z/$b.7z.001" >/dev/null && ok "7z $b: $(ls "$OUT/7z/$b".7z.* | wc -l)조각($(du -ch "$OUT/7z/$b".7z.* | tail -1 | cut -f1)) 풀기 시험 통과" || bad "7z $b 풀기 시험 실패"; done
  (cd "$OUT/7z" && sha256sum ./*.7z.* | sed 's| \./| |') > "$OUT/7z/SHA256SUMS-7z.txt"
  { echo "SYS-MRI 반입본 $TAG — 7z 분할 압축(조각 $SPLIT)"; echo
    echo "1) 같은 이름의 .7z.001 .7z.002 … 조각을 한 폴더에 모두 둡니다(이름 바꾸지 않기)."
    echo "2) 7-Zip 에서 .7z.001 만 골라 \"여기에 풀기\" 하면 나머지 조각을 이어서 풉니다."
    echo "   (7-Zip 이 없으면: 반입 PC 표준 압축 도구 중 7z 분할을 푸는 것 — 반디집·알집도 .7z.001 을 풉니다.)"
    echo "   명령줄: 7z x ${V[0]}.7z.001"
    if [ -n "$SUF" ]; then echo "3) 풀린 폴더의 start.cmd 를 두 번 누릅니다. JRE 가 폴더 안 jre\\ 에 들어 있어 Java 를 따로 깔 필요가 없습니다."
    else echo "3) 앱과 sysmri-jre 를 같은 부모 폴더에 풀고 앱 폴더의 start.cmd 를 두 번 누릅니다."; fi
    echo; echo "반입 전후 SHA256SUMS-7z.txt 로 조각마다 지문을 맞춰 보세요(PowerShell: Get-FileHash <파일> -Algorithm SHA256)."
  } | sed 's/$/\r/' > "$OUT/7z/풀기.txt"
fi
rm -rf "$OUT/.stage"
echo; cat "$OUT/검증결과.txt"; echo "→ $OUT"
grep -q '^✗' "$OUT/검증결과.txt" && exit 1 || exit 0
