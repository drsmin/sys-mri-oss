#!/usr/bin/env bash
# Maven Central 429 가 나면 재시도하지 말고 이것부터: Gradle·Maven 이 미러를 Central 앞에서 보게 한다.
# 사용: bash scripts/env/use-maven-mirror.sh   (미러 바꾸기: SYSMRI_MAVEN_MIRROR=https://.../maven2/)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
mirror="${SYSMRI_MAVEN_MIRROR:-https://maven-central.storage-download.googleapis.com/maven2/}"
mkdir -p "$HOME/.gradle/init.d"
cp "$here/maven-mirror.init.gradle.kts" "$HOME/.gradle/init.d/sysmri-maven-mirror.init.gradle.kts"
m2="$HOME/.m2/settings.xml"
if [ ! -f "$m2" ]; then
  mkdir -p "$HOME/.m2"
  cat > "$m2" <<XML
<settings><mirrors><mirror><id>central-mirror</id><mirrorOf>central</mirrorOf><url>$mirror</url></mirror></mirrors></settings>
XML
  echo "Maven: $m2 에 미러 추가"
else
  echo "Maven: $m2 이 이미 있어 건드리지 않음(필요하면 <mirrorOf>central</mirrorOf> 미러를 직접 추가)"
fi
echo "Gradle: ~/.gradle/init.d/sysmri-maven-mirror.init.gradle.kts 설치 → $mirror"
