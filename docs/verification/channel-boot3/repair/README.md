# 채널 업그레이드 보정 녹화 (D-052)

`repair.sh` 가 `channel-upgrade --check … --generated` 로 쓰는 녹화 생성기 폴더. 변환기를 직접 고른 채널 변형(`prepare.sh <W> converters`)에서
틀(D-049)이 JSON charset 을 못 넣어 `account-open` 이 다르다. 사람·LLM 이 판정 차이를 보고 낸 보정을 시도별로 둔다(출력 폴더 기준 경로).

- `attempt-1/` — 인코딩 필터 강제(`server.servlet.encoding.force=true`): 그럴듯하지만 모든 응답에 charset 을 붙인다
- `attempt-2/` — 1차를 되돌리고 XML 의 Jackson 변환기에 `supportedMediaTypes`(원본 Spring 4.3 기본값)
