# AS-IS 기준 TO-BE 검증 결과 — 리플레이 http://localhost:18233

기대값은 AS-IS 를 실제로 돌려 기록한 응답이다(SYS-MRI `asis-record`, LLM 없음). 차이는 매핑 파일의 이름·코드 대응과 가림을 거친 뒤에도 남은 것이다.

| 거래 | 방식 | 케이스 | 통과 | 차이 |
| --- | --- | ---: | ---: | ---: |
| AC0101 계좌 조회 | 리플레이·HTTP | 9 | 7 | 2 |
| TR0201 계좌 이체 | 리플레이·HTTP | 38 | 36 | 2 |
| **합계** |  | **47** | **43** | **4** |

## AC0101 계좌 조회 (리플레이·HTTP) — 차이 2건

- **c01** 기준(모든 키 = 첫 값) — 입력 `{"custNo":"C000000001"}`
  - `data: 원소 3개 → 2개`
  - `data[] 빠짐: {"acctNo":"11000000000004","balance":7,"custNm":"김가상","custNo":"C000000001","openDt":"20210501","status":"02"}`
- **c05** custNo 앞뒤 공백 — 입력 `{"custNo":" C000000001 "}`
  - `data: 원소 3개 → 2개`
  - `data[] 빠짐: {"acctNo":"11000000000004","balance":7,"custNm":"김가상","custNo":"C000000001","openDt":"20210501","status":"02"}`

## TR0201 계좌 이체 (리플레이·HTTP) — 차이 2건

- **c35** 수수료 구간 경계 1000000원 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"1000000","memo":"X"}`
  - `data.balance: 499000 → 499500`
  - `data.fee: 1000 → 500`
  - `db.TB_ACCOUNT.added[1].BALANCE: 499000 → 499500`
- **c38** 메모 101자 — 잔액을 바꾼 뒤 내역 저장이 실패한다: 원본은 전부 되돌린다 — 입력 `{"fromAcctNo":"11000000000003","toAcctNo":"11000000000001","amount":"10000","memo":"mmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmm"}`
  - `db: 없음 → {"TB_ACCOUNT":{"added":[{"ACCT_NM":"급여통장","ACCT_NO":"11000000000001","BALANCE":330000,"CUST_NO":"C000000001","LAST_TRN_DTM":"<실행 시각>","OPEN_DT":"20200101","S…`
