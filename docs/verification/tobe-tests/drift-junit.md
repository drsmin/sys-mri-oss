# AS-IS 기준 TO-BE 검증 결과 — JUnit (project)

기대값은 AS-IS 를 실제로 돌려 기록한 응답이다(SYS-MRI `asis-record`, LLM 없음). 차이는 매핑 파일의 이름·코드 대응과 가림을 거친 뒤에도 남은 것이다.

| 거래 | 방식 | 케이스 | 통과 | 차이 |
| --- | --- | ---: | ---: | ---: |
| AC0101 계좌 조회 | JUnit·빈 메서드 | 9 | 7 | 2 |
| AC0101 계좌 조회 | JUnit·MockMvc | 9 | 7 | 2 |
| TR0201 계좌 이체 | JUnit·빈 메서드 | 38 | 22 | 16 |
| TR0201 계좌 이체 | JUnit·MockMvc | 38 | 22 | 16 |
| **합계** |  | **94** | **58** | **36** |

## AC0101 계좌 조회 (JUnit·빈 메서드) — 차이 2건

- **c01** 기준(모든 키 = 첫 값) — 입력 `{"custNo":"C000000001"}`
  - `data: 원소 3개 → 2개`
  - `data[] 빠짐: {"acctNo":"11000000000004","balance":7,"custNm":"김가상","custNo":"C000000001","openDt":"20210501","status":"02"}`
- **c05** custNo 앞뒤 공백 — 입력 `{"custNo":" C000000001 "}`
  - `data: 원소 3개 → 2개`
  - `data[] 빠짐: {"acctNo":"11000000000004","balance":7,"custNm":"김가상","custNo":"C000000001","openDt":"20210501","status":"02"}`

## AC0101 계좌 조회 (JUnit·MockMvc) — 차이 2건

- **c01** 기준(모든 키 = 첫 값) — 입력 `{"custNo":"C000000001"}`
  - `data: 원소 3개 → 2개`
  - `data[] 빠짐: {"acctNo":"11000000000004","balance":7,"custNm":"김가상","custNo":"C000000001","openDt":"20210501","status":"02"}`
- **c05** custNo 앞뒤 공백 — 입력 `{"custNo":" C000000001 "}`
  - `data: 원소 3개 → 2개`
  - `data[] 빠짐: {"acctNo":"11000000000004","balance":7,"custNm":"김가상","custNo":"C000000001","openDt":"20210501","status":"02"}`

## TR0201 계좌 이체 (JUnit·빈 메서드) — 차이 16건

- **c01** 기준(모든 키 = 첫 값) — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"X"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c05** fromAcctNo 앞뒤 공백 — 입력 `{"fromAcctNo":" 11000000000003 ","toAcctNo":"11000000000001","amount":"10000","memo":"X"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c12** toAcctNo = 11000000000005 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000005","amount":"10000","memo":"X"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c13** toAcctNo 앞뒤 공백 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":" 11000000000001 ","amount":"10000","memo":"X"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c18** amount = 1 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"1","memo":"X"}`
  - `ext[0].args[1]: "출금 1원 (수수료 0원)" → "출금 1원(수수료 0원)"`
- **c21** amount 앞뒤 공백 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":" 10000 ","memo":"X"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c26** memo 앞뒤 공백 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":" X "}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c27** memo 빈 문자열 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":""}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c28** memo 공백만 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"   "}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c29** memo 보내지 않음 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c30** memo 없는 값 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"ZZ_NOT_FOUND"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c32** 잔액 경계 — 수수료 포함 딱 맞음(320000 = 319500 + 500) — 입력 `{"fromAcctNo":"11000000000001","toAcctNo":"11000000000003","amount":"319500","memo":"X"}`
  - `ext[0].args[1]: "출금 319500원 (수수료 500원)" → "출금 319500원(수수료 500원)"`
- **c34** 수수료 구간 경계 9999원(면제) — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"9999","memo":"X"}`
  - `ext[0].args[1]: "출금 9999원 (수수료 0원)" → "출금 9999원(수수료 0원)"`
- **c35** 수수료 구간 경계 1000000원 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"1000000","memo":"X"}`
  - `data.balance: 499000 → 499500`
  - `data.fee: 1000 → 500`
  - `db.TB_ACCOUNT.added[1].BALANCE: 499000 → 499500`
  - `ext[0].args[1]: "출금 1000000원 (수수료 1000원)" → "출금 1000000원(수수료 500원)"`
- **c37** 메모 100자(컬럼 길이 딱 맞음) — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"mmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmm"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c38** 메모 101자 — 잔액을 바꾼 뒤 내역 저장이 실패한다: 원본은 전부 되돌린다 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"mmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmm"}`
  - `db: 없음 → {"TB_ACCOUNT":{"added":[{"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","S…`

## TR0201 계좌 이체 (JUnit·MockMvc) — 차이 16건

- **c01** 기준(모든 키 = 첫 값) — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"X"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c05** fromAcctNo 앞뒤 공백 — 입력 `{"fromAcctNo":" 11000000000003 ","toAcctNo":"11000000000001","amount":"10000","memo":"X"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c12** toAcctNo = 11000000000005 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000005","amount":"10000","memo":"X"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c13** toAcctNo 앞뒤 공백 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":" 11000000000001 ","amount":"10000","memo":"X"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c18** amount = 1 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"1","memo":"X"}`
  - `ext[0].args[1]: "출금 1원 (수수료 0원)" → "출금 1원(수수료 0원)"`
- **c21** amount 앞뒤 공백 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":" 10000 ","memo":"X"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c26** memo 앞뒤 공백 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":" X "}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c27** memo 빈 문자열 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":""}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c28** memo 공백만 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"   "}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c29** memo 보내지 않음 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c30** memo 없는 값 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"ZZ_NOT_FOUND"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c32** 잔액 경계 — 수수료 포함 딱 맞음(320000 = 319500 + 500) — 입력 `{"fromAcctNo":"11000000000001","toAcctNo":"11000000000003","amount":"319500","memo":"X"}`
  - `ext[0].args[1]: "출금 319500원 (수수료 500원)" → "출금 319500원(수수료 500원)"`
- **c34** 수수료 구간 경계 9999원(면제) — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"9999","memo":"X"}`
  - `ext[0].args[1]: "출금 9999원 (수수료 0원)" → "출금 9999원(수수료 0원)"`
- **c35** 수수료 구간 경계 1000000원 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"1000000","memo":"X"}`
  - `data.balance: 499000 → 499500`
  - `data.fee: 1000 → 500`
  - `db.TB_ACCOUNT.added[1].BALANCE: 499000 → 499500`
  - `ext[0].args[1]: "출금 1000000원 (수수료 1000원)" → "출금 1000000원(수수료 500원)"`
- **c37** 메모 100자(컬럼 길이 딱 맞음) — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"mmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmm"}`
  - `ext[0].args[1]: "출금 10000원 (수수료 500원)" → "출금 10000원(수수료 500원)"`
- **c38** 메모 101자 — 잔액을 바꾼 뒤 내역 저장이 실패한다: 원본은 전부 되돌린다 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"mmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmm"}`
  - `db: 없음 → {"TB_ACCOUNT":{"added":[{"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","S…`
