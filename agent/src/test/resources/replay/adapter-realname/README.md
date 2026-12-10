# 녹화한 생성 결과 — 대외계 실명확인 운영 어댑터(원본 KftcRealNameVerifier, D-044)

`sysmri adapt RealNameVerifier` 를 LLM 없이 결정적으로 시험하려고 사람이 쓴 코드다(LLM 응답을 흉내 낸 것, 실제 LLM 출력 아님).
포트는 계좌 개설 거래 패키지의 `com.bank.modern.bnkacc0102.RealNameVerifier`.

- `attempt-1/`: 끝자리 규칙(9 = 불일치, 8 = 확인 불가)은 옮겼지만 원본 맨 앞의 "고객번호가 없거나 비면 02" 를 빠뜨렸다. 거래 기록 케이스는
  모두 같고, 경계 케이스(null·빈 값)에서 원본은 02, 새 코드는 오류(NPE·StringIndexOutOfBounds) — 경계값 비교만 이것을 잡는다.
- `attempt-2/`: 빈 값 처리를 넣었다. 대외 기관 주소는 `@Value` 기본값. 모든 케이스가 같아야 한다.
