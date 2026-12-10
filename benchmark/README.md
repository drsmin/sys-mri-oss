# 벤치마크: 가상 레거시 은행 앱

SYS-MRI 의 정확도(NFR-20, AC-1~3)를 재는 **분석 입력**이다. 실제 은행·사내 코드와 무관한 가상 앱이고,
빌드·실행은 목표가 아니다(SYS-MRI 의 Gradle 빌드에 들어가지 않는다). 소스는 **Java 1.6 문법**(NFR-08)으로
쓰고 `BenchmarkFixtureTest` 가 금지 문법을 막는다.

## 구조 — 채널과 백엔드가 나뉜 금융권 전형 (2026-11-26 사용자)

| 계층 | 디렉터리 | 기술 | 하는 일 |
| --- | --- | --- | --- |
| 채널 | `bank-channel/` | JSP(+jQuery Ajax) + Spring MVC 컨트롤러, 가상 RIA 화면 XML, 가상 XML 화면 B형 | 화면. 업무 로직 없이 거래코드·MCI 로 백엔드 호출 |
| 백엔드 | `bank-core/` | Spring 4 XML 빈, iBATIS SqlMap, Oracle | 거래 게이트웨이(`/tx.do`)·MCI 어댑터(`/mci.do`) → 서비스 → DAO → SQL |

채널 → 백엔드 연결은 두 가지다. ① **거래코드**(`bank-core/.../tx/tx-mapping.xml`: 코드 → 빈 이름 + 메서드)
② **MCI 인터페이스 ID**(`bank-core/.../mci/mci-interface.xml`): HTTP 허브(`/mci.do`) 또는 **TCP 고정길이 전문**
(길이부 8 + 공통 헤더 50 + 개별부, 레이아웃 `mci/layout/*.xml`). 둘 다 리플렉션으로
부르므로 정적 호출이 없다. 분석기는 채널 쪽 호출 지점의 거래코드를 풀어
백엔드 서비스 메서드에 `ROUTES_TO` 로 이어야 한다.

## 화면 (1주차) — 현장 비중(2026-11-26 사용자): JSP+jQuery 최다, 그 밖에 RIA 제품·React·모바일 네이티브

| 화면 | 기술 | 흐름 | 거래코드 |
| --- | --- | --- | --- |
| 계좌 조회 `accountList.jsp` | JSP | JSP → 채널 `AccountController#list` → `TxClient` → AC0101 | AC0101 |
| 계좌 이체 `screens/TR/TR0201.xml` | 가상 RIA XML(스크립트 내장) | 화면 스크립트 `fn_tx(...)` → 백엔드 직접 | AC0101, TR0201 |
| 이체 내역 `transferHistList.jsp` | JSP + jQuery `$.ajax` | Ajax → 채널 `TransferHistController#histList`(JSON) → `MciClient` → MCI | BNKTRH0301 |
| 잔액 조회 `balance.jsp` **(비정형)** | JSP | JSP → 채널 `AccountController#balance` → AC0103 → **DAO 직행**(서비스 없음) | AC0103 |
| 지점 안내 `branchList.jsp` **(비정형)** | JSP 스크립틀릿 | JSP 가 JNDI DataSource 로 **직접 JDBC** | — |
| 내 계좌 위젯 `mainWidget.jsp` **(비정형)** | JSP + jQuery | 브라우저가 백엔드 `/tx.do` 를 **직접** 호출(채널 우회) | AC0101 |
| 계좌 개설 `xscreens/ACC/ACC0102.xml` | 가상 XML 화면 B형(현장 XML 화면 제품형) | submission(HTTP) → 채널 `AccountOpenController#open` → 고정길이 전문 → MCI TCP | BNKACC0102 |

가상 RIA·XML B형은 특정 상용 제품 형식이 아니라 이 벤치마크용으로 만든 것이다(데이터셋 + 컴포넌트·서브미션 + 스크립트).

## 일부러 넣은 분석 난관 (정답셋이 기대하는 처리)

1. 거래코드가 **상수**로 온다(`TxCodes.ACCOUNT_LIST`, 컨트롤러 필드 `IF_TRANSFER_HIST`) — 값을 풀어야 백엔드와 이어진다
2. RIA 화면은 Java 를 거치지 않고 **스크립트 문자열 인자**로 거래코드를 넘긴다
3. 게이트웨이의 리플렉션 호출 — 정답셋은 게이트웨이를 건너뛴다(`expected/not-edges.tsv`)
4. SQL ID 는 공통 `BaseDao` 가 아니라 하위 DAO 의 **문자열 리터럴**에 있다(`"account.selectAccountList"`)
5. 서비스·DAO 는 어노테이션이 아니라 **XML setter 주입**, 트랜잭션은 `tx:advice`
6. SqlMap 의 `<include refid>` 조각, `<isNotEmpty>` 동적 조건, `FOR UPDATE`
7. 시퀀스·`DUAL` 은 테이블이 아니다
8. 제네릭 없는 컬렉션, enum 대신 상수 인터페이스(`AccountStatus`)
9. 업무 간 결합: 이체 서비스가 계좌 DAO 를 직접 쓴다
10. Ajax URL 이 JSP EL(`${ctx}`)과 섞인 스크립트 문자열 안에 있다
11. 이체 내역 화면은 TB_ACCOUNT 와 무관 — `impact_of(TB_ACCOUNT)` 에 나오면 오탐(`expected/not-impact.tsv`)
12. 고정길이 전문: 인터페이스 ID 는 전문 헤더 앞 10바이트, 백엔드 수신은 TCP 소켓 리스너(Spring `init-method`) — 정적 호출 없음
13. 채널은 전문 길이를 코드에 박고, 백엔드는 레이아웃 XML 로 자른다(같은 전문의 두 정의)

14. 비정형 거래 3개(위 표) — 패턴 분류(AC-12)에서 모두 검토 대기열에 떠야 한다(`expected/patterns.tsv`)
15. JSP 스크립틀릿 안 SQL 문자열 — QUERY 노드로 만들어야 TB_BRANCH 까지 이어진다
16. 인터페이스 주입(D-018): 이체 서비스의 `FeePolicy` 는 XML ref 로 `StandardFeePolicy`(TB_FEE_RULE)가 들어간다. 같은
    인터페이스의 `VipFeePolicy`(TB_VIP_GRADE)는 빈만 있고 주입되지 않았다 — 구현을 모두 이으면 TB_VIP_GRADE → TR0201 오탐
17. 설정값 주입: `NoticeSender` 는 ref 가 `${notice.sender}`(실행 환경 값)라 소스만으로 못 고른다 — SMS·푸시 둘 다 후보(신뢰도 low)
18. 같은 전문의 두 정의(13번)를 그래프로: 채널 `AccountOpenController#open` 의 박힌 길이 10·50·15 와 백엔드
    `openAccount` 의 Map 키가 레이아웃 `ACC0102.xml` 에 DEPENDS_ON — 레이아웃을 바꾸면 함께 고칠 코드.
    응답 개별부는 표의 `rspLayout`(`ACC0102R.xml`, 계좌번호 14·개설일시 14) — 수신부는 반환 Map 을 그 레이아웃으로 조립하고(Map 이 아니면
    문자열 그대로) 채널이 같은 모양으로 읽는다. 개설일시는 서버 시각 문자열(D-032: 에이전트가 형식을 남겨 가린다).
    채널 `parseResponse` 의 `substring` 위치(헤더 50 뒤 0-14·14-끝)와 `openAccount` 의 반환 Map 키도 `ACC0102R.xml` 에 DEPENDS_ON(D-033)

## 기술 스택 근거 (AC-13)

빌드 파일(`pom.xml`: Java 1.6·Spring 4.3·iBATIS 2.3·ojdbc6·DBCP·Jackson·JSTL), DB 설정
(`bank-core/.../config/jdbc.properties`: Oracle), 연동 설정(`bank-channel/.../config/channel.properties`:
거래 게이트웨이·MCI HTTP·MCI TCP), `web.xml`(Servlet 2.5), JSP 의 jQuery 1.8.3. 정답은 `expected/stack.tsv`.

정답셋: [`expected/README.md`](expected/README.md).

## 현대화 에이전트 검증 데이터 (D-026)

`bank-core/db/seed.sql` — 가상 고객 4명·계좌 6개. 에이전트가 원본과 새 코드에 똑같이 넣고(H2 Oracle 모드, 케이스마다 새 DB) 특성 케이스
입력값을 여기서 고른다. 거래가 가르는 경우(해지 09·휴면 02 섞임, 계좌 없는 고객, 해지 계좌만 있는 고객, 계좌명 NULL)를 담았다.
수수료 구간 3개(TB_FEE_RULE)도 넣었다 — 이체 수수료가 구간 경계에서 바뀐다.

`bank-core/db/cases/TR0201.tsv` — 이체 업무 케이스(D-028): 같은 계좌, 잔액 경계(수수료 포함 딱 맞음·1원 모자람), 수수료 구간 경계, 입금 계좌
해지, 메모 100자·101자(잔액을 바꾼 뒤 내역 저장이 실패해 원본이 전부 되돌리는 케이스). 기대 결과는 원본을 돌려 얻는다.
