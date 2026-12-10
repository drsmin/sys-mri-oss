# SYS-MRI 서버 올리기 — 앱 / 의존 jar 나눈 묶음 (2단계)

PC 시험용 반입본은 JRE·jar·데이터를 한 덩어리로 담았습니다. 서버에 오래 둘 때는 둘로 나눕니다.

| 묶음 | 내용 | 얼마나 자주 |
| --- | --- | --- |
| `sysmri-deps-<지문>.zip` | 외부 라이브러리 jar(Spring Boot·Tomcat·SQLite·PDFBox 등)와 `DEPS-SHA256.txt` | 라이브러리 판이 바뀔 때만 |
| `sysmri-app-<태그>.zip` | SYS-MRI 자체 jar(작음)·실행기·CVE 번들·BOM 표·글꼴 | 기능·데이터가 바뀔 때마다 |

`<지문>` 은 의존 jar 목록·지문(`DEPS-SHA256.txt`)의 해시 앞 12자입니다. 앱 묶음 안 `DEPS-KEY.txt` 와 같으면
**의존 jar 묶음은 다시 반입하지 않아도 됩니다** — 업데이트 반입은 앱 묶음만(수 MB).

## 설치 (리눅스 서버, JDK/JRE 21 필요 — 사내 표준 JDK 를 씁니다)

```
mkdir -p /opt/sysmri && cd /opt/sysmri
unzip sysmri-deps-<지문>.zip          # → lib/ (외부 jar)
unzip -o sysmri-app-<태그>.zip         # → lib/ (자체 jar)·sysmri.sh·data/·fonts/
(cd lib && sha256sum -c --quiet ../DEPS-SHA256.txt) && echo 의존 jar 지문 일치
JAVA_HOME=/usr/lib/jvm/java-21 ./sysmri.sh server --db /data/sysmri/내앱.db --host 0.0.0.0 --users /etc/sysmri/users.txt
```

업데이트: `lib/` 에서 자체 jar(`app-* core-* mcp-* web-* agent-* lang-* store-sqlite-* report-pdf-* llm-*`)를 지우고
새 앱 묶음을 풉니다. `DEPS-KEY.txt` 가 바뀌었으면 `lib/` 를 비우고 의존 jar 묶음부터 다시 풉니다.

## 서비스로 (systemd 예)

```
[Service]
User=sysmri
Environment=JAVA_HOME=/usr/lib/jvm/java-21 JAVA_OPTS=-Xmx4g SYSMRI_MCP_TOKEN=<토큰>
ExecStart=/opt/sysmri/sysmri.sh server --systems /etc/sysmri/systems.txt --host 0.0.0.0 --users /etc/sysmri/users.txt --cache 4
Restart=on-failure
```

## 사내 Maven 저장소(Nexus 등)에 올리려면

의존 jar 는 Maven Central 의 원본 그대로라(`DEPS-SHA256.txt` 로 대조 가능) 사내 저장소 프록시에 이미 있을 수 있습니다.
소스에서 직접 빌드하려면 Gradle 플러그인·Node 까지 필요해 범위가 더 큽니다 — 그때는 별도 반입(빌드용 저장소 묶음)을 만듭니다.
