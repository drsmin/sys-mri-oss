# 남는 채널 Boot 3 업그레이드 시험 (D-047)

교살자로 한동안 남는 채널(`benchmark/bank-channel`: Spring 4.3 XML 빈·web.xml·JSP·JSTL·MCI HTTP/TCP)을 Spring Boot 3.4 로 올리고,
**업그레이드 전후가 같은 요청에 같은 응답을 내는지** 본다. 벤치 원본은 건드리지 않는다(사본).

```bash
./gradlew :agent:harnessClasspath                       # 원본 채널 클래스패스(channel.cp)
bash docs/verification/channel-boot3/prepare.sh build/channel-boot3
bash build/channel-boot3/tools/compare.sh               # 요청마다 "같음/다름"
```

판정 요청 목록은 2026-11-27 부터 손 목록이 아니라 **분석 그래프에서** 뽑는다(D-053): prepare.sh 가 원본 사본을 분석해
`sysmri channel-requests --src <사본> --values request-values.properties --out tools/requests.tsv` — 핸들러 경로·메서드(화면 폼·Ajax)·파라미터,
웹 루트 공개 화면, 화면이 읽는 정적 자원, 없는 경로 하나. 값 표는 벤치 시드의 고객·계좌. `WEB-INF` 화면(뷰로만 닿음)은 TSV 머리 `#` 알림.

## 단위

| # | 단위 | 누가 | 내용 |
| --- | --- | --- | --- |
| ① | 기계 변환 | OpenRewrite `UpgradeSpringBoot_3_4`(rewrite-spring 6.37.1, plugin 6.46.1) | Spring 4.3 → 6.2.19, `javax.annotation`·`javax.servlet` → `jakarta.*`, web.xml 6.0, Java 17, `@RequestMapping(method=POST)` → `@PostMapping`, `Math.random` → `ThreadLocalRandom` — 파일 6개 |
| ② | 빌드 | `sysmri channel-upgrade`(D-049, 처음엔 손) | Boot parent 3.4.5·war·Java 21·starter-web·`tomcat-embed-jasper`·JSTL 3(jakarta API + glassfish 구현). ①이 남긴 것: servlet-api `compile`, Jackson 2.6.7, JSTL 1.2(javax) — Boot 관리 버전으로 바꿈 |
| ③ | 진입 | `channel-upgrade` 실행 클래스 | web.xml 지움 → 원본 `dispatcher-servlet.xml` 을 `@ImportResource`(빈 구성 그대로), `WebMvcAutoConfiguration` 끔(XML `mvc:annotation-driven` 과 빈 이름 충돌), DispatcherServlet `*.do` 매핑 그대로, `register-default-servlet=true`(원본 `/js` 는 컨테이너 기본 서블릿 몫), JNDI `jdbc/channelDS`(지점 안내 JSP 스크립틀릿) 는 내장 Tomcat naming + Hikari JNDI 팩토리 |
| ④ | 응답 보정 | `channel-upgrade` XML 보정 | Spring 5.2+ 는 `application/json` 에 charset 을 안 붙인다 → XML 변환기에 `application/json;charset=UTF-8` |
| ⑤ | 판정 | `compare.sh` | 전: 원본 그대로(release 8, 벤치 pom 의존성) web.xml 째 내장 Tomcat 9 / 후: Boot war. 같은 흉내 백엔드(`StubBackend.java`: 거래 게이트웨이 `/tx.do`·MCI 허브·MCI TCP 전문)에 붙여 상태·Content-Type·본문(jsessionid 뗌)과 백엔드가 받은 요청을 견준다. 4xx·5xx 는 상태만(오류 페이지 문구는 컨테이너 몫) |

①은 그대로 쓸 만하다(손으로 하면 놓치기 쉬운 import·web.xml 이름공간). Boot 로 바꾸는 ②③과 행동 차이 ④는 레시피에 없다 — 처음엔 손으로 쓰고,
2026-11-27 부터 `sysmri channel-upgrade --module <① 뒤 사본> --out <폴더>`(D-049)가 web.xml·pom·XML 에서 만든다(JNDI 값은 `jndi.channelDS.url`).
생성물로 다시 돌려도 7요청 모두 같음. 옮기지 못한 web.xml 항목·남은 javax 는 출력 폴더 `SYSMRI-UPGRADE.md`.
XML 스키마 위치(`spring-beans-4.3.xsd` 등)는 Spring 6 이 그대로 읽어 손대지 않았다.

## 결과 (2026-11-27)

| 요청(그래프에서 뽑은 이름) | 거치는 것 | 결과 |
| --- | --- | --- |
| `account-balance` POST `/account/balance.do` | TxClient(AC0103) → JSP | 같음 200 |
| `account-list` GET `/account/list.do?custNo=…` | 컨트롤러 → TxClient(AC0101) → JSP·JSTL `c:out`·`fmt:formatNumber`·`c:url` | 같음 200 |
| `transfer-histForm` GET | JSP(jQuery 화면) | 같음 200 |
| `transfer-histList.json` POST | (원본도 `*.do` 밖이라 404) | 같음 404 |
| `xsvc-account-open` POST | MCI TCP 고정길이 전문(EUC-KR) → JSON | 같음 200 (④ 없으면 Content-Type 다름) |
| `screens-TR-TR0201.xml`·`xscreens-ACC-ACC0102.xml` GET | 공개 화면 정의(기본 서블릿) — 손 목록엔 없던 것 | 같음 200 |
| `js-bank-common.js`·`xscreens-lib-xcommon.js` GET | 화면이 읽는 정적 자원(③의 기본 서블릿 없으면 404) — 뒤의 것은 손 목록에 없던 것 | 같음 200 |
| `js-jquery-1.8.3.min.js` GET | 화면이 읽지만 벤치엔 파일이 없다 | 같음 404 |
| `not-found` GET `/sysmri-not-found.do` | 없는 경로 | 같음 404 |

**발견:** 이체 내역 화면의 Ajax 주소 `/transfer/histList.json` 은 DispatcherServlet 매핑(`*.do`) 밖이라 **원본에서도 404** 다. 업그레이드는
행동을 그대로 두므로 고치지 않았다 — 고치려면 매핑을 넓히는 별도 변경(벤치 정답셋에도 영향).

**아직:** ~~판정에서 다를 때 고치는 루프~~(아래 D-052), 실제 모델로 보정 한 바퀴, ~~화면 요청 목록을 그래프에서~~(D-053), ~~URL 로 닿지 않는 WEB-INF 화면 확인~~(D-055: 뷰 리졸버로
`accountList`·`balance`·`transferHistList` 는 그리는 요청에 이어지고 `compare.sh` 끝에 "덮은 화면" 으로 찍힌다. `branch/branchList.jsp`·`main/mainWidget.jsp` 는
어떤 핸들러도 뷰로 고르지 않는다고 알림 — 직접 닿지 않는 화면), ~~외부 WAS(war 배포) 판~~(D-056, `war-tomcat10.md`), ~~게이트웨이 쪽 업그레이드~~(D-054, `gateway-boot3.md`).

## 판정이 다를 때 고치는 루프 (2026-11-27, D-052)

```bash
bash docs/verification/channel-boot3/prepare.sh build/channel-boot3-conv converters   # 원본 XML 이 Jackson 변환기를 직접 고른 변형(전·후 모두)
bash docs/verification/channel-boot3/repair.sh build/channel-boot3-conv               # channel-upgrade --check "bash tools/check.sh" --generated repair/
```

`check.sh` 는 출력 폴더를 다시 `mvn package` 하고 `compare.sh`(BOOT_DIR=출력 폴더)를 돌린다. 생성기는 거래 현대화와 같은 SPI 라 `--llm anthropic` 이면
같은 차이를 브리프·피드백으로 받는다(키 있는 환경에서 아직 안 돌림). 녹화 `repair/` 는 사람이 판정 차이만 보고 쓴 보정 두 판이다.

| 판정 | 덮어 쓴 파일 | 결과 |
| --- | --- | --- |
| 틀 그대로 | — | 10 같음 · **다름 xsvc-account-open**: `application/json;charset=utf-8` ↔ `application/json` (변환기를 직접 고른 XML 이라 D-049 보정이 안 들어감 — 틀이 알림만 남김) |
| 시도 1 | `application.properties` 에 `server.servlet.encoding.force=true` | 개설은 같아짐 · **다름 넷**(화면 XML 둘·JS 둘): `text/javascript` ↔ `text/javascript;charset=utf-8` 등 — 모든 응답에 charset 강제 |
| 시도 2 | 1차 되돌림 + XML Jackson 변환기 `supportedMediaTypes` | **11/11 같음** → 종료 코드 0, `sysmri-repair/report.md` |

시도 1 의 오답은 그럴듯한 보정이 다른 요청을 깨는 경우로, 판정이 요청 전부를 다시 보니 잡혔다(손 목록 7요청일 땐 깨진 것이 JS 하나, 그래프 목록 11요청에선 넷 — D-053)(피드백에 "같음(깨뜨리지 않는다)" 목록을 함께 준다).
