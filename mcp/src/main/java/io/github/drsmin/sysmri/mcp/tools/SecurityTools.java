package io.github.drsmin.sysmri.mcp.tools;

import static io.github.drsmin.sysmri.mcp.tools.Schemas.integer;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.object;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.str;

import io.github.drsmin.sysmri.core.privacy.PiiKind;
import io.github.drsmin.sysmri.core.privacy.PrivacyMaps;
import io.github.drsmin.sysmri.core.privacy.PrivacyRule;
import io.github.drsmin.sysmri.core.security.SastRule;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotReports;
import io.github.drsmin.sysmri.mcp.Tool;
import java.util.List;

/**
 * 코드 보안 점검(D-119) 도구. core {@link SnapshotReports#sastAnswer} 만 부른다 — 웹 {@code /api/sast}·결과서 "코드
 * 보안 점검" 장과 같은 값.
 */
final class SecurityTools {

  private static final int MAX_LIMIT = 300;

  private final SnapshotContext ctx;

  SecurityTools(SnapshotContext ctx) {
    this.ctx = ctx;
  }

  List<Tool> all() {
    return List.of(
        codeSecurity(),
        privacyFlow(),
        batchSchedule(),
        infraConfig(),
        codeQuality(),
        codeOwnership(),
        fixPlan(),
        agentGuide(),
        agentPrompts(),
        modernBrief());
  }

  private Tool codeSecurity() {
    return new Tool(
        "code_security",
        "코드 보안 점검(SAST): 원문(Java·JSP·XML·설정·Python·JS)에 시큐어코딩 규칙을 건 소견(findings: 규칙·CWE·중요도·확인 수준·"
            + "위치 파일:줄·근거 코드 한 줄(비밀값은 앞 두 글자만)·입력·조합 근거 note·담은 메서드 owner·닿는 화면·거래 entries·왜·권고)과 집계"
            + "(byLevel·byCertainty·byRule·scanned 언어별 점검 파일 수). 외부 도구 결과(SonarQube·Semgrep·SpotBugs+FindSecBugs·"
            + "스패로우 등 SARIF·SonarQube JSON·CSV, 띄울 때 --sarif·--spotbugs)를 합쳤으면 소견마다 tools(낸 도구, sys-mri 포함)·"
            + "toolRules(도구 규칙 id)가 붙고 tools 요약(도구별 결과·겹침 overlap·도구만 only)·byTool 이 온다 — 여러 도구가 같은 곳을 "
            + "짚었으면 그 점을 말한다. \"SQL 인젝션 있나\", \"하드코딩된 비밀번호\", \"약한 암호화\", "
            + "\"XSS\", \"이 거래의 보안 취약점\" 질문에 쓴다. 확인 수준을 답에 꼭 밝힌다: 확정(문장) = 원문 한 문장에 그 모양이 있음, 추정 = "
            + "파일 안에서 변수로 이어 보거나 이름으로 미룬 것(확인 필요). limits 의 한계(파일 밖 흐름·검증 함수·설계 취약점은 안 봄)를 함께 "
            + "말하고, 소견이 없다고 안전하다고 하지 않는다. 라이브러리 CVE 는 vulnerabilities, LLM 에이전트 보안은 agent_findings. 규칙: "
            + String.join(", ", SastRule.ids()),
        object(
            List.of(),
            "rule",
            str("이 규칙만(예 sql.injection, 비면 전부)"),
            "level",
            str("이 중요도 이상만: 높음·중간·참고(비면 전부)"),
            "certainty",
            str("이 확인 수준만: statement(확정 문장)·inferred(추정), 비면 전부"),
            "q",
            str("파일·근거·메서드·화면·거래에 든 낱말(예 Transfer, 비면 전부)"),
            "tool",
            str(
                "이 도구가 낸 것만(sys-mri·SpotBugs·SonarQube 등), overlap = sys-mri 와 외부 도구가 함께, external = 외부 도구만(비면 전부)"),
            "limit",
            integer("소견 행 수", 50, MAX_LIMIT)),
        a ->
            SnapshotReports.sastAnswer(
                ctx,
                new io.github.drsmin.sysmri.core.security.SastMaps.Filter(
                    a.string("rule", ""),
                    a.string("level", ""),
                    a.string("certainty", ""),
                    a.string("q", ""),
                    a.string("tool", "")),
                a.integer("limit", 50, MAX_LIMIT)));
  }

  private Tool privacyFlow() {
    return new Tool(
        "privacy_flow",
        "개인정보 흐름·마스킹 점검: 이름 사전·DDL 주석으로 찾은 개인정보 컬럼(columns: 테이블.컬럼·종류·근거·저장 보호·조회/쓰기 SQL 수·"
            + "표시제한·읽는 화면/API/거래), 그 컬럼을 읽는 화면·API·거래(exposures), 마스킹·암호화가 빠진 소견(findings: 규칙·종류·중요도·확인 "
            + "수준·위치·근거·담은 곳·닿는 화면/거래·왜·권고·관련 기준 law)과 집계. \"주민번호가 어느 화면으로 나가나\", \"카드번호 암호화 "
            + "안 된 곳\", \"마스킹 빠진 거래\", \"개인정보를 URL·외부로 보내는 곳\" 질문에 쓴다. 확인 수준을 꼭 밝히고(확정(문장) = 원문 "
            + "한 줄의 모양, 추정 = 흔적이 안 보임 — DB 암호화·공통 마스킹으로 닫힐 수 있음), limits 를 함께 말한다. 로그의 개인정보는 "
            + "code_security(log.sensitive). 종류: "
            + String.join(", ", PiiKind.ids())
            + " · 규칙: "
            + String.join(", ", PrivacyRule.ids()),
        object(
            List.of(),
            "rule",
            str("이 규칙만(예 store.plain, 비면 전부)"),
            "kind",
            str("이 개인정보 종류만(예 rrn·card·account, 비면 전부)"),
            "level",
            str("이 중요도 이상만: 높음·중간·참고(비면 전부)"),
            "certainty",
            str("이 확인 수준만: statement·inferred(비면 전부)"),
            "q",
            str("위치·근거·컬럼·화면·거래에 든 낱말(비면 전부)"),
            "limit",
            integer("소견·컬럼·읽는 곳 행 수", 50, MAX_LIMIT)),
        a ->
            SnapshotReports.privacyAnswer(
                ctx,
                new PrivacyMaps.Filter(
                    a.string("rule", ""),
                    a.string("kind", ""),
                    a.string("level", ""),
                    a.string("certainty", ""),
                    a.string("q", "")),
                a.integer("limit", 50, MAX_LIMIT)));
  }

  private Tool batchSchedule() {
    return new Tool(
        "batch_schedule",
        "배치·스케줄 분석: 스케줄 정의(@Scheduled·Quartz·Spring Batch·crontab·셸·Control-M·K8s CronJob·Celery beat·APScheduler·node-cron·"
            + "Nest @Cron)와 배치 진입점에서 작업(jobs: 언제 도는지·0~23시 막대 hours·쓰는/읽는 테이블·명시한 앞 작업·실측), 같은 테이블을 쓰고 "
            + "읽는 작업 사이 선후 관계(links: 명시·시각·겹침·역순), 배치 테이블과 온라인 사용(tables), 소견(findings: 같은 시간대 같은 테이블 "
            + "쓰기·시간 간격에 기댄 선후·온라인 시간 잠금 경합·여러 서버 중복 실행·앞 실행 미종료·재시작/멱등성·커밋 간격·cron 식·실측 장시간/실패). "
            + "\"새벽 2시에 뭐가 도나\", \"정산 배치 다음에 뭐가 그 테이블을 읽나\", \"온라인과 부딪히는 배치\", \"같이 도는 배치 충돌\" 질문에 "
            + "쓴다. 확인 수준을 꼭 밝히고(확정(실측) = 실행 이력, 추정 = 시각표·그래프로 미룸) limits 를 함께 말한다. 규칙: "
            + String.join(", ", io.github.drsmin.sysmri.core.batch.BatchRule.ids()),
        object(
            List.of(),
            "rule",
            str("이 규칙만(예 write.overlap, 비면 전부)"),
            "level",
            str("이 중요도 이상만: 높음·중간·참고(비면 전부)"),
            "certainty",
            str("이 확인 수준만: measured·statement·inferred(비면 전부)"),
            "q",
            str("작업·테이블·근거에 든 낱말(비면 전부)"),
            "limit",
            integer("소견·작업·선후 관계 행 수", 50, MAX_LIMIT)),
        a ->
            SnapshotReports.batchAnswer(
                ctx,
                new io.github.drsmin.sysmri.core.batch.BatchMaps.Filter(
                    a.string("rule", ""),
                    a.string("level", ""),
                    a.string("certainty", ""),
                    a.string("q", "")),
                a.integer("limit", 50, MAX_LIMIT)));
  }

  private Tool infraConfig() {
    return new Tool(
        "infra_config",
        "인프라·설정 분석: Dockerfile·docker-compose·Kubernetes 매니페스트의 컨테이너(이미지·사용자·메모리 한도·JVM 힙·프로브), "
            + "Spring Boot·Spring XML·Tomcat·JEUS·WebLogic 커넥션 풀(최대·최소 유휴·대기·검증·수명), 서버 스레드·연결·세션 시간, 시간 제한 키, "
            + "시간 제한 없는 HTTP 클라이언트(items)와 위험값 소견(findings: root 실행·latest 태그·비밀값 env·프로브·자원 한도·특권·힙 대 한도·"
            + "복제본 하나·풀 크기·무한 대기·검증 없음·수명·무한 시간 제한·운영 ddl-auto). \"커넥션 풀 설정 괜찮나\", \"OOMKilled 위험\", "
            + "\"K8s 매니페스트 점검\", \"타임아웃 없는 외부 호출\" 질문에 쓴다. 확인 수준(확정(문장)·추정)과 limits(운영 환경 변수·WAS 콘솔 값은 모름)를 함께 말한다. 규칙: "
            + String.join(", ", io.github.drsmin.sysmri.core.infra.InfraRule.ids()),
        object(
            List.of(),
            "rule",
            str("이 규칙만(예 pool.wait, 비면 전부)"),
            "level",
            str("이 중요도 이상만: 높음·중간·참고(비면 전부)"),
            "certainty",
            str("이 확인 수준만: statement·inferred(비면 전부)"),
            "q",
            str("대상·근거·위치에 든 낱말(비면 전부)"),
            "limit",
            integer("소견·사실 행 수", 50, MAX_LIMIT)),
        a ->
            SnapshotReports.infraAnswer(
                ctx,
                new io.github.drsmin.sysmri.core.infra.InfraMaps.Filter(
                    a.string("rule", ""),
                    a.string("level", ""),
                    a.string("certainty", ""),
                    a.string("q", "")),
                a.integer("limit", 50, MAX_LIMIT)));
  }

  private Tool codeQuality() {
    return new Tool(
        "code_quality",
        "코드 품질·테스트 커버리지: 거래 처리 메서드(화면·API·배치 진입점이 부르는 것)마다 시험 코드가 닿는가(transactions: 시험 있음·간접만·시험 없음, "
            + "근거 = 시험 호출 그래프·AS-IS 회귀 테스트·시험이 부르는 URL·이름, --coverage 를 주고 띄우면 실측), 요약(summary: 파일·코드 줄·시험 줄·평균 복잡도·중복 비율), "
            + "소견(findings: 거대 클래스·긴/복잡한 메서드·매개변수·중복 코드·테스트 없는 거래·모듈 시험 양·복잡한데 시험 없는 메서드·커버리지). "
            + "\"테스트 없는 거래\", \"리팩터링부터 할 곳\", \"중복 코드\", \"거대 클래스\" 질문에 쓴다. 확인 수준과 limits(정적 연결이라 실행은 커버리지로 확정)를 함께 말한다. 규칙: "
            + String.join(", ", io.github.drsmin.sysmri.core.quality.QualityRule.ids()),
        object(
            List.of(),
            "rule",
            str("이 규칙만(예 test.none, 비면 전부)"),
            "level",
            str("이 중요도 이상만: 높음·중간·참고(비면 전부)"),
            "certainty",
            str("이 확인 수준만: measured·statement·inferred(비면 전부)"),
            "q",
            str("대상·근거·위치·거래 이름에 든 낱말(비면 전부)"),
            "limit",
            integer("소견·거래 행 수", 50, MAX_LIMIT)),
        a ->
            SnapshotReports.qualityAnswer(
                ctx,
                new io.github.drsmin.sysmri.core.quality.QualityMaps.Filter(
                    a.string("rule", ""),
                    a.string("level", ""),
                    a.string("certainty", ""),
                    a.string("q", "")),
                a.integer("limit", 50, MAX_LIMIT)));
  }

  private Tool codeOwnership() {
    return new Tool(
        "code_ownership",
        "담당자·지식 분포(D-127, 형상 이력 git log·blame 을 업무 묶음·모듈·거래·파일에 겹침): 업무 묶음·거래별 주 담당과 다음 담당(groups·transactions: "
            + "지금 줄 비율·버스 팩터·활동 중인 사람의 줄·마지막 변경), 사람별 지식 분포(people: 지금 줄·커밋·주 담당 묶음·활동 여부), "
            + "최근 자주 바뀐 파일(hotspots), 기여로 세지 않은 대량·포맷 커밋, 소견(한 사람만 아는 업무·떠난 사람의 코드·시스템 버스 팩터·자주 바뀌는 복잡한 파일·주인 없는 파일). "
            + "\"이 업무 누가 알아\", \"누구에게 물어야 하나\", \"담당자가 빠지면 위험한 곳\", \"인수인계 우선순위\" 질문에 쓴다. "
            + "사람별 기여 요약(review: 기간 from~to 안 커밋·더한/지운 줄·손댄 파일·커밋한 날·기간에 쓴 줄 중 지금 남은 줄과 비율·시험 코드 비율·주 모듈·주 업무 묶음·손댄 거래, identities: 이름·메일 묶음)은 "
            + "사후 평가·회고의 참고 양 지표다 — 실력·성과 판정이 아니니 review.limits 를 함께 말한다. 띄울 때 --git·--git-history 를 주지 않았으면 비어 있다. 규칙: "
            + String.join(", ", io.github.drsmin.sysmri.core.contrib.ContribRule.ids()),
        object(
            List.of(),
            "rule",
            str("이 규칙만(예 knowledge.gone, 비면 전부)"),
            "level",
            str("이 중요도 이상만: 높음·중간·참고(비면 전부)"),
            "certainty",
            str("이 확인 수준만: measured·statement·inferred(비면 전부)"),
            "q",
            str("묶음·거래 이름·사람 이름·대상에 든 낱말(비면 전부)"),
            "limit",
            integer("소견·사람·묶음·거래 행 수", 50, MAX_LIMIT),
            "from",
            str("사람별 기여 요약 기간 시작 yyyy-MM-dd(포함, 비면 처음부터)"),
            "to",
            str("사람별 기여 요약 기간 끝 yyyy-MM-dd(포함, 비면 기준 커밋까지)")),
        a -> {
          String from = a.string("from", "");
          String to = a.string("to", "");
          return SnapshotReports.contribAnswer(
              ctx,
              new io.github.drsmin.sysmri.core.contrib.ContribMaps.Filter(
                  a.string("rule", ""),
                  a.string("level", ""),
                  a.string("certainty", ""),
                  a.string("q", "")),
              a.integer("limit", 50, MAX_LIMIT),
              from.isBlank() && to.isBlank()
                  ? null
                  : io.github.drsmin.sysmri.core.contrib.ContribPeriod.of(from, to),
              null);
        });
  }

  private Tool fixPlan() {
    return new Tool(
        "fix_plan",
        "코드 에이전트 작업 지시서(D-125): 분석 세트(코드 보안·개인정보·라이브러리 취약점·SQL 튜닝·배치·인프라·코드 품질·LLM 에이전트) 소견을 "
            + "고칠 순서(중요도 → 확인 수준 → 분야)로 작업 하나씩 — 안정 id(줄이 밀려도 같음)·path·line·anchor(찾을 줄, 원문 루트를 알 때)·"
            + "evidence·certainty·why·advice·verify(cli 명령·mcp 도구와 인자). \"무엇부터 고치나\", \"고칠 목록을 줘\", \"이 시스템 소견을 "
            + "고쳐줘\" 에 쓴다. 고칠 때: 확정은 advice 대로, 추정은 코드를 읽어 맞는지 먼저 판단(오탐이면 고치지 않고 이유를 보고), 업무 동작이 "
            + "바뀌면 사람 확인. 고친 뒤 해소 확인은 CLI sysmri fix-plan --prev <지난 JSON>(서버 스냅샷은 다시 분석해야 바뀐다). 분야: "
            + String.join(", ", io.github.drsmin.sysmri.core.fix.FixArea.ids()),
        object(
            List.of(),
            "area",
            str("이 분야만(쉼표로 여럿, 예 sast,privacy, 비면 전부)"),
            "level",
            str("이 중요도 이상만: 높음·중간·참고(비면 전부)"),
            "limit",
            integer("작업 행 수", 50, MAX_LIMIT)),
        a ->
            SnapshotReports.fixPlanAnswer(
                ctx,
                a.string("area", ""),
                a.string("level", ""),
                a.integer("limit", 50, MAX_LIMIT)));
  }

  private Tool agentGuide() {
    return new Tool(
        "agent_guide",
        "코드 에이전트 지침 파일(D-152): 분석 결과로 리포에 둘 AGENTS.md(구조·업무 묶음·거래 흐름·위험 구역·빌드/시험 명령·건드리지 않을 곳·작업 규칙) "
            + "또는 CLAUDE.md(짧은 판, @AGENTS.md 로 본문을 끌어옴)를 Markdown 으로 준다. \"이 저장소용 AGENTS.md 를 만들어 줘\", \"에이전트에게 줄 지침\" 에 "
            + "쓴다. 답의 markdown 을 그대로 파일로 저장하면 된다(사람이 적는 곳 표시 사이는 사람 몫). CLI sysmri agent-guide 와 같은 글.",
        object(List.of(), "file", str("agents(기본)·claude")),
        a ->
            io.github.drsmin.sysmri.core.snapshot.SnapshotAgentWork.guideAnswer(
                ctx,
                io.github.drsmin.sysmri.core.guide.GuideMarkdown.Kind.of(a.string("file", ""))));
  }

  private Tool agentPrompts() {
    return new Tool(
        "agent_prompts",
        "작업 단위 프롬프트 묶음(D-155): 코드 에이전트에 하나씩 그대로 붙여 넣을 Markdown — 거래별(그 거래 코드 경로에 걸린 소견 전부·흐름·관련 파일·"
            + "AS-IS 회귀 테스트로 지금 동작 고정·완료 기준·보고 형식)과 소견별(목표·관련 파일·닿는 거래·작업 카드·완료 기준). \"이 거래 소견을 고칠 프롬프트\", "
            + "\"에이전트에게 맡길 작업 하나씩\" 에 쓴다. id 를 주면 그 프롬프트 하나의 글, 아니면 목록(글은 limit 개까지). AS-IS 회귀 테스트가 없는 거래는 "
            + "sysmri asis-tests 로 먼저 만들라고 적는다. CLI sysmri agent-prompts --out 묶음.zip 과 같은 글.",
        object(
            List.of(),
            "unit",
            str("transaction·finding·all(기본)"),
            "id",
            str("프롬프트 하나: 소견 ID 또는 거래 코드(예 TR0201)·파일 이름"),
            "area",
            str("이 분야만(쉼표로 여럿, 비면 전부)"),
            "level",
            str("이 중요도 이상만: 높음·중간·참고(비면 전부)"),
            "limit",
            integer("종류마다 프롬프트 수", 10, MAX_LIMIT)),
        a ->
            io.github.drsmin.sysmri.core.prompt.PromptArchive.answer(
                io.github.drsmin.sysmri.core.snapshot.SnapshotAgentWork.prompts(
                    ctx,
                    new io.github.drsmin.sysmri.core.snapshot.SnapshotAgentWork.PromptAsk(
                        a.string("area", ""),
                        a.string("level", ""),
                        a.string("unit", ""),
                        a.integer("limit", 10, MAX_LIMIT),
                        a.string("id", ""),
                        java.util.Map.of()),
                    false),
                true));
  }

  private Tool modernBrief() {
    return new Tool(
        "modern_brief",
        "거래별 Spring Boot 3 현대화 브리프(D-156): 거래 하나를 Java 21·Boot 3 로 옮길 때 사람과 코드 에이전트가 따라 하는 지침서 — 지금 구조(층별 원본 위치), "
            + "바꿀 것(설정자 주입·XML 빈·tx:advice·iBATIS·raw Map·javax 등 근거 위치), 목표 구조(거래별 패키지·라이브러리 대응), 이 거래 원문으로 만든 전후 예시"
            + "(서비스·SQL→JdbcClient 또는 MyBatis 3·@RestController·record), 옮기는 순서(AS-IS 회귀 테스트로 먼저 동작 고정, 끝에 tobe-tests), 완료 기준. "
            + "자동 변환이 아니다. \"이 거래 Boot 3 로 어떻게 옮기나\", \"현대화 순서\" 에 쓴다. id 를 주면 그 거래 하나의 글, 아니면 목록(현대화 순서, 글은 limit 개까지). "
            + "CLI sysmri modern-brief --out 묶음.zip 과 같은 글.",
        object(
            List.of(),
            "id",
            str("거래 하나: 거래 코드(예 TR0201)·이름·파일 이름"),
            "limit",
            integer("브리프 수", 10, MAX_LIMIT)),
        a ->
            io.github.drsmin.sysmri.core.snapshot.SnapshotAgentWork.briefs(
                    ctx,
                    new io.github.drsmin.sysmri.core.snapshot.SnapshotAgentWork.BriefAsk(
                        a.integer("limit", 10, MAX_LIMIT), a.string("id", ""), java.util.Map.of()),
                    false)
                .answer(true));
  }
}
