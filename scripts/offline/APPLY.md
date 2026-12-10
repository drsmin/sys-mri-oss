# 반입 신청서 (초안) — SYS-MRI @TAG@

| 항목 | 내용 |
| --- | --- |
| 반입물 | SYS-MRI 코드 분석 도구 실행본 (자체 개발, 저장소 커밋 `@COMMIT@`) |
| 용도 | 레거시 시스템 구조·취약점·품질 분석(읽기 전용). 실행 중 외부 통신 없음 |
| 만든 날 | @DATE@ |
| 런타임 | Eclipse Temurin JRE @JRE@ (GPL-2.0 + Classpath Exception) — 앱과 **따로 묶음**(`jre/`). 판이 그대로면 다시 반입하지 않는다 |
| 포함 데이터 | 공개 취약점 DB(OSV) 번들·Spring Boot BOM 버전 표·나눔고딕 글꼴(OFL)·가상 샘플 앱 |
| 실데이터·비밀값 | 없음 (샘플은 가상 은행 앱, 비밀값 모양 검사 통과 — `검증결과.txt`) |

## 파일

| 파일 | 크기 | SHA-256 (앞 16자, 전체는 SHA256SUMS.txt) |
| --- | --- | --- |
@SIZES@

- 1단계(PC 시험)는 윈도우 zip **또는** 리눅스 tar.gz 하나면 됩니다. JRE(`jre/`)는 처음 한 번·판이 바뀔 때만. `server/` 둘은 서버 설치 때.
- 라이선스 목록: `LICENSES.csv` (외부 jar·화면 라이브러리·JRE·글꼴·데이터)

## 사람이 할 일

- ☐ 반입 경로(망 연계 시스템·USB 등)와 승인자
- ☐ 백신 검사 결과 첨부
- ☐ `LICENSES.csv` 의 '확인 필요' 줄이 있으면 채우기
- ☐ 반입 뒤 안에서 `sha256sum -c SHA256SUMS.txt`(윈도우: `certutil -hashfile <파일> SHA256`)로 지문 대조
