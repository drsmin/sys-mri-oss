# inquiry-tobe-drift — 의도적 차이 넷 (D-097)

`inquiry-tobe/` 위에 `src/` 를 덮어쓴다. REST API 를 옮기며 흔히 내는 실수를 일부러 넣었다 — AS-IS 기록 기준 테스트가 그 케이스에서만 그 자리로 잡아야 한다.

| 차이 | 파일 | 잡히는 곳 |
| --- | --- | --- |
| 1. 목록 정렬을 문의번호로만(AS-IS 는 등록일 내림차순 먼저) | `InquiryService#search` | 문의 목록 — 두 건 넘게 나오는 케이스의 `data` 순서 |
| 2. 없는 문의를 오류 대신 빈 성공으로 | `InquiryService#find` | 문의 한 건 — 없는 값 케이스의 `errCode: E002 → 00` |
| 3. 작성자 기본값 `ANONYMOUS` 누락(AS-IS 는 AOP 가 넣었다) | `InquiryService#answer` | 답변 등록 — 작성자 없이 성공한 케이스의 `db.TB_INQUIRY` |
| 4. 폐점 지점 거르기 누락 | `BranchController` | 지점 목록(본문 전체 비교) — 부산·전체 케이스의 `body.rtnData` |
