package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.analysis.AnalysisReport;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.query.Change;
import io.github.drsmin.sysmri.core.query.ChangeImpact;
import io.github.drsmin.sysmri.core.query.ChangeImpactQuery;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.ImpactResult;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.query.ResultMaps;
import io.github.drsmin.sysmri.core.query.TraceResult;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotSystems;
import io.github.drsmin.sysmri.core.store.GraphStore;
import io.github.drsmin.sysmri.core.store.GraphStores;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import io.github.drsmin.sysmri.core.store.StoreException;
import io.github.drsmin.sysmri.mcp.Json;
import io.github.drsmin.sysmri.mcp.McpHttpHandler;
import io.github.drsmin.sysmri.mcp.McpHttpServer;
import io.github.drsmin.sysmri.mcp.McpServer;
import io.github.drsmin.sysmri.mcp.ResponseBudget;
import io.github.drsmin.sysmri.mcp.tools.SysmriTools;
import io.github.drsmin.sysmri.web.RawEndpoint;
import io.github.drsmin.sysmri.web.WebServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * {@code sysmri} 명령줄(FR-60·63, UC-3). 질의는 core({@link GraphQuery}·{@link ChangeImpactQuery})를 감싸기만
 * 한다. 언어 플러그인과 저장소는 ServiceLoader 로 찾는다(app 은 그 구현을 모른다).
 */
public final class SysmriCli {

  static final String USAGE =
      """
      사용: sysmri <명령> [인자] [옵션]
        analyze <소스 경로> [--out <파일.db>] [--system <id>] [--snapshot <id>]
            분석하고 요약을 보인다. --out 이면 SQLite 스냅샷으로 저장한다.
        impact <대상> (--src <경로> | --db <파일.db>) [--kinds ENTRYPOINT,FUNCTION]
            대상을 바꾸면 영향받는 노드. 대상: 노드 id(table:TB_X, java:a.B#m) 또는 column:TB_X.COL
        trace <진입점> (--src | --db)           진입점(화면·URL)에서 테이블까지 경로와 CRUD
        paths <출발> <도착> (--src | --db)      두 노드 사이 경로
        change-impact <변경>… (--src | --db)    변경(column:…, method:<id>, file:<경로>)의 영향 화면·거래·테이블·함께 고칠 코드
        impact-report [<변경>…] [--changes <목록 파일>] [--base <커밋> [--head <커밋>] [--repo <git 폴더>]] (--src | --db)
                [--format text|md|html|xlsx|json] [--out <파일>] [--title <제목>]
            변경 영향도 리포트(심의용): 영향 화면·거래(패턴)·MCI·테이블 CRUD·함께 고칠 코드·테스트 대상(위험도 순)·경고.
            변경: column:TB.COL · table:TB · method:<id>|Class#method · url:/a.do · tx:AC0101 · file:<경로>.
            --base 만 주면 작업 트리와 비교. 그래프는 head 시점이어야 줄이 맞는다(--src 가 작업 트리면 그대로)
        crud-matrix (--src | --db) [--format text|csv|md|html|xlsx|json] [--rows screens|transactions] [--out <파일>]
            화면·거래 × 테이블 CRUD 매트릭스(컬럼 단위는 json·xlsx·md 의 "컬럼 CRUD")
        patterns (--src | --db)                 거래 패턴별 거래 수·일치율·미분류·비정형 비율
        transaction <진입점> (--src | --db)     거래 하나의 단계·분류 패턴·일치율·어긋난 단계
        review-queue (--src | --db) [--threshold 80]   검토 대기열(미분류·필수 단계 누락·저일치)
        review approve <진입점> --rules-out <f> --why <사유> [--pattern P01] [--by 이름]   어긋난 흐름을 허용 변형으로
        review except <진입점> --rules-out <f> --why <사유> [--by]                       의도된 비정형으로 표시
        review register <패턴id> --stages "A > B > C" --rules-out <f> --why <사유> [--name --group --by]
            패턴 명령 공통: --rules 공통.rules,시스템.rules (기본 묶음 위에 겹침). --rules-out 파일도 읽는다
        stack (--src | --db) [--category DBMS] [--eol 은행.tsv] [--limit 3]
            기술 스택(언어·프레임워크·DBMS·미들웨어·화면·라이브러리)과 근거 파일:줄, 알려진 EOL·취약 버전 표시
        vuln-bundle --osv <all.zip|폴더|json>,… --out <sysmri-vuln.tsv.gz> [--ecosystems Maven,npm] [--built 날짜] [--src <경로> | --db <파일.db>]
            오프라인 취약점 번들(D-066). 인터넷 되는 곳에서 OSV 덤프(osv-vulnerabilities.storage.googleapis.com/<생태계>/all.zip)를
            받아 번들 하나로 만든다. 머리말에 데이터 기준일(as-of)·만든 날·출처 건수. --src/--db 를 주면 그 시스템 패키지만 담는다
        vulns (--src | --db) [--vuln <번들>,…] [--severity HIGH] [--q CVE-…|좌표 일부] [--json]
            번들과 맞은 취약점(심각도 순): CVE·심각도·좌표·버전·고친 버전·근거 파일:줄. 번들은 --vuln 또는 환경 변수 SYSMRI_VULN.
            stack·mri-report·mcp·serve 도 --vuln(또는 SYSMRI_VULN)이 있으면 취약점을 스택 판정·결과서·웹·MCP 에 싣는다
        vuln-diff (--src | --db) --vuln <이번 번들> --vuln-prev <지난 번들> [--severity HIGH] [--q …] [--json]
            번들 두 판 비교(D-068): 같은 시스템을 두 번들로 맞춰 새로 걸림·바뀜(심각도·고친 버전)·해소와 사유. 정기 반입 보고용.
            지난 번들은 환경 변수 SYSMRI_VULN_PREV 로도. mri-report·mcp·serve 에 주면 결과서 절·MCP·웹 "지난 번들 대비"에 싣는다
        gitlab-authors --gitlab <URL> --project <그룹/프로젝트> --src <저장소> --out <작성자표.txt> [--token-env GITLAB_TOKEN] — MR 스쿼시 작성자 표(D-140)
        jar-hashes (--src | --db) [--all] [--out <해시 목록.txt>]
            pom.properties 없이 이름만 보이는 jar(groupId 추정)의 SHA-1 목록(D-069). --all 이면 jar 전부. 이 목록을 반출해 아래로 표를 만든다
        jarhash-bundle (--repo <Maven 저장소 폴더>,… | --central [--central-url URL]) [--hashes <해시 목록>] --out <sysmri-jarhash.tsv>
            jar SHA-1 → groupId:artifactId:version 대응표. --repo 는 사내 저장소(~/.m2/repository·Nexus 사본)를 걸어서, --central 은
            인터넷 PC 에서 Maven Central 검색으로(--hashes 필수). 모든 명령이 --jar-hashes <표>(또는 SYSMRI_JAR_HASHES)로 좌표를 정확히 맞춘다
        bom-bundle (--src | --db | --bom g:a:v,…) (--repo <Maven 저장소 폴더>,… | --central [--central-url URL]) --out <sysmri-bom.txt>
            BOM 관리 버전 표(D-094): Boot 부모·spring-boot-dependencies·Spring Cloud 등 BOM 이 고정하는 버전과 스타터가 끌어오는 라이브러리.
            --src 면 그 시스템이 쓰는 BOM 만. 모든 명령이 --boms <표>(또는 SYSMRI_BOMS)로 버전 없는 의존성·안 적힌 라이브러리까지 CVE 에 맞춘다
            예외 목록(D-070): --vuln-exceptions <은행.tsv>(또는 SYSMRI_VULN_EXCEPTIONS) — 칸 "공지 대상 만료일 승인자 사유". 유효한 예외는
            판정·소견에서 빠지고 "예외 처리됨"으로 따로, 만료되면 다시 보인다. 만료 판정 기준일은 --date(기본 오늘)
            대상 뒤 [모듈,…] 이면 그 모듈(경로 앞부분, 루트는 .) 근거만 가린다(D-080). 예: npm:jquery@1.8.3[bank-batch]
            만료 임박(D-080): --criteria 의 vuln.expiring.days(기본 30)일 안 만료를 vulns·결과서 소견·웹 배지·MCP 에 싣는다.
            vulns·mri-report 에 --fail-on-expiring 을 주면 임박하거나 이미 만료된 예외가 있을 때 종료 코드 3(정기 실행 스크립트용)
        difficulty [<진입점>] (--src | --db) [--weights 은행.weights] [--scope transaction|module] [--order easy|hard]
                [--format text|md|html|xlsx|csv|json] [--out <파일>]
            현대화 난이도(0~100): 거래·모듈 점수, 구성 요소(복잡도·비정형·의존성·기술 부채)와 근거, 현대화 순서(쉬운 것부터).
            진입점을 주면 그 거래의 항목별 근거. 가중치는 core 기본값 위에 --weights 파일을 겹친다(형식은 기본값 파일 주석)
        asis-record [<진입점>] (--src <경로> | --db <파일.db> --root <분석 루트>) --out <기록 폴더> --legacy-cp @agent/build/harness/legacy.cp
                [--tx <거래코드>] [--legacy-prop 이름=값,…] [--cases <업무 케이스.tsv>] [--seed <시드.sql>]
            AS-IS 기준 TO-BE 검증(D-096) ① 원본 거래를 그대로 돌려 케이스 결과를 기록한다(LLM 없음): record.json + 매핑 초안 mapping.properties
            REST 백엔드면 api:/경로 (또는 거래코드 거래가 없을 때 저절로, --api) — 원본 Boot 2 + MyBatis 3 를 MockMvc 로 돌려 HTTP 응답을 기록하고
            응답 봉투(오류 코드·data 자리)를 추정해 초안에 적는다(D-097). --legacy-cp @agent/build/harness/api-legacy.cp · [--schema <db/schema.sql>]
        asis-tests <진입점>[,…] (--src <경로> | --db <파일.db> --root <분석 루트>) --project <지금 모듈> --out <폴더> --legacy-cp <원본 라이브러리>
                [--junit 4|5] [--test-package sysmri.asis] [--run --junit-cp @agent/build/harness/junit.cp] (asis-record 의 --tx·--legacy-prop·--cases·--seed·--schema 도)
            지금(AS-IS) 코드에 회귀 테스트(D-098): 원본을 돌려 기록한 결과를 기대값으로, 레거시 모듈 src/test 에 거래별 JUnit(케이스마다 @Test,
            Java 8 문법)과 원본 실행기·비교 규칙·자료(H2 스키마·시드·cases.json)를 넣는다 — mvn test 한 번이 운영 DB 없이 지금 코드를 그대로 돌려 맞춘다.
            JUnit 판은 pom 에서 고른다(Jupiter·Boot 테스트 스타터면 5). 빠진 테스트 의존성(H2 등)은 알린다. --out 에 거래별 record.json 도(TO-BE 검증에 그대로)
        tobe-tests --record <기록 폴더>[,…] [--mappings <폴더>] --project <TO-BE 프로젝트> --tobe-cp <TO-BE 클래스·라이브러리>
                [--run --junit-cp @agent/build/harness/junit.cp --out <폴더>]
            ② 사람이 짠 TO-BE 에 거래별 JUnit(@SpringBootTest, 케이스마다 @Test) 을 쓴다. 매핑의 tobe.call 이면 빈 메서드,
            tobe.http 면 MockMvc(REST 기록은 비우면 AS-IS 경로). --mappings 면 그 안 <거래코드 또는 API 이름>.mapping.properties. --run 이면 report.md
        tobe-replay --record <기록 폴더>[,…] [--mappings <폴더>] --base-url http://localhost:8080 --out <폴더> [--db-url <TO-BE 가 쓰는 H2 주소> --db-cp <H2 jar>]
            ③ 실행 중인 TO-BE 서버 컨트롤러(tobe.http)에 케이스를 dummy 거래로 날려 AS-IS 응답과 비교. 검증 DB 를 주면 케이스마다 초기화·테이블 차이
        asis-openapi --record <기록 폴더>[,…] [--mappings <폴더>] [--server http://localhost:8080] --out <폴더>
            ④ 스웨거 없는 AS-IS 용 명세: 기록 케이스를 예시로 단 openapi.json + swagger.html(Try it out → TO-BE 서버)
        modernize [<진입점>] (--src <경로> | --db <파일.db> --root <분석 루트>) (--generated <폴더> | --llm anthropic|openrouter|openai) --out <폴더>
                [--llm-model claude-opus-5-5] [--llm-effort high] [--llm-max-tokens 64000] [--llm-fallbacks on|off]
                --legacy-cp @agent/build/harness/legacy.cp --target-cp @agent/build/harness/target.cp [--seed <시드.sql>] [--package <base 패키지>] [--max-attempts 3]
                [--tx <거래코드·MCI 인터페이스 ID>] [--cases <업무 케이스.tsv>] [--legacy-prop 이름=값,이름=값] [--channel-cp @agent/build/harness/channel.cp] [--junit-cp @agent/build/harness/junit.cp]
                [--ext-port 이름=port|logic,…] [--agent-config agent.properties] [--build-check [--build-cmd "mvn -B test"]] [--common <모은 프로젝트>] [--was-config <WAS 설정 파일·폴더>,…]
            현대화 에이전트(D-026): 거래를 고르고(없으면 빠른 성과 후보) 원본을 돌려 특성 케이스를 기록한 뒤, --generated 의
            attempt-1/, attempt-2/ … 코드를 컴파일해 같은 DB·입력으로 원본과 비교한다. 산출물: brief.md(생성기에 줄 브리프)·
            golden.json·attempt-n/verify.json·report.md. JDK 로 실행한다(컴파일러 필요).
            --llm 이면 브리프·피드백을 모델에 보내 생성한다(키는 ANTHROPIC_API_KEY, 녹화는 <out>/llm → 다시 돌릴 때 --generated)
            --llm openrouter 는 --llm-model <OpenRouter 모델 id>(필수, 예 qwen/qwen3-coder:free) · 키 OPENROUTER_API_KEY(D-092)
            --llm openai 는 같은 어댑터를 OpenAI 형식 서버(사내 게이트웨이·vLLM·Ollama)로: 주소 OPENAI_BASE_URL(…/v1)·키 OPENAI_API_KEY(내부 서버면 생략 가능, D-135)
            --channel-cp 를 주면 MCI HTTP 응답을 채널 모듈 빌드 + 그 라이브러리로 실제 역직렬화해 본다(없으면 원본 응답 클래스 근사)
            쓰기 거래(D-028)는 거래 뒤 테이블 차이도 비교한다. 화면이 거래코드 여럿을 부르면 --tx, 업무 케이스(잔액 경계·롤백)는
            --cases(없으면 스키마 옆 cases/<거래코드>.tsv), 원본 빈 구성의 실행 환경 값(${notice.sender} 등)은 --legacy-prop
            알림 같은 외부 부작용 포트는 기록용 구현으로 바꿔 호출을 비교한다(D-034). 통과하면 생성 프로젝트에 JUnit 특성 테스트를
            넣고(D-035), --junit-cp 를 주면 그 테스트를 컴파일·실행해 보고서에 싣는다
            포트 자동 판정이 틀리면 --ext-port 로 덮는다(port = 외부 연동, logic = 업무 로직, D-039). --build-check 면 통과한
            생성 폴더에서 빌드 명령(기본 mvn -B test)을 돌려 보고서에 싣고, 실패하면 종료 코드 2
            시스템 공통 설정(port.<이름>=port|logic · legacy.<이름>=값)은 --agent-config 파일, 없으면 스키마 옆 agent.properties
            (D-041). 명령행 값이 앞서고, 파일의 포트 이름은 이번 거래에 없어도 넘어간다
            앱 모듈 밖 WAS 설정(JEUS domain.xml, WebLogic config 폴더, Tomcat conf 등)은 --was-config 또는 파일의 was.config
            (D-072) — 운영 설정의 jndi-name 풀 값을 거기서 찾는다. 접속 주소·계정·비밀번호는 읽지 않는다
            --common 이면 그 모은 프로젝트의 공통 타입(D-061)을 브리프에 싣고, 생성 코드가 import 해 쓴 것은 원문 그대로 넣는다(D-062)
            화면 없는 REST 백엔드(D-093)는 진입점 api:<경로>(또는 --api, 거래코드 거래가 없으면 저절로)로 HTTP 핸들러 하나를 옮긴다(D-095):
            원본 = Spring Boot 2 + MyBatis 3 를 Boot 자동 구성 없이 핸들러·의존 빈·@ControllerAdvice·@Aspect 만 띄워 MockMvc 로 부른다.
            --legacy-cp @agent/build/harness/api-legacy.cp(또는 원본 pom 을 푼 목록) --target-cp @agent/build/harness/api-target.cp
            [--schema <H2 MySQL 모드 DDL>](기본 모듈의 db/schema.sql) · 업무 케이스는 --cases 또는 스키마 옆 cases/<경로 단어>.json
        assemble --from <산출물1>,<산출물2>,… --out <폴더> [--artifact modern-app] [--package <공통 상위 패키지>]
            통과한 거래들(modernize --out 폴더 또는 그 attempt-n/generated)을 한 Maven 프로젝트로 모은다(D-043): pom·실행 클래스·
            운영 설정 하나, 원본이 같은 포트는 공통 패키지 인터페이스 하나로, 거래별 특성 테스트는 그대로. 같은 HTTP 경로·파일 충돌은 거절
        assemble --into <모은 프로젝트> --from <산출물>,… [--replace]
            이미 모은 프로젝트에 거래를 더한다(D-045): 거래 파일·공통 포트·상태·README 만 쓰고 어댑터·손댄 파일은 그대로.
            --replace 면 같은 거래코드를 갈아 끼운다(D-051: 옛 거래 파일을 지우고 새 것을, 거래 포트에 붙은 어댑터는 그 인터페이스가 있어야)
        assemble --into <모은 프로젝트> --drop <거래>,… — 모은 프로젝트에서 거래를 뺀다(D-051): 거래 파일·상태·안 쓰게 된 공통 포트·필요 없어진 호환 입구를 지운다. 남는 거래가 안 쓰는 포트에 어댑터가 붙어 있으면 거절
        adapt <포트> --project <모은 프로젝트> --src <원본 루트> --out <폴더> (--generated <폴더> | --llm anthropic)
              --legacy-cp @… --target-cp @… [--junit-cp @…] [--impl <원본 구현>] [--max-attempts 3]
            외부 연동 포트의 원본 어댑터(SMS·대외계 등)를 모은 프로젝트의 <패키지>.adapter 로 옮긴다(D-044). 거래들이 원본에서
            부른 인자와 문자열 경계값으로 원본 구현·새 어댑터를 불러 견주고, 통과하면 어댑터·JUnit 테스트·상태·README 를 쓴다
        channel-upgrade --module <채널 모듈(OpenRewrite 뒤)> --out <폴더> [--boot 3.4.5] [--package <실행 클래스 패키지>]
              [--check <판정 명령> [--generated <폴더> | --llm anthropic] [--max-attempts 3]]
            교살자로 남는 채널을 Spring Boot 앱으로(D-049): web.xml → 실행 클래스(원본 XML @ImportResource·DispatcherServlet 매핑·
            서블릿/필터/리스너·JNDI 데이터소스), Boot pom(Jasper·JSTL 3), 기본 서블릿, JSON charset 보정. --check 면 출력 폴더에서
            판정(요청마다 같음/다름, 예 docs/verification/channel-boot3/check.sh)을 돌리고 다르면 생성기가 차이를 보고 고친다(D-052).
            기록 <out>/sysmri-repair/, 끝내 다르면 종료 코드 2
        channel-requests (--src <경로> | --db …) [--module <채널 모듈 경로>] [--values <이름=값 파일>] [--charset UTF-8] [--out <tsv>]
            채널 업그레이드 판정에 쓸 화면 요청 목록을 그래프에서 뽑는다(D-053): 핸들러 경로·메서드(화면 폼·Ajax)·파라미터,
            공개 화면·정적 자원, 없는 경로 하나. 줄마다 이름·메서드·경로·본문(TSV), 값 없는 파라미터·덮지 못한 뷰 화면은 # 알림.
            WEB-INF 화면은 뷰 리졸버로 그리는 요청에 잇는다(# 뷰 줄, D-055)
        gateway-cases --src <경로> [--module <게이트웨이 모듈 경로>] [--db-dir <스키마·시드 폴더>] [--out <cases.txt>]
            게이트웨이 업그레이드 판정 사례를 거래 표(거래코드·MCI 인터페이스)·그래프에서 뽑는다(D-055): 거래마다 특성 케이스와 같은
            입력(시드 값·키 하나씩 바꾸기·cases/<코드>.tsv), TCP 는 전문 레이아웃대로, 없는 코드·머리 없음·짧은 전문·쓰기 뒤 재조회
        mri-report (--src | --db) --out <결과서.pdf|.html|.xlsx|.md> [--system <시스템 이름>] [--org <작성 기관>]
                [--title <제목>] [--lang ko|en] [--font <보통.ttf>[,<굵게.ttf>]] [--limit 60] [--detail auto|summary|standard|full] [--rules …] [--eol …] [--weights …]
            시스템 분석(MRI) 결과서(D-064): 표지·목차·종합 소견(지표·주요 소견·현대화 단계)·기술 스택·구조·거래 흐름·패턴·
            CRUD·난이도·부록. 형식은 확장자(또는 --format). PDF 는 한글 TTF 가 필요하다(--font, 환경 변수 SYSMRI_FONT,
            없으면 맑은 고딕·나눔고딕 기본 위치). html 은 브라우저 인쇄용, xlsx·md 는 표를 자르지 않은 전체
            --lang en(D-148): 영어 결과서(표 머리·지표·소견·장 문장·점검 근거. 이름·경로 같은 원문 값은 그대로). 기본 ko
            --detail(D-100): 거래 30건 넘는 큰 시스템은 기본(auto)이 standard — 업무 묶음 집계·어려운/빠른 거래 상위 10·
            라이브러리별 CVE 를 앞에, 거래별 목록·CRUD 매트릭스는 xlsx·md 로만. summary 는 개요·종합 소견·스택·부록만, full 은 전부
            --prev <지난 스냅샷.db | 지난 원문 폴더> [--prev-snapshot <id>] [--prev-date YYYY-MM-DD] 를 주면 같은 규칙으로
            다시 계산해 "지난 분석 대비" 장(모듈·화면·거래코드·테이블·CRUD·패턴·난이도·스택·소견)을 넣는다(D-074).
            --prev 없이 --prev-snapshot 만이면 --db 의 다른 스냅샷. --prev 에 지난 결과서 요지 파일(*.mri-digest.txt)도 된다(D-075):
            이미 계산된 값이라 규칙 판이 다르면 결과서에 그 차이·영향 분야를 밝힌다. 결과서 옆에 요지를 함께 저장한다
            (x.pdf → x.mri-digest.txt, --digest <파일> 로 바꾸고 --no-digest 로 끈다)
            --criteria 은행.criteria[,…] 로 소견 문구·중요도·등급 경계·현대화 단계 기준을 기본값 위에 겹친다(D-076,
            형식은 core 기본값 파일 주석). 기본값과 다르면 부록·요지 규칙 판에 판 이름·해시를 싣는다. mri-diff·mri-digest·mcp·serve 도 받는다
            --group-names 업무명.groups[,…](D-101): 업무 묶음 폴더 이름을 사람이 정한 업무명으로 그대로 바꿔 끼운다(dep = 수신).
            표에 없는 묶음은 폴더 이름. 결과서·xlsx·md·웹(serve·server)·MCP 결과서 모두. 부록에 대응표 판·해시·맞은 줄
            SQL 튜닝(D-102·106): SQL 이 있는 시스템이면 "SQL 튜닝 포인트" 장(CRUD 뒤)과 종합 소견 한 줄이 기본으로 들어간다. --no-sql-tuning 이면 뺀다
        agent-tuning (--src | --db) [--agent-trace <트레이스.json|폴더>[,…]] [--criteria …] [--out <소견.md|.xlsx|.json>] [--agent <낱말>] [--rule …] [--level …] [--certainty measured|statement|inferred] [--q …]
            LLM 에이전트 구조·튜닝 포인트(D-108, LangChain·LangGraph): 노드·엣지·프리빌트·도구·모델 설정·프롬프트에 규칙 16종. 결과서 장 기본·MCP agent_graph·agent_findings
            --agent-trace(D-109): LangSmith 런·OTLP/JSON(GenAI·OpenInference·OpenLLMetry)·Jaeger 트레이스를 겹쳐 소견을 확정(실측)으로 올리고 trace.* 소견을 더한다(실행 단계·실패·느린 노드·큰 입력)·비용·지연 어림(D-114, 단가 agent.price.*). mri-report·mcp·serve·server 도(MCP agent_trace·agent_cost)
        agent-eval --agent-trace <기준 트레이스> --out cases.json | --cases cases.json --agent-trace <튜닝 뒤 트레이스> [--out 결과.md|.xlsx|.json] [--llm <id> --llm-model …] [--fail-on-regress] [--runner run_eval.py]
            평가 회귀 세트(D-116): 실제 대화로 케이스를 만들고, 다시 돌린 실행과 답·도구 순서·실패·비용·지연을 견준다(나빠지면 --fail-on-regress 로 종료 코드 3). --runner 는 다시 돌리는 파이썬 틀
        sql-tuning (--src | --db) [--sql-stats <실측 파일>[,…]] [--ddl <DDL 파일|폴더>[,…]] [--criteria …] [--out <소견.md|.xlsx|.json>]
              [--rule <규칙>] [--level 높음|중간|참고] [--certainty measured|statement|inferred] [--q <낱말>] [--llm <id> --llm-model <모델>: LLM 개선 SQL "제안(검증 전)"·H2 결과 비교, D-104]
            SQL 튜닝 포인트(D-102): 모은 SQL(매퍼 XML·JSP·JDBC)에 정적 규칙(${} 치환·WHERE 없는 변경·조건 전부 선택·앞 % LIKE·조건 컬럼
            가공·형변환 의심·OR·NOT IN·SELECT 절 서브쿼리·사용자 함수·카티전·SELECT *·UNION·반복문 안 조회/변경(N+1) 등)을 걸어 근거(파일:줄·
            화면·거래)와 확인 수준(확정(실측)·확정(문장)·추정)을 붙인다. 실측: sysmri-sql-stats/1 탭 표(sql·text·execs·avg_ms·max_ms·rows·
            examined·plan) 또는 MySQL 슬로우 로그 원본. 맞은 SQL 은 확정(실측)으로. 중요도·끄기는 --criteria 의 sql.<규칙>.level·.off.
            mcp·serve·server 도 --sql-stats·--no-sql-tuning 을 받는다(MCP sql_tuning·웹 /api/sql-tuning)
            --sql-stats 는 Oracle AWR(텍스트·HTML)·실행 계획 출력(EXPLAIN — Oracle·MySQL·PostgreSQL, "-- sql: 문장id" 표시 줄)·
            성능 뷰 CSV(V$SQL·DBA_HIST_SQLSTAT·pg_stat_statements·MySQL 다이제스트)도 그대로 받는다(D-103).
            --ddl(D-103): DDL 인덱스로 조건 컬럼(WHERE·ON)을 확인해 "조건 컬럼 인덱스 없음" 소견, 인덱스 계열 근거 끝에 "DDL: 테이블.컬럼 → 인덱스|없음"
        fix-plan (--src | --db [--root <원문>]) [--out <지시서.md>] [--prev <지난 지시서.json>] [--area sast,privacy,vuln,sql,batch,infra,quality,agent] [--level 높음|중간|참고] [--cards N] [--decisions <판단.txt>] [--no-json] [--fail-on-new] [결과서 입력 옵션 --criteria·--coverage·--batch-history·--sql-stats·--ddl·--agent-trace] 코드 에이전트용 작업 지시서(D-125): 분석 세트 소견을 작업 하나씩(안정 ID·파일:줄·근거·찾을 줄·확인 수준·왜·수정 방향·확인 명령·MCP 도구·원문 몇 줄)으로, 고칠 순서대로 Markdown + 옆 JSON(sysmri-fix-plan/1). 고친 뒤 --prev 로 다시 돌리면 해소·남음·근거 바뀜·새로(거르기는 지난 판 것을 따름), --decisions 의 'ID: 오탐 — 이유' 줄은 판단 끝남으로 내림, --fail-on-new 면 새 소견에 종료 코드 3. MCP fix_plan · agent-guide (--src | --db [--root <원문>]) [--out <폴더|AGENTS.md|CLAUDE.md>] [--file agents|claude|both] 코드 에이전트 지침 파일(D-152): 구조·업무 묶음·거래 흐름·위험 구역·빌드/시험 명령·건드리지 않을 곳·작업 규칙을 AGENTS.md 로, 짧은 판 CLAUDE.md(@AGENTS.md). 있던 파일의 "사람이 적는 곳" 은 남김. MCP agent_guide·웹 에이전트 작업 · agent-prompts (--src | --db) [--out <폴더|묶음.zip>] [--unit transaction|finding|all] [--id <소견 ID|거래 코드>] [--area …] [--level …] [--decisions <판단.txt>] [--limit N] 작업 단위 프롬프트 묶음(D-155): 거래별(그 거래 경로의 소견 전부·흐름·관련 파일·AS-IS 회귀 테스트로 동작 고정·완료 기준)·소견별(목표·관련 파일·닿는 거래·카드·완료 기준) Markdown 을 하나씩 에이전트에 붙여 넣는다. 목차 README.md·prompts.json. MCP agent_prompts·웹 에이전트 작업 · modern-brief (--src | --db) [--out <폴더|묶음.zip>] [--id <거래 코드>] [--limit N] 거래별 Boot 3 현대화 브리프(D-156): 지금 구조·바꿀 것·목표 구조(거래별 패키지·라이브러리)·이 거래 원문으로 만든 전후 예시·옮기는 순서(AS-IS 회귀 테스트로 먼저 고정, 끝에 tobe-tests)·완료 기준. 자동 변환 아님. MCP modern_brief·웹 에이전트 작업
        sast | privacy | batch | infra | quality | contrib | size (--src | --db) [--criteria …] [--out <소견.md|.xlsx|.json>] [--rule …] [--level …] [--certainty measured|statement|inferred] [--q …] [--fail-on-high] — 결과서 장 기본(끄기 --criteria 의 <세트>.<규칙>.off), --fail-on-high 면 높음 소견이 있을 때 종료 코드 3
            sast 코드 보안 점검(D-119): 주입·XSS·경로 조작·비밀값·약한 암호·역직렬화·XXE·로그 민감값 등 17종(MCP code_security·웹 /api/sast). 외부 도구 합치기(D-144): --sarif <파일|폴더,…>(SARIF·SonarQube issues/hotspots JSON·sysmri-ext/1 CSV) · --spotbugs auto|<클래스 폴더·jar,…>(묶은 SpotBugs+FindSecBugs, [--spotbugs-aux 의존 jar] [--spotbugs-out x.sarif]) — analyze·mri-report·serve·mcp 등 그래프를 여는 모든 명령이 받고, sast 는 [--tool 도구|overlap|external] 로 거른다. 대응 못 한 규칙은 기준 sast.map.<도구 규칙 id>=<규칙> · privacy 개인정보 흐름(D-120): 개인정보 컬럼 → SQL → 화면·API·거래, 암호화·마스킹 빠진 곳·URL·외부 전송 7종 [--kind rrn…] [--ddl a.sql,…](MCP privacy_flow)
            batch 배치·스케줄(D-121): @Scheduled·Quartz·Spring Batch·crontab·셸·Control-M·K8s·Celery·APScheduler·node-cron → 시각표·선후·같은 시간 같은 테이블 쓰기·온라인 잠금(batch.online.hours)·중복 실행·재시작·커밋 간격 9종, --batch-history 이력.csv(job_name·start_time·end_time|duration·status)면 확정(실측)(mri-report 도). MCP batch_schedule·웹 /api/batch · infra 인프라·설정(D-122): Dockerfile·compose·K8s(root 실행·태그·비밀값 env·프로브·자원 한도·특권·JVM 힙 대 한도·복제본)·커넥션 풀(Spring Boot·Spring XML·Tomcat·JEUS·WebLogic 크기·대기·검증·수명)·시간 제한·HTTP 클라이언트 15종. MCP infra_config·웹 /api/infra · quality 코드 품질·테스트(D-123): 거대 클래스·긴/복잡한 메서드·매개변수·중복 코드·테스트 없는 거래(호출·URL·AS-IS 회귀 테스트·이름)·모듈 시험 양·복잡한데 시험 없는 메서드 10종, --coverage jacoco.xml|coverage.xml|lcov.info 면 확정(실측)(mri-report·mcp·serve·server 도). MCP code_quality·웹 /api/quality · contrib 담당자·지식 분포(D-127): git 커밋·blame 을 업무 묶음·모듈·거래에 겹쳐 사람별 지금 줄·주 담당·버스 팩터·떠난 사람의 코드·자주 바뀌는 복잡한 파일·주인 없는 파일 6종(사람 순위 아님). 이력은 --src 저장소 또는 --git <폴더>·--git-history <이력.txt>(--save-history 로 저장), --authors 별칭 표(sysmri-authors/1), --anonymize, --since, --period 시작~끝(사람별 기여 요약 기간, D-138), --commit-authors 작성자표.txt(MR 스쿼시로 바뀐 작성자 바로잡기, D-140 — refs/merge-requests 가 저장소에 있으면 스스로 되살림). mri-report·mcp·serve·server 도 같은 옵션. MCP code_ownership·웹 /api/contrib · size 시스템 규모(D-128): 언어·모듈별 전체/코드/주석/빈 줄, 기능 수(화면·API·거래코드·배치·테이블·SQL), 기능점수 근사(간이법 EI·EO·EQ·ILF·EIF, size.fp.price·adjust 로 개발원가 참고값) [--kind 화면|API|거래코드|배치] [--type EI|EO|EQ|NONE]. MCP system_size·웹 /api/size
        sql-stats --in <AWR·계획·CSV·슬로우 로그>[,…] [--out <실측.tsv>] [--source <설명>] [--src | --db]
            운영 성능 자료 → sysmri-sql-stats/1 표(D-103). --src·--db 를 주면 원문이 같은 행에 문장 id(sql 열)를 채운다
        group-names-draft (--src | --db [--root <원문>]) [--out <업무명.groups>] [--dict 표준단어.csv[,…]]
            업무명 대응표 초안(D-101): 묶음마다 package-info·Swagger 태그·약어 사전·주석 낱말에서 후보 하나와 근거를 주석으로.
            status = 초안 이 붙는다 — 사람이 확인·고친 뒤 지운다(그대로 쓰면 결과서 부록에 "확인 전 초안")
        mri-diff (--src | --db) (--prev … | --prev-snapshot …) [--out <변화.md|.xlsx>]
            "지난 분석 대비" 장의 표만(지표 변화·분야별 변화 수·항목 변화). --out 이 없으면 md 를 표준 출력으로
        mri-digest (--src | --db) [--out <요지.mri-digest.txt>] [--system …] [--date …]
            결과서 없이 요지만(D-075): 이름·지표·소견·규칙 판만 담은 diff 가능한 텍스트(원문 코드·SQL 본문 없음)
        mri-trend --trend <요지 파일>[,…] | <요지 폴더> [--src | --db] [--out <추이.md|.xlsx|.svg>]
            여러 회차 추이(D-077): 지난 결과서 요지들(작성일 순)과 이번 분석(--src·--db 를 주면 마지막 회차)으로 지표·분야 항목 수·
            회차 사이 변화·모듈 난이도를 회차별로. 3회차 이상. 규칙 판이 앞 회차와 다른 회차를 밝힌다. .svg 면 작은 추이 그림.
            mri-report·mcp·serve 도 --trend 를 받아 결과서 "분석 추이" 장·웹 요약 카드·MCP mri_trend 에 싣는다
        mcp (--db <파일.db> | --store <URL> | --src <경로>) [--root <분석 루트>] [--max-chars N] [--rules …] [--eol …] [--weights …]
              [--prev <지난 스냅샷.db | 지난 원문 폴더 | 요지 파일> [--prev-snapshot <id>]]
            stdio MCP 서버(FR-40). Claude Code 등 LLM 이 도구로 그래프를 묻는다. 원문 조회는 --src 또는 --root 가 있을 때.
            --prev 를 주면 mri_diff 도구가 결과서 "지난 분석 대비"와 같은 비교를 낸다
            --http [--port 7400] [--host 127.0.0.1] [--token <값> | SYSMRI_MCP_TOKEN] [--allow-origin <Origin>[,…]] 이면 stdio 대신
            Streamable HTTP(FR-46) — 여럿이 붙는 사내 공유 서버. 엔드포인트 http://<host>:<port>/mcp, 루프백 밖에 묶으려면 토큰 필수
      {serve}
      {ui}
        users add|remove|list --users <계정 파일> [--id <아이디>] [--role viewer|editor] [--sso] [--systems <시스템>[,…]]
            웹 로그인 계정(PBKDF2-HMAC-SHA256). 비밀번호는 터미널에서 두 번(안 보임) 또는 표준 입력 첫 줄. --sso 면 비밀번호 없이 역할만.
            --systems 면 그 시스템만 본다(없거나 * 면 모두)
      공통: --min-confidence low|medium|high (기본 low = 후보 포함) · --depth N (10) · --limit N (50) · --json
      """
          .replace("{serve}\n", ServeCommand.HELP)
          .replace("{ui}\n", UiCommand.HELP);

  private static final Set<String> OPTIONS =
      Set.of(
          "src",
          "db",
          "store",
          "root",
          "max-chars",
          "system",
          "snapshot",
          "out",
          "min-confidence",
          "depth",
          "limit",
          "kinds",
          "rules",
          "rules-out",
          "threshold",
          "pattern",
          "by",
          "why",
          "name",
          "group",
          "stages",
          "category",
          "eol",
          "port",
          "host",
          "token",
          "allow-origin",
          "changes",
          "base",
          "head",
          "repo",
          "format",
          "title",
          "lang",
          "detail",
          "rows",
          "weights",
          "cache",
          "criteria",
          "group-names",
          "dict",
          "scope",
          "order",
          "generated",
          "llm",
          "llm-model",
          "llm-effort",
          "llm-max-tokens",
          "llm-fallbacks",
          "legacy-cp",
          "target-cp",
          "seed",
          "schema",
          "package",
          "max-attempts",
          "tx",
          "cases",
          "legacy-prop",
          "channel-cp",
          "junit-cp",
          "ext-port",
          "build-cmd",
          "agent-config",
          "was-config",
          "common",
          "from",
          "artifact",
          "into",
          "drop",
          "project",
          "impl",
          "module",
          "boot",
          "check",
          "values",
          "charset",
          "font",
          "org",
          "date",
          "vuln",
          "vuln-prev",
          "prev",
          "prev-snapshot",
          "prev-date",
          "digest",
          "trend",
          "jar-hashes",
          "boms",
          "bom",
          "vuln-exceptions",
          "hashes",
          "central-url",
          "osv",
          "ecosystems",
          "built",
          "severity",
          "users",
          "systems",
          "session-idle",
          "branch-workdir",
          "branch-keep",
          "auth-proxy-header",
          "auth-proxy-from",
          "auth-proxy-role",
          "id",
          "role",
          "q",
          "record",
          "mappings",
          "tobe-cp",
          "base-url",
          "db-url",
          "db-cp",
          "server",
          "junit",
          "test-package",
          "sql-stats",
          "ddl",
          "in",
          "source",
          "rule",
          "level",
          "certainty",
          "agent",
          "agent-trace",
          "batch-history",
          "coverage",
          "workspace",
          "sample");

  /** 서버 버전(MCP serverInfo). */
  static final String VERSION = "0.1.0";

  private final InputStream in;
  private final PrintStream out;
  private final PrintStream err;
  private boolean buildDirs; // --include-build-dirs(D-157)

  SysmriCli(PrintStream out, PrintStream err) {
    this(InputStream.nullInputStream(), out, err);
  }

  SysmriCli(InputStream in, PrintStream out, PrintStream err) {
    this.in = in;
    this.out = out;
    this.err = err;
  }

  public static void main(String[] argv) {
    int code = new SysmriCli(System.in, System.out, System.err).run(argv);
    if (code != 0) {
      System.exit(code);
    }
  }

  /** 모든 명령이 아는 옵션으로 읽는다(실행 화면이 저장해 둔 옵션을 다시 읽을 때도). */
  static Args parse(String[] argv) {
    return Args.parse(argv, FixPlanCommand.with(AgentEvalCommand.with(SastCommand.with(OPTIONS))));
  }

  /** 종료 코드: 0 성공, 1 실행 실패(입출력·저장소), 2 입력 오류. 영어 글 출력은 줄마다 바꿔 찍는다(D-150). */
  int run(String[] argv) {
    return CliLang.run(
        argv,
        out,
        err,
        (o, e) -> o == out && e == err ? go(argv) : new SysmriCli(in, o, e).go(argv));
  }

  private int go(String[] argv) {
    try {
      Args a = parse(argv);
      buildDirs = a.flag("include-build-dirs");
      return switch (a.command) {
        case "analyze" -> analyze(a);
        case "impact" -> impact(a);
        case "trace" -> trace(a);
        case "paths" -> paths(a);
        case "change-impact" -> changeImpact(a);
        case "mcp", "serve", "server", "users", "ui" -> server(a);
        case "patterns", "transaction", "review-queue", "review" ->
            new PatternCommands(out, err, this::graph).run(a);
        case "stack",
            "impact-report",
            "crud-matrix",
            "difficulty",
            "modernize",
            "assemble",
            "adapt",
            "channel-upgrade",
            "channel-requests",
            "gateway-cases",
            "mri-report",
            "mri-diff",
            "mri-digest",
            "group-names-draft",
            "mri-trend",
            "vuln-bundle",
            "vulns",
            "vuln-diff",
            "jar-hashes",
            "jarhash-bundle",
            "bom-bundle",
            "gitlab-authors",
            "asis-record",
            "asis-tests",
            "tobe-tests",
            "tobe-replay",
            "asis-openapi",
            "sql-tuning",
            "sql-stats",
            "sast",
            "privacy",
            "batch",
            "infra",
            "quality",
            "contrib",
            "size",
            "agent-tuning",
            "agent-eval",
            "fix-plan",
            "agent-guide",
            "agent-prompts",
            "modern-brief" ->
            report(a);
        case "help", "--help", "-h" -> {
          out.print(CliLang.usage(CliLang.english(argv)));
          yield 0;
        }
        default -> throw new CliException("모르는 명령: " + a.command);
      };
    } catch (CliException | IllegalArgumentException e) {
      return CliLang.fail(err, argv, e, true);
    } catch (IOException | StoreException e) {
      return CliLang.fail(err, argv, e, false);
    }
  }

  /** 그래프를 읽어 표·문서를 내는 명령: 기술 스택·변경 영향도 리포트·CRUD 매트릭스·현대화 난이도·현대화 에이전트(와 그 결과 모으기). */
  private int report(Args a) throws IOException {
    return switch (a.command) {
      case "stack" -> new StackCommands(out, this::graph).run(a);
      case "difficulty" -> new DifficultyCommands(out, err, this::graph).run(a);
      case "modernize" -> new ModernizeCommand(out, this::graph).run(a);
      case "assemble" -> new AssembleCommand(out).run(a);
      case "adapt" -> new AdaptCommand(out).run(a);
      case "channel-upgrade" -> new ChannelUpgradeCommand(out).run(a);
      case "channel-requests" -> new ChannelRequestsCommand(out, this::graph).run(a);
      case "gateway-cases" -> new GatewayCasesCommand(out, this::graph).run(a);
      case "mri-report", "mri-diff", "mri-digest", "mri-trend", "group-names-draft" ->
          mriReport().run(a);
      case "vuln-bundle", "vulns", "vuln-diff" -> new VulnCommands(out, err, this::graph).run(a);
      default -> tables(a);
    };
  }

  /** 반입 표 만들기: jar 해시(D-069)·BOM 관리 버전(D-094). AS-IS 기준 TO-BE 검증(D-096)도 여기로 나눈다. */
  private int tables(Args a) throws IOException {
    return switch (a.command) {
      case "bom-bundle" -> new BomCommands(out, this::graph).run(a);
      case "gitlab-authors" -> new GitLabAuthorsCommand(out).run(a);
      case "jar-hashes", "jarhash-bundle" -> new JarHashCommands(out, this::graph).run(a);
      case "sql-tuning" -> new SqlTuningCommand(out, err, this::graph).run(a);
      case "sql-stats" -> new SqlStatsCommand(out, err, this::graph).run(a);
      case "sast", "privacy", "batch", "infra", "quality", "contrib", "size" ->
          new SastCommand(out, err, this::graph).run(a);
      case "agent-tuning" -> new AgentTuningCommand(out, err, this::graph).run(a);
      case "agent-eval" -> new AgentEvalCommand(out, err).run(a);
      case "fix-plan" -> new FixPlanCommand(out, err, this::graph).run(a);
      case "agent-guide", "agent-prompts", "modern-brief" ->
          new AgentGuideCommand(out, err, this::graph).run(a);
      case "asis-record", "asis-tests", "tobe-tests", "tobe-replay", "asis-openapi" ->
          new ToBeCommand(out, this::graph).run(a);
      default -> new ReportCommands(out, err, this::graph).run(a);
    };
  }

  /** 소스 없이 {@code .class} 만 있으면(푼 war·jar) 경고 문장, 아니면 null — 호출·SQL 연결이 비어 패턴·난이도가 의미 없다. */
  static String binaryOnlyWarning(Path root) throws IOException {
    if (!Files.isDirectory(root)) {
      return null;
    }
    long classes;
    long sources;
    try (var files = Files.walk(root)) {
      Map<Boolean, Long> n =
          files
              .map(p -> p.getFileName().toString())
              .filter(f -> f.endsWith(".class") || f.endsWith(".java"))
              .collect(Collectors.partitioningBy(f -> f.endsWith(".class"), Collectors.counting()));
      classes = n.get(true);
      sources = n.get(false);
    }
    if (classes == 0 || sources > 0) {
      return null;
    }
    return "Java 소스 없이 컴파일된 .class "
        + classes
        + "개만 있다 — 호출·SQL 연결을 그리지 못해 패턴·난이도는 의미가 없다(화면·설정·라이브러리·CVE 는 유효). 원본 소스나 역컴파일한 소스로 분석한다";
  }

  private int analyze(Args a) throws IOException {
    Path root = Path.of(need(a, 0, "소스 경로"));
    AnalysisReport r = analyzeTree(root);
    CodeGraph g = ExternalSast.apply(r.graph(), a, err, root);
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("root", root.toString());
    m.put("filesSeen", r.filesSeen());
    m.put("filesAnalyzed", r.filesAnalyzed());
    m.put("failures", r.failures().stream().map(f -> f.path() + " — " + f.reason()).toList());
    AnalyzeNotes.put(r, m);
    m.put("nodes", g.nodes().size());
    m.put("edges", g.edges().size());
    m.put("byKind", ReportCommands.countByKind(g));
    String binaryOnly = binaryOnlyWarning(root);
    if (binaryOnly != null) {
      m.put("warning", binaryOnly);
    }
    if (a.get("out") != null) {
      SnapshotRef ref = ref(a);
      try (GraphStore store = GraphStores.open("sqlite:" + a.get("out"))) {
        store.save(ref, g);
      } catch (StoreException e) {
        throw e;
      } catch (Exception e) {
        throw new IOException("저장소를 닫지 못했다: " + e.getMessage(), e);
      }
      m.put("saved", a.get("out") + " (" + ref + ")");
    }
    if (a.flag("json")) {
      out.println(Json.write(m));
    } else {
      m.forEach((k, v) -> out.println(k + ": " + v));
    }
    return r.failures().isEmpty() ? 0 : 1;
  }

  private int impact(Args a) throws IOException {
    String target = need(a, 0, "대상");
    GraphQuery q = new GraphQuery(graph(a));
    QueryOptions o =
        options(a).onlyKinds(kinds(a, EnumSet.of(NodeKind.ENTRYPOINT, NodeKind.FUNCTION)));
    ImpactResult r;
    if (target.startsWith("column:")) {
      Change c = Change.parse(target);
      r = q.impactOfColumn(c.nodeId(), c.column(), o);
    } else {
      r = q.impactOf(target, o);
    }
    print(a, () -> Render.impactText(r), ResultMaps.impact(r));
    return 0;
  }

  private int trace(Args a) throws IOException {
    String entry = need(a, 0, "진입점");
    TraceResult r = new GraphQuery(graph(a)).traceFrom(entry, options(a));
    print(a, () -> Render.traceText(r), ResultMaps.trace(r));
    return 0;
  }

  private int paths(Args a) throws IOException {
    String from = need(a, 0, "출발");
    String to = need(a, 1, "도착");
    TraceResult r = new GraphQuery(graph(a)).pathsBetween(from, to, options(a));
    print(a, () -> Render.traceText(r), ResultMaps.trace(r));
    return 0;
  }

  private int changeImpact(Args a) throws IOException {
    need(a, 0, "변경");
    List<Change> changes = a.positional.stream().map(Change::parse).toList();
    ChangeImpact r = new ChangeImpactQuery(new GraphQuery(graph(a))).run(changes, options(a));
    print(a, () -> Render.changeText(r), ResultMaps.change(r));
    return r.unresolved().isEmpty() ? 0 : 1;
  }

  /** 서버 명령: stdio MCP 또는 시각화 웹. */
  private int server(Args a) throws IOException {
    return switch (a.command) {
      case "serve" -> new ServeCommand(err, this::graph, this::analyzePrevious).run(a, ref(a));
      case "users" -> new UsersCommand(in, out).run(a);
      case "ui" -> new UiCommand(err, this::analyzePrevious).run(a);
      case "server" ->
          new ServeCommand(
                  err, this::graph, this::analyzePrevious, systems -> mcpEndpoint(a, systems))
              .run(a, ref(a));
      default -> mcp(a);
    };
  }

  /** 한 프로세스 서버의 {@code /mcp}(D-089): 단독 {@code mcp --http} 와 같은 도구·검사·세션. */
  private RawEndpoint mcpEndpoint(Args a, SnapshotSystems systems) {
    McpServer server =
        new McpServer(
            SysmriTools.all(systems),
            new ResponseBudget(a.intValue("max-chars", ResponseBudget.DEFAULT_MAX_CHARS)),
            SysmriTools.instructions(systems),
            VERSION);
    McpHttpHandler h =
        new McpHttpHandler(
            server,
            new McpHttpServer.Options(
                a.get("host", WebServer.DEFAULT_HOST),
                0,
                ServeCommand.token(a),
                Arrays.asList(a.get("allow-origin", "").split(","))),
            err);
    return (method, header, body) -> {
      McpHttpHandler.Reply r = h.handle(method, header, body);
      return new RawEndpoint.Reply(r.status(), r.headers(), r.body());
    };
  }

  private int mcp(Args a) throws IOException {
    SnapshotRef ref = ref(a);
    int maxChars = a.intValue("max-chars", ResponseBudget.DEFAULT_MAX_CHARS);
    try {
      SnapshotSession.withSystems(
          a,
          ref,
          this::graph,
          systems -> {
            SnapshotContext ctx = systems.defaultContext();
            PreviousAnalysis.attach(a, this::analyzePrevious, ctx, ctx.ref(), err);
            McpServer server =
                new McpServer(
                    SysmriTools.all(systems),
                    new ResponseBudget(maxChars),
                    SysmriTools.instructions(systems),
                    VERSION);
            String size =
                " (노드 "
                    + ctx.graph().nodes().size()
                    + "·엣지 "
                    + ctx.graph().edges().size()
                    + (systems.multiple() ? ", 시스템 " + systems.ids() : "")
                    + ") 준비";
            if (a.flag("http")) {
              serveHttp(a, server, ctx.ref() + size);
              return;
            }
            err.println("sysmri mcp: 스냅샷 " + ctx.ref() + size + " — stdin 에서 JSON-RPC 를 기다린다");
            server.serve(in, out, err);
          });
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    return 0;
  }

  /**
   * Streamable HTTP 전송(FR-46, D-088). 기본 127.0.0.1:7400/mcp. 루프백 밖은 토큰(--token·SYSMRI_MCP_TOKEN)
   * 필요.
   */
  private void serveHttp(Args a, McpServer server, String what) throws IOException {
    String token = a.get("token") != null ? a.get("token") : System.getenv("SYSMRI_MCP_TOKEN");
    String origins = a.get("allow-origin", "");
    McpHttpServer.Options o =
        new McpHttpServer.Options(
            a.get("host", McpHttpServer.DEFAULT_HOST),
            a.intValue("port", McpHttpServer.DEFAULT_PORT),
            token,
            Arrays.asList(origins.split(",")));
    McpHttpServer http;
    try {
      http = McpHttpServer.start(server, o, err);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
    try (http) {
      err.println(
          "sysmri mcp: 스냅샷 "
              + what
              + " — Streamable HTTP "
              + http.url()
              + (o.token() == null ? " (토큰 없음, 이 컴퓨터에서만)" : " (Bearer 토큰 필요)")
              + ". Ctrl+C 로 끝낸다");
      http.awaitStop();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private void print(Args a, java.util.function.Supplier<String> text, Map<String, Object> json) {
    out.print(a.flag("json") ? Json.write(json) + "\n" : CliLang.in(a, text));
  }

  private static QueryOptions options(Args a) {
    Confidence min = Confidence.parse(a.get("min-confidence", "low"));
    return new QueryOptions(a.intValue("depth", 10), min, a.intValue("limit", 50), Set.of());
  }

  private static Set<NodeKind> kinds(Args a, Set<NodeKind> fallback) {
    String v = a.get("kinds");
    if (v == null) {
      return fallback;
    }
    if (v.equalsIgnoreCase("all")) {
      return Set.of();
    }
    return Arrays.stream(v.split(","))
        .map(s -> NodeKind.valueOf(s.trim().toUpperCase(Locale.ROOT)))
        .collect(Collectors.toSet());
  }

  /** 그래프: --db 스냅샷을 읽거나 --src 를 그 자리에서 분석한다. */
  private CodeGraph graph(Args a) throws IOException {
    if (a.get("db") != null) {
      SnapshotRef ref = ref(a);
      try (GraphStore store = GraphStores.open("sqlite:" + a.get("db"))) {
        String none = a.get("db") + " 에 스냅샷 " + ref + " 이 없다. 있는 것: ";
        CodeGraph g =
            store
                .load(ref)
                .orElseThrow(() -> new CliException(none + store.snapshots(ref.systemId())));
        return ExternalSast.apply(g, a, err, ExternalSast.root(a));
      } catch (CliException | StoreException e) {
        throw e;
      } catch (Exception e) {
        throw new IOException(e.getMessage(), e);
      }
    }
    if (a.get("src") != null) {
      AnalysisReport r = analyzeTree(Path.of(a.get("src")));
      if (!r.failures().isEmpty()) {
        err.println("경고: 해석 실패 " + r.failures().size() + "개 파일 — 결과가 빠질 수 있다");
      }
      return ExternalSast.apply(r.graph(), a, err, Path.of(a.get("src")));
    }
    throw new CliException("--src <소스 경로> 또는 --db <스냅샷 파일> 이 필요하다");
  }

  private MriReportCommand mriReport() {
    return new MriReportCommand(out, err, this::graph, System.getenv(), this::analyzePrevious);
  }

  private CodeGraph analyzePrevious(Path root) throws IOException {
    AnalysisReport r = analyzeTree(root);
    if (!r.failures().isEmpty()) {
      err.println("경고: 지난 원문 해석 실패 " + r.failures().size() + "개 파일 — 결과가 빠질 수 있다");
    }
    return r.graph();
  }

  private AnalysisReport analyzeTree(Path root) throws IOException {
    if (!Files.isDirectory(root)) {
      throw new CliException("디렉터리가 아니다: " + root);
    }
    return AnalyzeNotes.analyze(root, buildDirs, err);
  }

  private static SnapshotRef ref(Args a) {
    return new SnapshotRef(a.get("system", "default"), a.get("snapshot", "latest"));
  }

  private static String need(Args a, int index, String what) {
    if (a.positional.size() <= index) {
      throw new CliException(what + " 이(가) 필요하다");
    }
    return a.positional.get(index);
  }
}
