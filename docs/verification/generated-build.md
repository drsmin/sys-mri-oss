# 생성 프로젝트 독립 빌드 확인 (D-037, AC-25)

통과한 시도의 `attempt-n/generated/` 는 혼자 빌드·테스트되는 Maven 프로젝트다. 녹화로 확인한 방법(LLM 없음):

```bash
./gradlew :agent:harnessClasspath :app:installDist
CP="--legacy-cp @agent/build/harness/legacy.cp --target-cp @agent/build/harness/target.cp --junit-cp @agent/build/harness/junit.cp"
app/build/install/sysmri/bin/sysmri modernize xscr:/xscreens/ACC/ACC0102.xml --src benchmark \
  --generated agent/src/test/resources/replay/bnkacc0102 --out build/mvn-check $CP --channel-cp @agent/build/harness/channel.cp
(cd build/mvn-check/attempt-3/generated && mvn test && mvn package -DskipTests)
```

| 날짜 | 거래 | 결과 |
| --- | --- | --- |
| 2026-11-27 | BNKACC0102 계좌 개설(녹화 3차, 실명확인 재생) | `mvn test` 20/20, `mvn package` 성공(Boot 3.4.5) |
| 2026-11-27 | TR0201 이체(녹화 3차, `--tx TR0201 --legacy-prop notice.sender=smsNoticeSender`) | `mvn test` 38/38 |

같은 확인을 에이전트가 하게 하려면 `--build-check`(기본 `mvn -B test`, 바꾸려면 `--build-cmd "mvn -o -B verify"`, D-039):
결과는 `attempt-n/build-check.log` 와 보고서 "빌드 확인", 검증 통과·빌드 실패면 종료 코드 2.

`mvn` 은 Maven Central 에 닿아야 한다(429 면 잠시 뒤 다시). 앱 실행(`spring-boot:run`)은 운영 DB 설정·포트 어댑터가 없어 안 된다 — README 참고.

## 여러 거래를 한 프로젝트로 (D-043, AC-28)

거래마다 `modernize` 를 돌린 뒤(위와 같은 인자, 계좌 조회는 `jsp:/WEB-INF/jsp/account/accountList.jsp` + `replay/ac0101`):

```bash
app/build/install/sysmri/bin/sysmri assemble --from build/ac0101,build/tr0201,build/acc0102 --out build/bank-modern --artifact bank-modern
(cd build/bank-modern && mvn test && mvn -Poracle package -DskipTests)
```

| 날짜 | 거래 | 결과 |
| --- | --- | --- |
| 2026-11-27 | AC0101·TR0201·BNKACC0102(녹화) | 실행 클래스 `com.bank.modern.BankModernApplication` 하나, `mvn test` 67/67(9·38·20, 한 JVM), `-Poracle` jar 에 ojdbc11 23.5 |

같은 원본 포트(예: 두 거래가 모두 `NoticeSender`)는 `com.bank.modern.port.NoticeSender` 하나로 옮겨진다 — 벤치 테스트
`ProjectAssemblyBenchmarkTest` 가 이체를 다른 패키지로 복제해 확인한다(벤치 거래끼리는 같은 포트를 안 쓴다).

## 공통 DAO·VO 합치기 (D-061)

거래마다 똑같이 생성된 Repository·record·예외 등은 모을 때 `com.bank.modern.common` 타입 하나로 옮겨진다(CLI `공통 타입:` 줄, README `## 공통 타입`).
벤치 거래끼리는 같은 DAO·VO 가 없어, 전 과정 데모 뒤 이체를 다른 패키지로 복제해 넷을 모으고 실제 Maven 으로 돌린다:

```bash
bash docs/verification/agent-demo/run.sh build/agent-demo     # 거래 셋 산출물
bash docs/verification/common-types.sh build/agent-demo       # + TR0201B 복제 → 07-common/app 에서 mvn test
```

| 날짜 | 거래 | 결과 |
| --- | --- | --- |
| 2026-11-28 | AC0101·TR0201·TR0201B·BNKACC0102(녹화) | 공통 타입 넷(TransferException·Repository·Request·Result ← TR0201, TR0201B), 서비스·컨트롤러는 거래마다, `mvn test` 105/105 |

## 생성 때 공통 타입 쓰게 하기 (D-062)

`modernize --common <모은 프로젝트>` 면 공통 타입 원문이 브리프에 실리고, 생성 코드가 import 한 것은 에이전트가 원문 그대로 넣는다. 위 07-common/app 에 셋째 이체
(TR0201C — 공통 넷을 지우고 import 만 한 녹화 판)를 생성하고 더해 실제 Maven 으로 돌린다:

```bash
bash docs/verification/common-reuse.sh build/agent-demo       # 08-reuse/: 생성 프로젝트 mvn test → assemble --into → mvn test
```

| 날짜 | 거래 | 결과 |
| --- | --- | --- |
| 2026-11-28 | TR0201C(공통 넷 import) | 1차 통과 38/38, 생성 프로젝트 혼자 `mvn test` 38/38, 더하면 새 공통 파일 없이 사용자 셋, 다섯 거래 `mvn test` 143/143 |

## 거래 더하기·운영 어댑터 (D-045·D-044, AC-29)

```bash
app/build/install/sysmri/bin/sysmri assemble --from build/ac0101,build/tr0201 --out build/bank-modern --artifact bank-modern
app/build/install/sysmri/bin/sysmri assemble --into build/bank-modern --from build/acc0102          # 거래 더하기
app/build/install/sysmri/bin/sysmri adapt RealNameVerifier --project build/bank-modern --src benchmark \
  --generated agent/src/test/resources/replay/adapter-realname --out build/adapt-rn $CP              # 원본 어댑터 옮기기
(cd build/bank-modern && mvn test)
```

| 날짜 | 내용 | 결과 |
| --- | --- | --- |
| 2026-11-27 | 2거래 모은 뒤 BNKACC0102 더하기 | 3거래를 한 번에 모은 폴더와 `diff -r` 같음 |
| 2026-11-27 | 실명확인 어댑터(녹화 2차, 케이스 9 = 거래 기록 6 + 경계 3) | 1차 7/9(null·"" 오류) → 2차 9/9, 어댑터 JUnit 9/9, `mvn test` 76/76(9·38·20·9) |

SMS 알림(`adapt NoticeSender --impl SmsNoticeSender`, 녹화 `adapter-sms`)은 공통 포트 `com.bank.modern.port.NoticeSender` 를 구현하므로
벤치 테스트 `PortAdapterBenchmarkTest`(이체 복제를 더해 포트를 합친 프로젝트)에서 확인한다.

## 운영 datasource 틀 (D-042)

생성 폴더의 `application-prod.properties` 는 환경 변수만 읽는다. Oracle 없이 배선만 본 방법(H2 를 테스트 클래스패스에서 빌림):

```bash
B=$PWD/benchmark/bank-core/db
SYSMRI_DB_URL="jdbc:h2:mem:prod;MODE=Oracle;DB_CLOSE_DELAY=-1;INIT=RUNSCRIPT FROM '$B/schema.sql'\;RUNSCRIPT FROM '$B/seed.sql'" \
SYSMRI_DB_USERNAME=sa SYSMRI_DB_PASSWORD= \
  mvn spring-boot:run -Dspring-boot.run.profiles=prod -Dspring-boot.run.useTestClasspath=true   # AC0101 생성 폴더에서
curl 'localhost:8080/api/v1/accounts?custNo=C000000001'
```

2026-11-27: prod 프로필 활성·HikariCP `modern-pool` 연결·시드 계좌 목록 응답 확인. 포트가 있는 거래(이체·계좌 개설)는 운영 어댑터 빈이 있어야 뜬다.

### 어댑터가 다 붙은 모은 프로젝트 (D-046)

거래 셋을 모으고(위 "여러 거래") 실명확인·SMS 어댑터를 붙인 뒤(SMS 는 포트를 합치지 않은 이 프로젝트용 녹화 `replay/adapter-sms-tr0201`)
같은 H2 URL 에 계좌 개설 시드(`;RUNSCRIPT FROM '$B/cases/BNKACC0102.seed.sql'`)를 더해 모은 폴더에서 `spring-boot:run`:

| 요청 | 응답 |
| --- | --- |
| `GET /api/v1/accounts?custNo=C000000001` | 200, 시드 계좌 3건 |
| `POST /api/transfers` 정상 / 잔액 부족 | 200 `{"trnSeq":1,"fee":500,"balance":1489500}` / 422 `{"errCode":"E1003",…}` |
| `POST /api/accounts` 정상 / 실명 불일치(끝자리 9)·확인 불가(8) | 200 `{"acctNo":"11000000000101",…}` / 422 `{"errCode":"E3002",…}` |
| 잘못된 JSON | 400 |

`mvn test` 87/87(거래 9·38·20 + 어댑터 9·11). 업무 오류는 처음엔 코드 없이 500 이었다 → 실행 클래스의 `TxErrors`(D-046).
