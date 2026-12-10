# 오프라인 취약점 번들 샘플 (D-066)

벤치 검증용 **작은** OSV 입력(`osv/*.json`)과 그것으로 만든 번들(`sysmri-vuln-sample.tsv`).
실제 OSV 전체 덤프는 리포에 넣지 않는다 — 인터넷 되는 PC에서 받아 `sysmri vuln-bundle` 로 만든다.

- `GHSA-*` 다섯 건은 공개 공지(GitHub Advisory)를 요약해 옮겼다. 범위는 쓴 시점 공지 기준이고 `modified` 는 샘플용으로 바꿨다.
- `OSV-SAMPLE-*` 는 가상: 철회 공지(빠져야 한다), CVSS 벡터만 있는 공지·`last_affected` 범위·다른 생태계(빠져야 한다).
- 벤치 기대값: `benchmark/expected/vulns.tsv`.

다시 만들기: `sysmri vuln-bundle --osv benchmark/vuln-sample/osv --out benchmark/vuln-sample/sysmri-vuln-sample.tsv --built 2026-11-28`

## 지난 판 (D-068 번들 비교)

`sysmri-vuln-sample-prev.tsv` 는 **손으로 쓴 가상의 지난 반입 판**(기준일 2026-08-31)이다. 이번 판과 견주면 벤치 앱에서
새로 걸림 CVE-2020-11022(jQuery 두 곳, 새 공지) · 바뀜 CVE-2017-7525(심각도 HIGH → CRITICAL, 고친 버전 나옴 2.6.7.1) ·
해소 OSV-SAMPLE-0001(commons-dbcp, 공지 철회)·CVE-SAMPLE-0002(ibatis, 영향 범위 좁아짐) · 그대로 CVE-2015-9251 두 곳이 나와야 한다.
기대값: `benchmark/expected/vuln-changes.tsv`.

    sysmri vuln-diff --src benchmark --vuln benchmark/vuln-sample/sysmri-vuln-sample.tsv \
        --vuln-prev benchmark/vuln-sample/sysmri-vuln-sample-prev.tsv

## 예외 목록 (D-070)

`sysmri-vuln-exceptions-sample.tsv` 는 **가상의 은행 예외 목록**이다. 2026-11-28 기준으로 벤치 앱에서
CVE-2015-9251(jQuery 1.8.3 두 곳)은 예외 처리됨으로 따로 · CVE-2020-11022 는 예외가 2026-10-31 에 만료돼 다시 보임 ·
CVE-2021-44228 줄은 쓰이지 않은 예외로 나와야 한다.

    sysmri vulns --src benchmark --vuln benchmark/vuln-sample/sysmri-vuln-sample.tsv \
        --vuln-exceptions benchmark/vuln-sample/sysmri-vuln-exceptions-sample.tsv --date 2026-11-28
