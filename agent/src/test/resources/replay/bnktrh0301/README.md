# 녹화한 생성 결과 — 이체 내역 조회(BNKTRH0301, MCI HTTP 경유)

`DirectoryGenerator` 가 시도 n 에 `attempt-n/` 을 내놓는다. MCI 경유 거래 검증(D-029)을 LLM 없이 결정적으로 시험하려고 사람이 쓴
코드다(LLM 응답을 흉내 낸 것, 실제 LLM 출력 아님).

- `attempt-1/`: 기간 기본값을 "안 보냈을 때(null)"에만 쓴다. 원본 `StringUtil.nvl` 은 빈 문자열·공백만도 기본값으로 바꾸므로,
  `fromDt`·`toDt` 빈 문자열·공백만 케이스에서 원본은 전체 기간을, 새 코드는 빈 목록을 낸다.
- `attempt-2/`: 피드백을 반영해 공백만인 값도 기본값으로 바꾼다. 서비스 경계 값은 모든 케이스가 같다.
- `attempt-3/`: 응답 비교(D-030)를 반영해 행을 JDK 타입(`LinkedHashMap`)으로 돌려준다. `attempt-2/` 는 서비스 경계 값은 원본과
  같지만 새 record(`TransferHist`)를 그대로 돌려준다 — 허브가 Java 직렬화로 보내는 응답을 채널이 읽지 못하므로(직렬화 불가·채널에 없는
  클래스) 떨어진다.
