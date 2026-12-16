# 판 번호와 릴리스 절차 / Versioning and releases

## 판 번호 (D-145)
- [SemVer](https://semver.org/lang/ko/). 1.0 전에는 **`v0.MINOR.PATCH`**: 기능·명령·MCP 도구·규칙이 늘면 MINOR,
  고치기만 했으면 PATCH. 그래프 스키마·CLI 인자·MCP 도구 모양을 깨는 변경도 1.0 전에는 MINOR 로 올리고 CHANGELOG 에 **Changed** 로 적는다.
- 시험판은 `-rc1`·`-rc2` 를 붙인다(`v0.2.0-rc1`). 릴리스는 *prerelease* 로 올라간다.
- 평소 빌드의 판 번호는 `build.gradle.kts` 의 **다음 판 `-SNAPSHOT`**. 태그 릴리스는 `-Psysmri.version=<태그>` 로
  jar 판 번호를 태그에 맞춘다(`scripts/offline-bundle.sh` 가 `BUNDLE_TAG` 를 보고 넘긴다).

## 변경 기록
- 사용자에게 보이는 변경은 그때그때 `CHANGELOG.md` 의 `## [Unreleased]` 아래 Added·Changed·Fixed·Security·Removed 로 적는다.
- 릴리스 직전에 `[Unreleased]` 를 `## [X.Y.Z] - 날짜` 로 바꾸고 빈 `[Unreleased]` 를 새로 둔다. 맨 아래 비교 링크도 고친다.
- 그 판의 절이 없으면 릴리스 워크플로가 멈춘다(`scripts/release-notes.sh`). 그 절이 Release 본문이 된다.

## 릴리스 절차
1. `bash scripts/check.sh` 통과, `CHANGELOG.md` 정리(위).
2. [`.github/RELEASE_TEMPLATE.md`](../.github/RELEASE_TEMPLATE.md) 를 채워 `vX.Y.Z-release.md`(제목·태그·대상 커밋 짧은 해시·영/한 본문)와
   본문만 담은 `vX.Y.Z-body.md`(통째로 복사해 붙여 넣는 용도)를 함께 만든다.
   Releases 화면에서 만들면 그 본문이 그대로 남고, 워크플로는 파일만 붙인다.
3. 태그 `vX.Y.Z` 를 단다 — `git tag vX.Y.Z && git push origin vX.Y.Z`, 또는 GitHub **Releases → Draft a new release →
   새 태그 입력 → Publish**. 어느 쪽이든 `.github/workflows/release.yml` 이 돈다(D-143).
4. 워크플로가 반입본(윈도우 zip·리눅스 tar.gz)·서버 묶음·`SHA256SUMS.txt`·`LICENSES.csv`·`NOTICE`·검증 결과를 Release 에 올린다(약 15~20분).
   같은 태그를 Actions 에서 수동 실행하면 파일만 덮어쓴다.
5. `build.gradle.kts` 판 번호를 다음 판 `-SNAPSHOT` 으로 올린다(예: 0.1.0 뒤 `0.2.0-SNAPSHOT`).

## Summary (English)
SemVer `v0.MINOR.PATCH` before 1.0 (MINOR for features or breaking changes, PATCH for fixes, `-rcN` for prereleases).
Record changes under `## [Unreleased]` in `CHANGELOG.md`, rename it to the version before tagging, then push tag `vX.Y.Z`
(or publish a release with a new tag in the GitHub UI, filling in `.github/RELEASE_TEMPLATE.md`; keep a body-only `vX.Y.Z-body.md` for copy-paste). The release workflow refuses tags with no CHANGELOG section,
uses that section as release notes, and attaches the offline bundles with checksums and license files.
