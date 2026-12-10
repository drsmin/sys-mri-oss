# 옛 채널 호환 입구 `/tx.do`·MCI `/mci.do`·TCP 전문 검증 (D-048·050)

옛 채널(`benchmark/bank-channel`, 바꾸지 않음)·MCI 허브가 거래 게이트웨이·MCI 백엔드 주소만 새 백엔드로 돌려도 원본과 같은 응답을 받는지 본다.
MCI 허브는 받은 것을 그대로 넘기므로 허브 자리에 백엔드 주소(`mci.hub.url=…/mci.do`, `mci.tcp.port`)를 바로 준다.

```bash
./gradlew :agent:harnessClasspath :app:installDist
bash docs/verification/compat-tx/prepare.sh build/compat-tx     # 녹화로 AC0101·TR0201·BNKTRH0301·BNKACC0102 통과 → 모으기 → SMS·실명확인 어댑터 → mvn test·package
bash build/compat-tx/tools/compare.sh                            # 요청마다 "같음/다름", 끝에 DB
```

| 쪽 | 옛 채널이 부르는 곳 | 그 뒤 |
| --- | --- | --- |
| 전 | 원본 백엔드 `core-a`(bank-core 그대로, 내장 Tomcat 9) | DB `before` |
| 후 | 새 백엔드 `app` 의 `LegacyTxGateway` `/tx.do`·`LegacyMciGateway` `/mci.do`·`LegacyMciTcpListener`(17005) | 옮긴 거래는 새 서비스, 안 옮긴 AC0103 은 `sysmri.compat.legacy-url` 로, 모르는 TCP 인터페이스는 `sysmri.compat.legacy-mci-tcp` 로 원본 둘째 벌 `core-b` — 둘 다 DB `after` |

옛 채널엔 원본 VO 공유 jar(`bank-vo.jar`, D-031 의 공유 클래스)를 넣는다. 원본 백엔드는 벤치 iBATIS 설정에 연결이 없어, 에이전트 원본 실행기(D-028)와
같은 묶음(EXTERNAL + `TransactionAwareDataSourceProxy`)을 후처리기 빈 `IbatisSpringTx` 로 더한다(원본 파일은 그대로).

## 결과 (2026-11-27) — 16/16 같음

| 요청 | 거치는 것 | 결과 |
| --- | --- | --- |
| 화면 `GET /account/list.do?custNo=C000000001`·`C000000003`(계좌 없음)·고객번호 없음 | 채널 TxClient → AC0101 → JSP | 같음 200 ×3 |
| 화면 `POST /account/balance.do` | AC0103 → 후: 원본으로 넘김 | 같음 200 |
| `/tx.do` AC0101 `C000000002`·공백 | 응답 `HashMap{data=ArrayList[AccountVO{… balance=Long}], errCode}` | 같음 ×2 |
| `/tx.do` TR0201 정상·잔액 딱 맞음·잔액 부족 E1003·같은 계좌 E1002·해지 계좌 E1005 | `HashMap{data=HashMap{balance,fee,trnSeq=Long}}` / 업무 오류 200 + errCode·errMsg | 같음 ×5 |
| `/tx.do` 없는 거래코드·헤더 없음 | E9001 | 같음 ×2 |
| 이체 뒤 화면 계좌 목록·잔액(넘긴 원본이 새 백엔드가 쓴 DB 를 읽음) | | 같음 ×2 |
| 끝난 뒤 `TB_ACCOUNT`·`TB_TRANSFER_HIST`(시각 가림) | | 같음 |

**모양을 지우면:** `AC0101.json` 의 `data` 를 `{"kind":"null"}` 로 바꾸면 화면은 그대로 같고(JSP EL 은 맵도 읽는다) `/tx.do` 응답이
`HashMap` ↔ `AccountVO` 로 달라 1건 다름 — 화면 비교만으로는 못 잡는 차이다.

## MCI 를 더한 결과 (2026-11-27, D-050) — 30/30 같음

| 요청 | 거치는 것 | 결과 |
| --- | --- | --- |
| `/mci.do` BNKTRH0301 계좌·기간·내역 없음 | 응답 `HashMap{body=ArrayList[TransferVO{amount=Long…}], rspCode}` — 원본 VO 쌍둥이 | 같음 ×3 |
| `/mci.do` BNKTRH0301 계좌번호 공백(E2001) | 원본 어댑터는 예외를 안 잡아 500 | 같음 (첫 판은 **422** — 아래) |
| `/mci.do` 모르는 인터페이스 | 후: 원본 `core-b` 로 넘김 → 원본도 500 | 같음 |
| 화면 `POST /xsvc/account/open.do` 개설·빈 계좌명·없는 고객·실명 불일치 | 채널 MciTcpClient → TCP 전문 → 응답 ACC0102R 을 채널이 자름 | 같음 ×4 |
| TCP 전문 그대로 개설·빈 칸·개별부 모자람·모르는 인터페이스 | 헤더 되돌림·응답코드 00/99·응답 레이아웃 | 같음 ×4 |
| 개설·이체 뒤 `/mci.do`·화면·DB(계좌 둘 늘어남) | | 같음 |

개설 일시(실행 시각 14자리)는 가린다. **첫 판에서 잡은 것:** MCI HTTP 업무 오류가 새 앱의 업무 오류 처리(D-046 `TxErrors`)에 걸려 422 로 나갔다 —
원본 어댑터는 500. 호환 입구가 업무 오류를 코드 없는 예외로 싸서 던지게 고쳤다(벤치 테스트로는 못 보는 차이).

**2026-11-27 더함(D-052):** 직접 직렬화(`writeObject`·`Externalizable` 등) 원본 VO 는 쌍둥이에 원본 직렬화 메서드를 그대로 옮기고, 원본 실행에서 둔
직렬화 바이트를 쌍둥이로 읽어 필드를 옮겨 다시 쓴 바이트가 같은지 본다(기본 직렬화 쌍둥이도 같은 확인 — 다르면 호환 정보 `warnings`). 벤치 VO 는
모두 기본 직렬화라 이 검증의 결과(30/30)는 그대로이고, 직접 직렬화는 단위 테스트(`WireShapeTest`)로 본다. 거래 하나뿐인 생성 프로젝트에도
`<거래 패키지>.compat` 입구가 들어간다(모을 때는 빠지고 공통 상위에 하나).

**아직:** 직렬화 메서드가 부르는 같은 클래스 도우미 옮기기, 채널이 쓰는 VO 를 그래프에서 확인(공유 jar 가정 줄이기), 허브가 덧붙이는 헤더 흉내.
