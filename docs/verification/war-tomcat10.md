# 외부 WAS(Tomcat 10.1) war 판 검증 (D-056)

업그레이드한 채널·게이트웨이(`channel-upgrade`, D-049·054)와 모은 새 백엔드(`assemble`, D-043)를 **같은 war 하나**로 `java -jar`(내장 Tomcat)와
외부 WAS(Apache Tomcat 10.1, Servlet 6 = Boot 3.4 짝) 둘 다에 올려, 기존 전후 판정이 WAS 에서도 같은지 본다.

```bash
./gradlew :agent:harnessClasspath :app:installDist
TH=$(bash docs/verification/war-tomcat10/tomcat.sh fetch build/tomcat)          # Maven Central 의 Tomcat 10.1.34
bash docs/verification/channel-boot3/prepare.sh build/channel-boot3 && AFTER_WAS=$TH bash build/channel-boot3/tools/compare.sh
bash docs/verification/gateway-boot3/prepare.sh build/gateway-boot3 && AFTER_WAS=$TH bash build/gateway-boot3/tools/compare.sh
bash docs/verification/compat-tx/prepare.sh build/compat-tx && AFTER_WAS=$TH bash build/compat-tx/tools/compare.sh
```

`tomcat.sh run` 은 판정마다 CATALINA_BASE 를 새로 만들어(HTTP 포트만 바꾸고 종료 포트 끔) war 를 `ROOT` 로 올린다 — 원본 화면 경로가 `/` 기준이다.
JVM 시스템 속성은 `CATALINA_OPTS`(catalina.sh 가 eval 하므로 `;` 든 값은 따옴표), 시험 DB 드라이버(H2)는 `EXTRA_LIB` 로 WAS 공통 lib 에.

| 프로젝트 | war 에 든 것 | WAS 에서 따로 준 것 |
| --- | --- | --- |
| 채널 Boot(`channel-upgrade`) | starter-tomcat·Jasper provided(`WEB-INF/lib-provided`), JSTL 3, `META-INF/context.xml` JNDI `jdbc/channelDS`(Hikari 팩토리, `${jndi.channelDS.url}`) | `-Djndi.channelDS.url`·백엔드 주소, H2(자원이 실제로 만들어지는지) |
| 게이트웨이 Boot(같은 명령) | 같은 pom 규칙, 원본 XML 빈·iBATIS | `-Djdbc.*`(원본 자리표시자) |
| 새 백엔드(`assemble`, `mvn -Pwar package`) | `ServletInitializer`(실행 클래스와 따로), starter-tomcat provided | `-Dspring.profiles.active=prod`·`SYSMRI_DB_*`·호환 입구 설정, H2 |

## 결과 (2026-11-27)

| 판정 | java -jar | Tomcat 10.1 |
| --- | --- | --- |
| 채널 전후(D-047·053) | 11/11 같음 | **11/11 같음**, JNDI 자원 생성(HikariPool 시작) |
| 게이트웨이 전후(D-054·055) | 119/119 같음 | **119/119 같음**(셋째 판 — 아래 ②④) |
| 옛 채널 → 새 백엔드 호환 입구(D-048·050) | 30/30 같음 | **30/30 같음**(`ServletInitializer` 로 시작, MCI TCP 수신 17005 도 WAS 안에서) |

**발견(고친 것):** ① 첫 WAS 채널 판정은 응답은 같았지만 `context.xml` 자원이 "드라이버 없음"으로 안 만들어졌다 — 판정이 응답만 봐서 놓칠 뻔 → 시험 드라이버를 WAS lib 에
두고, 자원을 못 만들면 `다름 was-jndi` 로 찍게 했다. ② 게이트웨이 WAS 판정 첫 판은 0/119 — `CATALINA_OPTS` 의 H2 URL `;` 를 catalina.sh 가 eval 하며 끊었다 → 따옴표.
③ 게이트웨이 `compare.sh` 를 두 번 돌리면 첫 판 쓰기가 남은 DB 에서 시작했다 → prepare 가 `db-seed` 를 두고 판정마다 되돌린다.
④ 따옴표를 고친 둘째 판은 107/119 — 원본이 처리 못 한 예외(500: `/mci.do` GET, 숫자 아닌 금액, 101자 메모 롤백, 내역 빈 계좌·날짜 형식)가 WAS 에선 **404**.
Boot 의 `ErrorPageFilter`(war 배포 때만 켜짐)가 `/error` 로 넘기는데 DispatcherServlet 이 원본 매핑(`*.do`)만 받는다 → `channel-upgrade` 실행 클래스가
`setRegisterErrorPageFilter(false)` — 원본처럼 컨테이너가 500 을 낸다. 내장 Tomcat 판정만으로는 안 보이던 차이다.

**아직:** JEUS·WebLogic(전용 배치 서술자·클래스로더 순서), 운영 Oracle 드라이버를 WAS 공통 lib 로 둘지 war 로 둘지(`-Poracle` 은 war 에 넣는다).
