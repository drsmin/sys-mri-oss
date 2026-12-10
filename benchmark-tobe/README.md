# 가상 TO-BE 벤치마크 (D-096·D-097)

`benchmark/bank-core`(AS-IS: Spring 4 XML 빈 + iBATIS 2, 거래코드 게이트웨이)의 거래 둘을 **사람이 손으로 옮긴** TO-BE 예시다.
AS-IS 기준 TO-BE 검증(`asis-record` → `tobe-tests` / `tobe-replay` / `asis-openapi`)을 시험한다. 실제 은행·사내 코드와 무관하다.

| 폴더 | 내용 |
| --- | --- |
| `deposit-tobe/` | Java 21 · Spring Boot 3.4 · JdbcClient. AS-IS 와 패키지(`com.acme.deposit`)·클래스·필드(`acctNo`→`accountNumber`)·값(상태 `01`→`ACTIVE`, 개설일 `CHAR(8)`→`LocalDate`)·오류 코드(`E1003`→`INSUFFICIENT_BALANCE`)·진입점(거래코드 → `GET /api/v1/accounts`·`POST /api/v1/transfers`)이 다르다 |
| `deposit-tobe/sysmri/` | 사람이 채운 매핑 파일 `<거래코드>.mapping.properties` |
| `deposit-tobe-drift/` | 위에 덮어쓰는 변형 — 옮기며 흔히 내는 실수 넷을 일부러 넣었다(README) |
| `inquiry-tobe/` | REST(D-097): `benchmark-rest/inquiry-api`(Boot 2 + MyBatis 3) API 넷을 Boot 3·JdbcClient 로 옮겼다. 문의 API 는 URL(`POST /inquiry/list`→`GET /api/v2/inquiries`)·봉투(`rtnCd·rtnData`→`code·data`)·HTTP 상태(업무 오류 200→404·409·400)·필드(`inqNo`→`inquiryNo`, 등록일 `CHAR(8)`→`LocalDate`)가 다르고, 지점 API 는 URL·봉투를 그대로 둬 본문 전체로 비교한다 |
| `inquiry-tobe/sysmri/` | 사람이 채운 매핑 `<API 이름>.mapping.properties` |
| `inquiry-tobe-drift/` | REST 변형 — 실수 넷(README) |

전 과정: `bash docs/verification/tobe-tests.sh` (설명 `docs/verification/tobe-tests.md`).
