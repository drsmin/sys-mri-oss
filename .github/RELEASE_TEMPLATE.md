<!--
릴리스 템플릿 — 메인테이너가 GitHub Releases 화면에서 릴리스를 만들 때 채워 쓴다(docs/releasing.md).
Release template — fill in and paste into "Draft a new release" on GitHub (see docs/releasing.md).

  Title / 제목          : SYS-MRI vX.Y.Z
  Tag / 태그            : vX.Y.Z            (새 태그 — "Create new tag on publish")
  Target / 대상 커밋     : <짧은 해시 7자리>   (main 의 커밋. 검색·`git show` 로 찾을 수 있는 짧은 해시)
  Pre-release / 시험판   : `-rcN` 태그일 때만 체크
  Release notes / 본문  : 아래 "---" 다음부터 끝까지. CHANGELOG.md 의 [X.Y.Z] 절과 내용을 맞춘다.

판마다 두 파일을 만든다 / Produce two files per release:
  vX.Y.Z-release.md  — 위 입력값 표 + 본문 (inputs table + body, for review)
  vX.Y.Z-body.md     — 본문만, 그대로 복사해 Release 본문 칸에 붙여 넣는다 (body only, copy-paste as is)

반입본·서버 묶음·SHA256SUMS 는 Publish 뒤 release 워크플로가 15~20분 안에 이 릴리스에 붙인다(본문은 그대로 둔다).
-->
---

## SYS-MRI vX.Y.Z

**English**

<!-- One-paragraph summary, then bullets grouped as Added / Changed / Fixed / Security / Removed. -->

### Added
- 

### Fixed
- 

**한국어**

<!-- 한 단락 요약, 이어서 추가 / 변경 / 고침 / 보안 / 제거 로 나눈 목록. -->

### 추가
- 

### 고침
- 

### Downloads / 내려받기

| File / 파일 | What / 내용 |
| --- | --- |
| `sysmri-offline-vX.Y.Z-windows-x64-full.zip` | Windows, JRE included — unzip and run `start.cmd` / 윈도우용, JRE 포함 — 풀고 `start.cmd` |
| `sysmri-offline-vX.Y.Z-linux-x64-full.tar.gz` | Linux, JRE included — run `start.sh` / 리눅스용, JRE 포함 — `start.sh` |
| `sysmri-app-vX.Y.Z.zip`, `sysmri-deps-*.zip` | App and dependency jars for server installs / 서버 설치용 앱·의존 jar |
| `SHA256SUMS.txt` | Checksums — verify before use / 체크섬 — 쓰기 전에 확인 |
| `LICENSES.csv`, `NOTICE`, `LICENSE` | Third-party licenses and notices / 제3자 라이선스·고지 |
| `VERIFY.txt` | Build-time verification log (offline run included) / 만들 때 검증 결과(망 끊고 실행 포함) |

Full changes / 전체 변경: [CHANGELOG.md](https://github.com/drsmin/sys-mri-oss/blob/vX.Y.Z/CHANGELOG.md)
