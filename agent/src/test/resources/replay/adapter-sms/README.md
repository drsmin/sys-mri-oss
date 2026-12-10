# 녹화한 생성 결과 — SMS 알림 운영 어댑터(원본 SmsNoticeSender, D-044)

`sysmri adapt NoticeSender --impl SmsNoticeSender` 를 LLM 없이 결정적으로 시험하려고 사람이 쓴 코드다(LLM 응답을 흉내 낸 것, 실제 LLM
출력 아님). 원본 구현이 둘(SMS·푸시)이라 `--impl` 로 고른다. 포트는 이체 두 거래가 함께 쓰는 공통 인터페이스 `com.bank.modern.port.NoticeSender`.

- `attempt-1/`: 원본처럼 사내 공통 `com.bank.common.util.StringUtil.isEmpty` 를 그대로 불렀다 — 새 프로젝트엔 원본 라이브러리가 없다.
  규칙 검사(원본 패키지 참조)가 컴파일 전에 잡는다.
- `attempt-2/`: 빈 값 판단(null·공백)을 어댑터 안으로 옮기고 게이트웨이 주소는 `@Value` 기본값. 내보내기 포트라 받은 값은 없고, 원본과
  같은 인자에 둘 다 오류 없이 끝나야 한다.
