# AS-IS 기준 TO-BE 검증 (D-096)

사람(또는 SI)이 짠 TO-BE 프로그램을 **AS-IS 를 실제로 돌린 결과**로 검수한다. LLM 은 쓰지 않는다 — 기대값을 사람이나 모델이 쓰면 그 자체가 검수 대상이 된다.

```
AS-IS 원본 ──asis-record──▶ record.json (케이스·기대값·스키마+시드)  +  mapping.properties (초안 → 사람이 채움)
                                   │
          ┌────────────────────────┼─────────────────────────┐
     tobe-tests (방식 1)      tobe-replay (방식 2)        asis-openapi
  TO-BE 프로젝트에 JUnit     실행 중인 TO-BE 서버에      기록 케이스를 예시로 단
  @SpringBootTest 생성·실행  dummy 거래를 HTTP 로        OpenAPI + 스웨거 화면
```

## 1. AS-IS 기록

```bash
./gradlew :agent:harnessClasspath :app:installDist
sysmri asis-record ria:/screens/TR/TR0201.xml --tx TR0201 --legacy-prop notice.sender=smsNoticeSender \
  --src benchmark --out rec/TR0201 --legacy-cp @agent/build/harness/legacy.cp
```

원본을 원본 라이브러리로 그대로 컴파일·실행한다(현대화 에이전트와 같은 하네스, H2). 케이스는 시드 값·경계·빈 값·없는 값 + 업무 케이스(`cases/<거래>.tsv`).
`record.json` 은 고치지 않는다. `mapping.properties` 는 처음 한 번 초안으로 쓰고(입력 키·출력 필드·오류 코드·외부 연동·테이블 목록), 다시 기록해도 덮지 않는다.

## 2. 매핑 한 장

| 키 | 뜻 |
| --- | --- |
| `tobe.app` | Spring Boot 애플리케이션 클래스(테스트가 띄운다) |
| `tobe.call = FQCN#메서드` | 방식 1-a: 서비스 빈 메서드를 바로 부른다. 매개변수: Map=입력 그대로, 단순 타입=이름으로, record·POJO=입력 전체 바인딩 |
| `tobe.http = POST /api/…/{var}` | 방식 1-b(MockMvc)·방식 2(리플레이). GET·DELETE 는 쿼리, 나머지 JSON 본문(`tobe.http.body` 로 바꾼다) |
| `in.<AS-IS> = <TO-BE>` · `out.<AS-IS> = <TO-BE>` | 이름 대응(`in.x = -` 은 안 보냄) |
| `out.data`·`out.error`·`out.message` | HTTP 본문 자리(점 경로) |
| `err.<AS-IS> = <TO-BE>[, …]` | 오류 코드. 코드 없는 예외 = `SYSTEM_ERROR`. 매핑에 없는 TO-BE 코드는 그대로 보여 차이가 된다 |
| `value.<필드>.<AS-IS 값> = <TO-BE 값>` · `date.<필드> = yyyyMMdd` | 코드값 → enum, CHAR(8) → LocalDate |
| `ext.<포트.메서드> = <FQCN>#<메서드>` | 외부 연동(알림 등). JUnit 이 기록용 `@Primary` 빈으로 바꿔 호출을 비교 |
| `db.tables` · `ignore` | 거래 뒤 차이를 볼 테이블 · 비교에서 뺄 경로(`errMsg`, `data[].x`, `db.TB_X`) |

예: `benchmark-tobe/deposit-tobe/sysmri/TR0201.mapping.properties`.

## 3. 방식 1 — JUnit 생성

```bash
sysmri tobe-tests --record rec/AC0101,rec/TR0201 --mappings <매핑 폴더> --project <TO-BE 프로젝트> \
  --tobe-cp "<TO-BE target/classes>:$(cat agent/build/harness/tobe-test.cp)" \
  [--run --junit-cp @agent/build/harness/junit.cp --out run/]
```

거래마다 `<Key>AsIsTest`(빈 메서드)·`<Key>AsIsHttpTest`(MockMvc). 케이스 하나 = `@Test` 하나, 그 안에 AS-IS 입력과 AS-IS 응답이 텍스트 블록으로 보인다.
호출 모양은 `call(…)` 한 곳, 대응은 `src/test/resources/asis/<key>/mapping.properties`. 은행 검수자가 그대로 읽는다. 사람 손으로는 TO-BE 에서 `mvn test`
(결과 줄을 남기려면 `-Dsysmri.asis.results=<파일>`). `--run` 은 같은 것을 돌려 `report.md`(거래·방식별 케이스·통과·차이, 차이 자리 `경로: AS-IS → TO-BE`).

## 4. 방식 2 — 실행 중인 서버에 리플레이

```bash
sysmri tobe-replay --record rec/AC0101,rec/TR0201 --mappings <매핑 폴더> --base-url http://localhost:8080 --out replay/ \
  [--db-url "jdbc:h2:file:/x/tobe;AUTO_SERVER=TRUE;MODE=Oracle" --db-cp <h2.jar>]
```

블랙박스: 서버 코드를 몰라도 된다. 검증 DB 를 주면 케이스마다 비우고 AS-IS 스키마·시드를 넣어 테이블 차이까지 본다. **운영 DB 를 쓰는 서버에 쓰기 거래를 날리지 않는다**
— 검증 DB 를 안 주면 응답만 본다. 외부 연동 호출은 서버 밖에서 못 본다.

## 5. 스웨거 없는 AS-IS 의 명세

`sysmri asis-openapi --record … --mappings … --server http://localhost:8080 --out api/` → `openapi.json` + `swagger.html`.
TO-BE 경로마다 요청 예시(기록 케이스를 TO-BE 이름으로)와 응답 예시(AS-IS 가 낸 값)를 단다. 폴더를 `python3 -m http.server` 로 띄우고 예시를 골라 Try it out.
폐쇄망이면 `swagger-ui-dist` 의 `swagger-ui.css`·`swagger-ui-bundle.js` 를 같은 폴더에 두고 `swagger.html` 의 주소를 바꾼다. 매핑이 없는 거래는 `/asis/<거래코드>` 아래 문서만.

## 6. 벤치 결과 (2026-11-30, `docs/verification/tobe-tests.sh`)

| TO-BE | JUnit (빈 메서드 + MockMvc) | 리플레이 |
| --- | --- | --- |
| `deposit-tobe` (정상) | 94 / 94 통과 | 47 / 47 통과 |
| `deposit-tobe-drift` (차이 4) | 58 통과 · 36 차이 | 43 통과 · 4 차이 |

차이: ① 휴면 계좌 누락 → AC0101 c01·c05 `data[] 빠짐` ② `@Transactional` 누락 → TR0201 c38 `db: 없음 → TB_ACCOUNT 변경` ③ 100만 원 수수료 → c35 `data.fee: 1000 → 500`
④ 알림 문구 → 성공 케이스마다 `ext[0].args[1]`(JUnit 만). 실패 케이스(오류 코드)는 그대로 통과 — 차이 없는 곳은 조용하다. 보고서 견본 `tobe-tests/`.

## 7. REST API (D-097)

화면 없는 REST 백엔드(Boot 2 + MyBatis 3)도 같은 흐름이다. 기록은 D-095 원본 하네스(자동 구성 없이 MockMvc)로:
`sysmri asis-record api:/inquiry/list --src benchmark-rest --legacy-cp @agent/build/harness/api-legacy.cp --out rec/inquirylist [--schema db/schema.sql]`.
`record.json` 은 HTTP 응답 그대로(`status`·`body`·`db`), 입력은 경로 변수·쿼리·본문 필드를 편 한 맵. 초안이 응답 봉투를 추정해 적는다:

```properties
asis.http = POST /inquiry/list
asis.error = rtnCd        # 비우면 status·body 통째 비교(봉투를 그대로 옮긴 TO-BE)
asis.message = rtnMsg
asis.data = rtnData.list  # {list:[…]} 한 겹 내려간 것
asis.success = 00
tobe.http = GET /api/v2/inquiries   # 비우면 AS-IS 경로 그대로
out.data = data.items
out.error = code          # 비우면 2xx = 성공, 나머지는 본문 code 또는 HTTP_<상태>
err.00 = SUCCESS
err.E001 = NO_INQUIRY     # AS-IS 200 + E001 ↔ TO-BE 404 + NO_INQUIRY
```

`--mappings` 폴더 안 이름은 `<API 이름>.mapping.properties`(기록의 `tx` = `inquirylist`). 테스트 클래스 이름은 경로 단어(`InquiryListAsIsHttpTest`).
명세(`asis-openapi`)는 HTTP 상태별 실제 응답 예시 + 그 값에서 추정한 스키마 + 정적 분석 매개변수.

| TO-BE (`benchmark-tobe/`) | JUnit | 리플레이 |
| --- | --- | --- |
| `inquiry-tobe` — 문의 API 셋(URL·봉투·HTTP 상태·필드·날짜 타입 다름) + 지점(봉투 그대로, 본문 전체 비교) | 34 / 34 | 24 / 24 |
| `inquiry-tobe-drift` — 정렬·없는 문의 성공 처리·작성자 기본값(AOP) 누락·폐점 지점 | 8 케이스만 차이 | 8 차이 |

실제 시험(사용자 개인 리포, 결과는 프로젝트 폴더): trial-b 코드 관리 API 셋을 사람이 옮긴 TO-BE 에 JUnit 40/40·리플레이 40/40,
trial-a 에이전트 TO-BE 는 메시지 설정 누락을 잡았다(15/19 → 고친 뒤 19/19). 회귀 테스트 `ToBeApiVerificationBenchmarkTest`.
