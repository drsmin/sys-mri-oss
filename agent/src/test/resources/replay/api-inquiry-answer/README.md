# 녹화한 생성 결과 — 문의 답변 등록 API(POST /inquiry/answer, D-095)

`DirectoryGenerator` 가 시도 n 에 `attempt-n/` 을 내놓는다. REST API 현대화 수정 루프를 LLM 없이 결정적으로 시험하려고 사람이 쓴
코드다(LLM 응답을 흉내 낸 것, 실제 LLM 출력 아님). 원본은 `benchmark-rest/inquiry-api` 의 `InquiryController#answer`.

- `attempt-1/`: 흔한 실수 하나 — 원본 `AuditAspect` 가 `SqlSessionTemplate.update` 에 넣던 `uptUserId=ANONYMOUS` 를 빠뜨린다.
  컨트롤러 코드만 보면 안 보이는 동작이라 요청 뒤 테이블 상태(`UPT_USER_ID`)가 달라야 한다.
- `attempt-2/`: 피드백을 반영해 작성자가 없으면 `ANONYMOUS` 를 넣는다. 모든 특성 케이스가 원본과 같아야 한다.
