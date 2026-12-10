# 게이트웨이(bank-core) Boot 3 업그레이드 시험 (D-054)

교살자로 한동안 남는 원본 백엔드(`benchmark/bank-core`: 거래코드 게이트웨이 `/tx.do`·MCI HTTP `/mci.do`·MCI TCP 수신 17001, Spring 4.3 XML 빈·
`tx:advice`·iBATIS 2·commons-dbcp)를 채널과 **같은 길**로 Spring Boot 3.4 에 올리고, 업그레이드 전후가 같은 요청에 같은 응답·같은 DB 변화를 내는지 본다.

```bash
./gradlew :agent:harnessClasspath :app:installDist
bash docs/verification/gateway-boot3/prepare.sh build/gateway-boot3
bash build/gateway-boot3/tools/compare.sh            # 요청마다 "같음/다름", 끝에 "판정 끝 — 같음 N · 다름 M"
# 보정 루프에 붙이기(D-052): channel-upgrade --module build/gateway-boot3/rewrite --out <폴더> --check "bash build/gateway-boot3/tools/check.sh"
```

| # | 단위 | 내용 |
| --- | --- | --- |
| 0 | 검증 묶음 | 벤치 iBATIS 설정엔 Spring 트랜잭션 연결이 없어 웹앱으로 안 뜬다 → compat-tx 의 `IbatisSpringTx` 후처리기를 사본에 넣는다(전·후 같게) |
| ① | OpenRewrite `UpgradeSpringBoot_3_4` | 파일 12개: `javax.annotation`·`javax.servlet` → jakarta, `@PostMapping`, `new Long` → `valueOf`, `@Serial`, web.xml 6.0 |
| ②③④ | `sysmri channel-upgrade`(D-049) 그대로 | 루트 컨텍스트 `classpath:spring/context-*.xml` + `dispatcher-servlet.xml` 을 `@ImportResource`, `*.do` 매핑, Boot pom. 시험만 H2 런타임(`test-h2.py`) |
| ⑤ | `compare.sh` | 전(원본 그대로 Tomcat 9)·후(Boot war)를 DB 두 벌(같은 스키마·시드)로 **차례로** 띄운다 — 원본 XML 에 박힌 TCP 포트를 안 바꾼다 |

판정 요청: HTTP 입구는 그래프에서(`channel-requests`, D-053: `POST /tx.do`·`GET /mci.do`·없는 경로), 거래·인터페이스 사례도 그래프의 거래 표에서
(`sysmri gateway-cases`, D-055 — 2026-11-27 손 목록 `cases.txt` 20줄을 대신함): 거래마다 특성 케이스와 같은 입력(시드 값·키 하나씩 바꾸기·`db/cases/<코드>.tsv`
업무 케이스), TCP 는 요청 레이아웃대로, 없는 코드·머리 없음·짧은 전문·끝에 거래마다 재조회. DB 두 벌엔 거래 추가 시드(`db/cases/*.seed.sql`)도 넣고,
`compare.sh` 는 판정마다 `db-seed` 로 되돌린다(다시 돌려도 같은 출발점). 외부 WAS 판정은 `AFTER_WAS=<TOMCAT_HOME>`(D-056, `war-tomcat10.md`).
`/tx.do` 응답은 원본 VO 공유 jar 로 Java 직렬화를 타입째 찍는다. 4xx·5xx 는 상태만, 시드 SYSDATE·개설 시각은 가린다.

## 결과 (2026-11-27)

**24/24 같음**(입구 3 · `/tx.do` 거래 11 · `/mci.do` 4 · TCP 5 · 끝난 DB). `channel-upgrade --check "bash tools/check.sh"` 도 틀 그대로 통과.

**발견(고친 것):** 첫 판은 Boot 빌드가 실패했다 — `channel-upgrade` 가 Spring 의존성을 모두 "Boot 가 관리"로 빼서 `spring-jdbc`(`DataSourceTransactionManager`)·
`spring-aspects`(`aop:config`)가 사라짐. starter-web 밖 Spring 모듈은 판 없이 남기게 고쳤다. 루트 XML 와일드카드는 "못 찾았다" 알림이 나던 것을 풀게
고쳤고, 검증용 `sysmri.verify` 패키지가 섞여 실행 클래스가 `app.boot` 로 가던 것을 `com.bank.boot` 로.

**2026-11-27 (D-055):** 거래 사례를 거래 표에서 — 거래 5개·사례 115개(손 20) → **119/119 같음**(입구 3 · 사례 115 · DB).

**아직:** 운영 Oracle·dbcp 풀 값.
