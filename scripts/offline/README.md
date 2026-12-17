# SYS-MRI 내부망 반입본 @TAG@

코드를 그래프로 바꿔 보여 주는 분석 도구 SYS-MRI 를 **인터넷 없이** 돌리는 묶음입니다.
<!--JRE-SPLIT-->
Java 는 **따로 묶음**으로 줍니다(Temurin JRE @JRE@, `sysmri-jre-…zip`). 실행 중에 밖으로 나가는 연결은 없습니다.

**처음 한 번(또는 JRE 판이 바뀔 때만)**: `sysmri-jre-…zip` 을 이 앱 폴더와 **같은 곳**에 풉니다. 그러면 이렇게 됩니다.

```
C:\sysmri\sysmri-jre\                     ← JRE(판이 그대로면 다음 반입 때 다시 받을 필요 없음)
C:\sysmri\sysmri-offline-@TAG@-windows-x64\   ← 앱(새 판은 이 폴더만 바꿈)
```

실행기는 `SYSMRI_JAVA` → 앱 안 `jre\` → 옆 `..\sysmri-jre\` → `JAVA_HOME` → PATH 의 java 순으로 Java 21 을 찾습니다. 지금 깔린 JRE 판은 `sysmri-jre\SYSMRI-JRE-VERSION.txt`.

<!--/JRE-SPLIT-->
<!--JRE-FULL-->
**풀버전**: Java(Temurin JRE @JRE@)가 이 폴더 안 `jre\` 에 들어 있습니다. Java 를 따로 깔거나 다른 묶음을 풀 필요가 없습니다. 실행 중에 밖으로 나가는 연결은 없습니다.

실행기는 `SYSMRI_JAVA` → 앱 안 `jre\` → 옆 `..\sysmri-jre\` → `JAVA_HOME` → PATH 순으로 찾으므로 이 `jre\` 가 쓰입니다. 판은 `jre\SYSMRI-JRE-VERSION.txt`. 다음 업데이트는 JRE 없는 앱 묶음만 받아 이 `jre` 폴더를 옮겨 넣거나 `..\sysmri-jre` 로 두면 됩니다.

<!--/JRE-FULL-->
## 1. 바로 해 보기 (5분)

| PC | 할 일 |
| --- | --- |
| 윈도우 | 압축을 풀고 `start.cmd` 를 두 번 누릅니다. 브라우저가 **실행 화면** `http://127.0.0.1:7300/#/run` 을 엽니다. |
| 리눅스 | `tar xzf …linux-x64.tar.gz && cd sysmri-offline-*/ && ./start.sh` (브라우저가 안 뜨면 위 주소를 직접 엽니다) |

**실행 화면(명령어 없이)**: ① 소스 폴더 고르기(찾아보기·최근 경로) → ② 옵션 체크(git 이력·익명화·지난 분석 비교·기준/CVE/실측 파일)
→ ③ 저장할 결과(결과서 PDF·엑셀·HTML, 취약점·코드 보안·개인정보·SQL·배치·인프라·품질·규모·작업 지시서 파일) → ④ (선택) LLM SQL 개선 제안
→ **분석 시작**. 진행 단계·로그가 보이고, 분석이 끝나면 "웹 화면에서 보기"로 바로 열립니다. 결과 파일은 화면에서 내려받거나 "결과 폴더 열기".
처음 해 볼 때는 찾아보기의 📌 `sample` 폴더(같이 든 **가상 은행 앱**, 실제 코드 아님)를 고릅니다.
결과는 앱 폴더 옆 `sysmri-work\<시스템>\`(스냅샷 `.db`·`results\<날짜>\`)에 남아, 다시 띄워도 — **새 판 앱 폴더로 바꿔도** — 그대로 열립니다(바꾸려면 `set SYSMRI_WORK=…`). 같은 시스템을 다시 분석하면 "지난 분석 대비"가 붙습니다.
각 단계의 "명령"을 펼치면 같은 일을 하는 `sysmri` 명령줄이 보입니다(자동 실행 스크립트를 짤 때 그대로 씁니다).
끝낼 때는 검은 창을 닫거나 Ctrl+C. 포트를 바꾸려면 `set SYSMRI_UI_PORT=7310` 뒤 `start.cmd`.

## 2. 명령줄로 쓰기(예전 방식)

```
start.cmd D:\src\내앱            (윈도우)       ./start.sh /src/내앱        (리눅스)   ← 바로 분석해 웹 화면(+ /mcp)
start.cmd D:\src\내앱 7400       ← 포트를 바꿀 때
```

명령 줄 도구는 `sysmri.cmd`(윈도우) · `./sysmri.sh`(리눅스) 입니다. 자주 쓰는 것:

```
sysmri.cmd help                                         전체 명령
sysmri.cmd analyze D:\src\내앱 --out 내앱.db              분석해 스냅샷 저장(다음부터 빠르게 열기)
sysmri.cmd server --db 내앱.db                           저장한 스냅샷으로 웹 + MCP(/mcp) 열기
sysmri.cmd mri-report --db 내앱.db --out 결과서.pdf        시스템 분석 결과서(PDF·html·xlsx·md)
sysmri.cmd vulns --db 내앱.db                            라이브러리 알려진 취약점(CVE)
sysmri.cmd sast --db 내앱.db                             코드 보안 점검
```

**기여도·담당 탭**은 분석할 폴더가 git 저장소(작업 트리)이면 띄울 때 저절로 채워집니다. 이 PC 에 **git 이 있어야** 합니다
(명령창 `git --version`). PATH 에 없으면 `set SYSMRI_GIT=C:\Program Files\Git\cmd\git.exe` 처럼 지정합니다.
git 이 없는 PC 는 git 있는 PC 에서 `sysmri.cmd contrib --src D:\src\내앱 --save-history 이력.txt` 로 만든 파일을
`sysmri.cmd server --src D:\src\내앱 --git-history 이력.txt` 로 줍니다. 큰 저장소는 이력 모으기에 몇 분 걸리며, 끄려면 `--no-git`.
모으지 못하면 서버는 그대로 뜨고 탭에 까닭이 나옵니다. 결과서(PDF)의 "담당자·지식 분포" 장도 같은 이력으로 들어갑니다.
저장한 스냅샷(`--db 내앱.db`)으로 띄우거나 결과서를 낼 때는 원문 폴더를 모르니 `--git D:\src\내앱` 을 함께 줍니다.

**외부 보안 점검 도구 결과 합치기**: 스패로우·소나큐브·Semgrep 같은 도구 결과를 코드 보안 소견에 겹칩니다.
같은 곳을 sys-mri 규칙과 도구가 함께 짚으면 한 줄로 묶고, 도구만 낸 것은 "도구" 칸에 이름을 붙여 따로 싣습니다.

```
sysmri.cmd analyze D:\src\내앱 --out 내앱.db --sarif 결과.sarif           SARIF(Semgrep·SpotBugs·스패로우 SARIF 내보내기)
sysmri.cmd analyze D:\src\내앱 --out 내앱.db --sarif sonar-issues.json     소나큐브 api/issues/search·api/hotspots/search 응답
sysmri.cmd analyze D:\src\내앱 --out 내앱.db --sarif 스패로우.csv           SARIF 가 없으면 CSV(머리 tool,file,line,rule,cwe,level,message)
sysmri.cmd analyze D:\src\내앱 --out 내앱.db --spotbugs auto               같이 든 SpotBugs + FindSecBugs(컴파일된 target\classes 필요)
```

SpotBugs 엔진은 `lib\spotbugs\`(LGPL-2.1, 앱과 따로 실행)에 있습니다. 대응하지 못한 도구 규칙은 기준 파일에
`sast.map.<도구 규칙 id> = sql.injection`(버리려면 `= off`)으로 맞춥니다.

웹 화면 오른쪽 위에서 **한/영 전환**과 **밝게/어둡게**를 고를 수 있습니다.

## 3. 같이 든 데이터

| 파일 | 내용 | 바꾸려면 |
| --- | --- | --- |
| `data/sysmri-vuln.tsv.gz` | OSV 취약점 번들(Maven·npm·PyPI·Packagist). 기준일은 `BUILD-INFO.txt` | 새 반입본을 받거나 환경 변수 `SYSMRI_VULN` |
| `data/sysmri-bom.txt.gz` | Spring Boot 1.5~3.5 BOM 관리 버전 표(버전 없는 의존성 CVE 대조) | `SYSMRI_BOMS` |
| `fonts/NanumGothic-*.ttf` | 결과서 PDF 한글 글꼴(윈도우는 맑은 고딕 먼저) | `SYSMRI_FONT=a.ttf,b.ttf` |
| `sample/` | 가상 은행 앱(시험용) | — |

은행이 받아들인 CVE 예외 목록은 `--vuln-exceptions 예외.tsv`(또는 `SYSMRI_VULN_EXCEPTIONS`)로 겹칩니다.
사내 Maven 저장소가 있으면 pom 없는 jar 도 `sysmri jar-hashes`·`jarhash-bundle --repo` 로 맞출 수 있습니다(`help` 참고).

## 4. 다른 사람이 같이 보려면 (서버 · 로그인)

기본은 **이 PC 에서만**(127.0.0.1) 열립니다. 팀이 같이 보려면 계정 파일을 만들고 바깥에 엽니다.

```
sysmri.cmd users add --users users.txt --id hong --role viewer      (비밀번호는 두 번 입력)
sysmri.cmd server --db 내앱.db --host 0.0.0.0 --users users.txt --token <MCP 토큰>
```

서버에 오래 올려 둘 때는 `server/` 의 앱·의존 jar 묶음 안내(`SERVER.md`)를 봅니다.

## 5. 메모리 · 안 될 때

- 큰 시스템은 메모리를 늘립니다: `set SYSMRI_JAVA_OPTS=-Xmx4g` 후 `start.cmd`(윈도우) · `SYSMRI_JAVA_OPTS=-Xmx4g ./start.sh`(리눅스).
  실행 화면이 띄우는 분석에도 그대로 넘어갑니다. 기본 힙은 PC 메모리의 1/4 입니다(예전 `JAVA_OPTS` 도 되지만 `SYSMRI_JAVA_OPTS` 가 이깁니다).
- 빌드 결과물 폴더(`build`·`target`·`out`·`dist`)는 읽지 않고, 48MB 넘는 글 파일(덤프 SQL·묶은 JS 등)도 건너뜁니다. 건너뛴 곳은 분석 로그의
  "알림: 건너뛴 곳" 줄에 나옵니다. 폴더까지 보려면 `--include-build-dirs`. jar·war·zip 은 크기와 상관없이 필요한 부분만 읽습니다.
- 포트가 쓰이고 있으면 다른 포트(두 번째 인자).
- 결과서 PDF 의 한글이 네모(□)로 나오면 `SYSMRI_FONT` 로 글꼴 파일을 지정합니다.
- 경로에 공백이 있어도 되지만, 압축은 **짧은 경로**(예: `C:\sysmri`)에 푸는 것이 좋습니다.
- LLM 기능(현대화 생성·SQL 개선 제안·에이전트 평가 판정)은 꺼져 있습니다. 사내 OpenAI 형식 서버(게이트웨이·vLLM·Ollama 등)가 있으면
  `--llm openai --llm-model <모델명>` 과 `OPENAI_BASE_URL`(서버의 `/v1` 주소)·`OPENAI_API_KEY`(키가 없는 내부 서버면 생략) 로 켭니다.
  예전 이름 `--llm openrouter` + `OPENROUTER_BASE_URL`·`OPENROUTER_API_KEY` 도 그대로 됩니다.

만든 커밋 @COMMIT@ · 라이선스 `LICENSES.csv` · 빌드 정보 `BUILD-INFO.txt`
