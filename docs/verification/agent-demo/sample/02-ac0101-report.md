# 현대화 에이전트 보고서 — 계좌 조회 (AC0101)

- 결과: **통과 — 모든 특성 케이스에서 원본과 같다**
- 진입점 `jsp:/WEB-INF/jsp/account/accountList.jsp` · 패턴 P01 · 난이도 28 (빠른 성과 후보)
- 백엔드 `com.bank.account.service.impl.AccountServiceImpl#getAccountList` · SQL 1개 · 테이블 table:TB_ACCOUNT, table:TB_CUSTOMER
- 특성 케이스 9개(원본을 실제로 돌린 결과 `golden.json`) · 생성기 `directory:ac0101`

| 시도 | 컴파일 | 원본과 같음 | 다른 케이스 |
| --- | --- | --- | --- |
| 1 | 성공 | 8/9 | c05 |
| 2 | 성공 | 9/9 | - |

## 시도 1 피드백

```
특성 케이스 9개 중 1개가 원본과 다르다:
- c05 (custNo 앞뒤 공백) 입력 {"custNo":" C000000001 "}
  원본:   {"data":[{"acctNm":"급여통장","acctNo":"11000000000001","balance":320000,"custNm":"김가상","custNo":"C000000001","openDt":"20200101","status":"01"},{"acctNm":"보통예금","acctNo":"11000000000003","balance":1500000,"custNm":"김가상","custNo":"C000000001","openDt":"20200102","status":"01"},{"acctNo":"11000000000004","balance":7,"custNm":"김가상","custNo":"C000000001","openDt":"20210501","status":"02"}],"errCode":"0000"}
  새 코드: {"data":[],"errCode":"0000"}
```

통과한 코드: `attempt-2/generated/`

## JUnit 특성 테스트

- `com.bank.modern.ac0101.characterization.Ac0101CharacterizationTest` — 원본 결과를 기대값으로 고정한 케이스 9개(`src/test/`). 응답·테이블 차이·외부 호출을 본다(MCI 응답 전문은 빼고).
- 실행: 통과 9/9 (로그 `attempt-2/junit/junit.log`)

## 빌드 파일

- Maven `pom.xml`(Java 21 · Spring Boot 3.4.5, 검증에 쓴 버전) — 생성 폴더에서 `mvn test` 로 특성 테스트까지 돈다. 쓴 파일: `pom.xml`, `src/main/java/com/bank/modern/ac0101/Ac0101Application.java`, `src/main/java/com/bank/modern/ac0101/ServletInitializer.java`, `src/main/resources/application-prod.properties`, `src/main/java/com/bank/modern/ac0101/compat/LegacyWire.java`, `src/main/java/com/bank/modern/ac0101/compat/LegacyTxGateway.java`, `README.md`, `sysmri-module.properties`

## 빌드 확인

- `mvn -B test` → 성공, 테스트 9/9 — 로그 `attempt-2/build-check.log`
