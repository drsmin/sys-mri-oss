# 원본 JNDI 데이터소스 옮기기 실행 확인 (D-067)

벤치 원본(bank-core)은 commons-dbcp 라 생성물이 바뀌지 않는다. 그래서 bank-core 리소스를 **JNDI 판**(dbcp 빈 → `<jee:jndi-lookup id="dataSource"
jndi-name="${jdbc.jndi}"/>`, WAS 풀은 원본 `META-INF/context.xml` 자원 `jdbc/bankDS` maxTotal=25 등)으로 바꾼 사본을 읽어, 에이전트 코드(`LegacyJndi`)로
모은 프로젝트(agent-demo ④)의 운영 설정·context.xml 을 다시 쓰고 `mvn -Pwar package` 한 war 하나를 세 번 띄운다.

```bash
bash docs/verification/agent-demo/run.sh build/agent-demo            # ④ 모은 프로젝트
TH=$(bash docs/verification/war-tomcat10/tomcat.sh fetch build/tomcat)
bash docs/verification/jndi-war/check.sh build/agent-demo/04-assemble/app "$TH" build/jndi-war
```

## 결과 (2026-11-28)

| 띄운 방식 | 설정 | 결과 |
| --- | --- | --- |
| java -jar 판(내장 Tomcat) | prod · `SYSMRI_DB_JNDI=false` · `SYSMRI_DB_URL` | 200, 시드 계좌(Hikari 풀 25) |
| java -jar 판 | prod(JNDI 켬) | 기동 실패 `Failed to look up JNDI DataSource with name 'java:comp/env/jdbc/bankDS'` — 내장 Tomcat 에 JNDI 가 없다(예상) |
| Tomcat 10.1 war | prod(JNDI 켬) · 생성한 context.xml · `-Djndi.bankDS.url` · H2 는 WAS lib | 200, `modern-pool - Start completed`(Hikari JNDI 팩터리) |

응답 본문은 jar-off 와 Tomcat 이 같다. 운영 설정에 접속 주소·계정·비밀번호(`bank-db.internal`·`vbank_app`·`changeit`)는 옮기지 않았다.
