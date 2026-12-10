# 현대화 에이전트 보고서 — 계좌 개설 (BNKACC0102)

- 결과: **통과 — 모든 특성 케이스에서 원본과 같다**
- 진입점 `xscr:/xscreens/ACC/ACC0102.xml` · 패턴 P04 · 난이도 41
- 백엔드 `com.bank.account.service.impl.AccountServiceImpl#openAccount` · SQL 3개 · 테이블 table:TB_ACCOUNT, table:TB_CUSTOMER
- 특성 케이스 20개(원본을 실제로 돌린 결과 `golden.json`) · 생성기 `directory:bnkacc0102`

| 시도 | 컴파일 | 원본과 같음 | 다른 케이스 |
| --- | --- | --- | --- |
| 1 | 성공 | 3/20 | c01, c02, c03, c04, c08, c09, c10, c11, c12, c13, c14, c15, c16, c17, c18, c19, c20 |
| 2 | 성공 | 3/20 | c01, c02, c03, c04, c08, c09, c10, c11, c12, c13, c14, c15, c16, c17, c18, c19, c20 |
| 3 | 성공 | 20/20 | - |

## 시도 1 피드백

```
특성 케이스 20개 중 17개가 원본과 다르다:
- c10 (acctNm 빈 문자열) 입력 {"custNo":"C000000001","acctNm":"","initAmt":"000000000010000"}
  원본:   {"data":{"acctNo":"11000000000101","openDtm":"<실행 시각 yyyyMMddHHmmss>"},"db":{"TB_ACCOUNT":{"added":[{"ACCT_NM":"보통예금","ACCT_NO":"11000000000101","BALANCE":10000,"CUST_NO":"C000000001","OPEN_DT":"<실행 시각 yyyyMMdd>","STATUS":"01"}]}},"errCode":"0000","mci":{"fields":{"acctNo":"11000000000101","openDtm":"<실행 시각 yyyyMMddHHmmss>"},"rspCode":"00"}}
  새 코드: {"data":{"acctNo":"11000000000101","openDtm":"<실행 시각 ISO-8601>"},"db":{"TB_ACCOUNT":{"added":[{"ACCT_NO":"11000000000101","BALANCE":10000,"CUST_NO":"C000000001","OPEN_DT":"<실행 시각 yyyyMMdd>","STATUS":"01"}]}},"errCode":"0000","mci":{"fields":{"acctNo":"11000000000101","openDtm":"<실행 시각 yyyy-MM-dd>T23:"},"rspCode":"00"}}
- c15 (initAmt 빈 문자열) 입력 {"custNo":"C000000001","acctNm":"보통예금","initAmt":""}
  원본:   {"data":{"acctNo":"11000000000101","openDtm":"<실행 시각 yyyyMMddHHmmss>"},"db":{"TB_ACCOUNT":{"added":[{"ACCT_NM":"보통예금","ACCT_NO":"11000000000101","BALANCE":0,"CUST_NO":"C000000001","OPEN_DT":"<실행 시각 yyyyMMdd>","STATUS":"01"}]}},"errCode":"0000","mci":{"fields":{"acctNo":"11000000000101","openDtm":"<실행 시각 yyyyMMddHHmmss>"},"rspCode":"00"}}
  새 코드: {"errCode":"SYSTEM_ERROR","mci":{"rspCode":"99"}}
- c19 (실명확인 불일치(대외계 01) — 개설하지 않는다) 입력 {"custNo":"C000000009","acctNm":"saving","initAmt":"000000000001000"}
  원본:   {"errCode":"E3002","errMsg":"실명확인 결과가 일치하지 않습니다(01): C000000009","mci":{"rspCode":"99"}}
  새 코드: {"data":{"acctNo":"11000000000101","openDtm":"<실행 시각 ISO-8601>"},"db":{"TB_ACCOUNT":{"added":[{"ACCT_NM":"saving","ACCT_NO":"11000000000101","BALANCE":1000,"CUST_NO":"C000000009","OPEN_DT":"<실행 시각 yyyyMMdd>","STATUS":"01"}]}},"errCode":"0000","mci":{"fields":{"acctNo":"11000000000101","openDtm":"<실행 시각 yyyy-MM-dd>T23:"},"rspCode":"00"}}
- c20 (실명확인 불가(대외계 02)) 입력 {"custNo":"C000000008","acctNm":"보통예금","initAmt":"000000000010000"}
  원본:   {"errCode":"E3002","errMsg":"실명확인 결과가 일치하지 않습니다(02): C000000008","mci":{"rspCode":"99"}}
  새 코드: {"data":{"acctNo":"11000000000101","openDtm":"<실행 시각 ISO-8601>"},"db":{"TB_ACCOUNT":{"added":[{"ACCT_NM":"보통예금","ACCT_NO":"11000000000101","BALANCE":10000,"CUST_NO":"C000000008","OPEN_DT":"<실행 시각 yyyyMMdd>","STATUS":"01"}]}},"errCode":"0000","mci":{"fields":{"acctNo":"11000000000101","openDtm":"<실행 시각 yyyy-MM-dd>T23:"},"rspCode":"00"}}
- 문자열 속 시각의 형식만 다른 케이스 11개(c01, c02, c03, c04, c08, c09, c11, c12, c13, c17, c18) — 나머지 값은 같다. 예 c01 `data.openDtm`: 원본 `<실행 시각 yyyyMMddHHmmss>` → 새 코드 `<실행 시각 ISO-8601>`
- 외부 연동 포트 호출(`ext`)이 다른 케이스 17개(c01, c02, c03, c04, c08, c09, c10, c11, c12, c13, c14, c15, c16, c17, c18, c19, c20) — 위 목록의 다른 차이는 ext 를 빼고 보였다. 포트 인터페이스를 생성자로 받아 원본과 같은 순간·같은 인자로 부르고, 구현체는 만들지 않는다(받는 값은 하네스가 원본 값을 재생한다). 예 c01:
  원본:   [{"args":["C000000001"],"call":"RealNameVerifier.verify","ret":"00"}]
  새 코드: null
```

## 시도 2 피드백

```
특성 케이스 20개 중 17개가 원본과 다르다:
- c19 (실명확인 불일치(대외계 01) — 개설하지 않는다) 입력 {"custNo":"C000000009","acctNm":"saving","initAmt":"000000000001000"}
  원본:   {"errCode":"E3002","errMsg":"실명확인 결과가 일치하지 않습니다(01): C000000009","mci":{"rspCode":"99"}}
  새 코드: {"data":{"acctNo":"11000000000101","openDtm":"<실행 시각 yyyyMMddHHmmss>"},"db":{"TB_ACCOUNT":{"added":[{"ACCT_NM":"saving","ACCT_NO":"11000000000101","BALANCE":1000,"CUST_NO":"C000000009","OPEN_DT":"<실행 시각 yyyyMMdd>","STATUS":"01"}]}},"errCode":"0000","mci":{"fields":{"acctNo":"11000000000101","openDtm":"<실행 시각 yyyyMMddHHmmss>"},"rspCode":"00"}}
- c20 (실명확인 불가(대외계 02)) 입력 {"custNo":"C000000008","acctNm":"보통예금","initAmt":"000000000010000"}
  원본:   {"errCode":"E3002","errMsg":"실명확인 결과가 일치하지 않습니다(02): C000000008","mci":{"rspCode":"99"}}
  새 코드: {"data":{"acctNo":"11000000000101","openDtm":"<실행 시각 yyyyMMddHHmmss>"},"db":{"TB_ACCOUNT":{"added":[{"ACCT_NM":"보통예금","ACCT_NO":"11000000000101","BALANCE":10000,"CUST_NO":"C000000008","OPEN_DT":"<실행 시각 yyyyMMdd>","STATUS":"01"}]}},"errCode":"0000","mci":{"fields":{"acctNo":"11000000000101","openDtm":"<실행 시각 yyyyMMddHHmmss>"},"rspCode":"00"}}
- 외부 연동 포트 호출(`ext`)이 다른 케이스 17개(c01, c02, c03, c04, c08, c09, c10, c11, c12, c13, c14, c15, c16, c17, c18, c19, c20) — 위 목록의 다른 차이는 ext 를 빼고 보였다. 포트 인터페이스를 생성자로 받아 원본과 같은 순간·같은 인자로 부르고, 구현체는 만들지 않는다(받는 값은 하네스가 원본 값을 재생한다). 예 c01:
  원본:   [{"args":["C000000001"],"call":"RealNameVerifier.verify","ret":"00"}]
  새 코드: null
```

통과한 코드: `attempt-3/generated/`

## JUnit 특성 테스트

- `com.bank.modern.bnkacc0102.characterization.Bnkacc0102CharacterizationTest` — 원본 결과를 기대값으로 고정한 케이스 20개(`src/test/`). 응답·테이블 차이·외부 호출을 본다(MCI 응답 전문은 빼고).
- 실행: 통과 20/20 (로그 `attempt-3/junit/junit.log`)

## 빌드 파일

- Maven `pom.xml`(Java 21 · Spring Boot 3.4.5, 검증에 쓴 버전) — 생성 폴더에서 `mvn test` 로 특성 테스트까지 돈다. 쓴 파일: `pom.xml`, `src/main/java/com/bank/modern/bnkacc0102/Bnkacc0102Application.java`, `src/main/java/com/bank/modern/bnkacc0102/ServletInitializer.java`, `src/main/resources/application-prod.properties`, `src/main/java/com/bank/modern/bnkacc0102/compat/LegacyWire.java`, `src/main/java/com/bank/modern/bnkacc0102/compat/LegacyMciGateway.java`, `src/main/java/com/bank/modern/bnkacc0102/compat/LegacyMciTcpListener.java`, `README.md`, `sysmri-module.properties`

## 빌드 확인

- `mvn -B test` → 성공, 테스트 20/20 — 로그 `attempt-3/build-check.log`
