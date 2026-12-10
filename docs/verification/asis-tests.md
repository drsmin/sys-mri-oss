# 지금(AS-IS) 코드에 회귀 테스트 넣기 — `sysmri asis-tests` (D-098)

바꾸기(리팩터링·라이브러리 올림·SQL 수정·현대화) 전에 지금 동작을 JUnit 으로 고정한다. 기대값은 사람이 쓴 값이 아니라 지금 코드를 H2 로 돌린 결과다(LLM 없음).

```bash
./gradlew :agent:harnessClasspath :app:installDist
H=agent/build/harness
# 거래코드(Spring XML + iBATIS 2) — 레거시 모듈에 JUnit(4/5 는 pom 에서) 을 넣고 돌려 본다
sysmri asis-tests ria:/screens/TR/TR0201.xml --tx TR0201 --legacy-prop notice.sender=smsNoticeSender \
  --src benchmark --project benchmark/bank-core --out /tmp/asis --legacy-cp @$H/legacy.cp --run --junit-cp @$H/junit.cp
# REST(Boot 2 + MyBatis 3) — 여러 API 를 쉼표로, 원본 라이브러리는 mvn dependency:build-classpath 결과
sysmri asis-tests 'api:/set/roleMng/searchRoleList,api:/set/roleMng/saveRole' --src <원본> --project <원본 모듈> \
  --schema db/schema.sql --out /tmp/asis --legacy-cp <원본 cp> [--junit 5] [--test-package sysmri.asis]
```

넣는 것(모듈 기준): `src/test/java/sysmri/asis/<이름>AsIsRegressionTest.java`(케이스마다 `@Test`) · 지원 파일(AsIsRun·비교 규칙) ·
`src/test/java/sysmri/probe/Legacy*Probe.java`(원본 실행기) · `src/test/resources/sysmri/asis/<거래>/`(cases.json·setup.sql·asis.properties).
사람이 할 일: 출력이 알리는 테스트 의존성(대개 `com.h2database:h2` test 범위)을 pom 에 더한 뒤 `mvn test`.

- 깨진 케이스 = 동작이 바뀐 곳. 메시지에 입력·기록(기대)·지금(실제)이 나온다. 의도한 변경이면 다시 만든다(넣은 파일만 덮는다).
- 자동 입력: 시드 값·공백·빈 값·없는 값 + SQL 이 `LIKE` 로 비교하는 키는 값 앞부분·가운데·`%`, 범위 비교 키는 시드 끝값과 바로 바깥(±1, ±1일).
- `--out/records/<진입점>/record.json` 은 `tobe-tests`·`tobe-replay` 의 기록과 같다 — 같은 기대값으로 나중에 TO-BE 도 검증한다.
- JDK 21 에서 옛 lombok 원본을 `mvn test` 하면 `-Dlombok.version=1.18.36` 이 필요할 수 있다.
