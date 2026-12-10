# BOM 관리 버전 샘플 (D-094)

Spring Boot 부모·BOM 이 대신 정하는 버전을 오프라인 표로 풀어 CVE 에 맞추는지 보는 벤치 입력.

- `m2/` — **가상** Maven 저장소(`.pom` 11개). 공개 좌표(spring-boot-dependencies 2.2.2.RELEASE 등)를 빌렸지만 내용은
  최소 모양으로 손으로 썼다: 부모 사슬(starter-parent → dependencies), `import` 범위 BOM(spring-framework-bom),
  `${속성}`·`${project.version}`, optional·test 범위·exclusion(빠져야 한다).
- `sysmri-vuln-bom-sample.tsv` — 공개 공지 3건 요약(Ghostcat tomcat-embed-core · Spring4Shell spring-beans · junit
  TemporaryFolder). junit 은 test 범위 스타터만 끌어오므로 **걸리면 안 된다**.
- 벤치 앱(pom.xml·build.gradle)은 테스트가 임시 폴더에 쓴다 — `benchmark/` 전체 분석 결과를 바꾸지 않으려고.

다시 만들기(시스템이 쓰는 BOM 만):

    sysmri bom-bundle --src <앱> --repo benchmark/bom-sample/m2 --out sysmri-bom.txt
    sysmri vulns --src <앱> --vuln benchmark/bom-sample/sysmri-vuln-bom-sample.tsv --boms sysmri-bom.txt

테스트: `app` 모듈 `BomCliTest`(AC-48).
