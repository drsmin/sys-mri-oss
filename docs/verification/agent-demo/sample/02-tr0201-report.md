# 현대화 에이전트 보고서 — 계좌 이체 (TR0201)

- 결과: **통과 — 모든 특성 케이스에서 원본과 같다**
- 진입점 `ria:/screens/TR/TR0201.xml` · 패턴 P02 · 난이도 51
- 백엔드 `com.bank.transfer.service.impl.TransferServiceImpl#transfer` · SQL 5개 · 테이블 table:TB_ACCOUNT, table:TB_TRANSFER_HIST, table:TB_FEE_RULE
- 특성 케이스 38개(원본을 실제로 돌린 결과 `golden.json`) · 생성기 `directory:tr0201`

| 시도 | 컴파일 | 원본과 같음 | 다른 케이스 |
| --- | --- | --- | --- |
| 1 | 성공 | 22/38 | c01, c05, c12, c13, c18, c21, c26, c27, c28, c29, c30, c32, c34, c35, c37, c38 |
| 2 | 성공 | 23/38 | c01, c05, c12, c13, c18, c21, c26, c27, c28, c29, c30, c32, c34, c35, c37 |
| 3 | 성공 | 38/38 | - |

## 시도 1 피드백

```
특성 케이스 38개 중 16개가 원본과 다르다:
- c38 (메모 101자 — 잔액을 바꾼 뒤 내역 저장이 실패한다: 원본은 전부 되돌린다) 입력 {"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"mmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmm"}
  원본:   {"errCode":"SYSTEM_ERROR"}
  새 코드: {"db":{"TB_ACCOUNT":{"added":[{"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","STATUS":"01"},{"ACCT_NM":"보통예금","ACCT_NO":"11000000000003","BALANCE":1489500,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200102","STATUS":"01"}],"removed":[{"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":320000,"CUST_NO":"C000000001","OPEN_DT":"20200101","STATUS":"01"},{"ACCT_NM":"보통예금","ACCT_NO":"11000000000003" …
- 외부 연동 포트 호출(`ext`)이 다른 케이스 15개(c01, c05, c12, c13, c18, c21, c26, c27, c28, c29, c30, c32, c34, c35, c37) — 위 목록의 다른 차이는 ext 를 빼고 보였다. 포트 인터페이스를 생성자로 받아 원본과 같은 순간·같은 인자로 부르고, 구현체는 만들지 않는다(받는 값은 하네스가 원본 값을 재생한다). 예 c01:
  원본:   [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
  새 코드: null
```

## 시도 2 피드백

```
특성 케이스 38개 중 15개가 원본과 다르다:
- 외부 연동 포트 호출(`ext`)이 다른 케이스 15개(c01, c05, c12, c13, c18, c21, c26, c27, c28, c29, c30, c32, c34, c35, c37) — 위 목록의 다른 차이는 ext 를 빼고 보였다. 포트 인터페이스를 생성자로 받아 원본과 같은 순간·같은 인자로 부르고, 구현체는 만들지 않는다(받는 값은 하네스가 원본 값을 재생한다). 예 c01:
  원본:   [{"args":["11000000000003","출금 10000원 (수수료 500원)"],"call":"NoticeSender.send"}]
  새 코드: null
```

통과한 코드: `attempt-3/generated/`

## JUnit 특성 테스트

- `com.bank.modern.tr0201.characterization.Tr0201CharacterizationTest` — 원본 결과를 기대값으로 고정한 케이스 38개(`src/test/`). 응답·테이블 차이·외부 호출을 본다(MCI 응답 전문은 빼고).
- 실행: 통과 38/38 (로그 `attempt-3/junit/junit.log`)

## 빌드 파일

- Maven `pom.xml`(Java 21 · Spring Boot 3.4.5, 검증에 쓴 버전) — 생성 폴더에서 `mvn test` 로 특성 테스트까지 돈다. 쓴 파일: `pom.xml`, `src/main/java/com/bank/modern/tr0201/Tr0201Application.java`, `src/main/java/com/bank/modern/tr0201/ServletInitializer.java`, `src/main/resources/application-prod.properties`, `src/main/java/com/bank/modern/tr0201/compat/LegacyWire.java`, `src/main/java/com/bank/modern/tr0201/compat/LegacyTxGateway.java`, `README.md`, `sysmri-module.properties`

## 빌드 확인

- `mvn -B test` → 성공, 테스트 38/38 — 로그 `attempt-3/build-check.log`
