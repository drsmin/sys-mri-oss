# 의도적 차이를 넣은 TO-BE (D-096 시연용)

`../deposit-tobe` 위에 이 폴더의 파일 두 개를 덮어쓴 변형이다. AS-IS 기준 테스트가 무엇을 잡는지 보이려고 사람이 옮기며 흔히 내는
실수 네 가지를 일부러 넣었다(각 줄의 `[차이 n]` 주석).

| | 파일 | 바꾼 것 | 잡는 비교 |
| --- | --- | --- | --- |
| 1 | `account/AccountQueryService.java` | 휴면(02) 계좌도 목록에서 뺐다 | 응답 `data` |
| 2 | `transfer/TransferService.java` | `@Transactional` 을 빠뜨렸다 | 거래 뒤 테이블 차이 `db` (메모 101자 케이스) |
| 3 | 〃 | 수수료 표 대신 상수 — 100만 원 이상 구간(1000원)이 빠졌다 | `data.fee`·`data.balance`·`db` |
| 4 | 〃 | 출금 알림 문구 공백 하나 | 외부 연동 `ext` (JUnit 만, 리플레이는 서버 밖이라 못 본다) |
