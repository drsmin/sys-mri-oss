package io.github.drsmin.sysmri.mcp.tools;

import static io.github.drsmin.sysmri.mcp.tools.Schemas.integer;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.next;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.object;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.str;

import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.stack.StackItem;
import io.github.drsmin.sysmri.core.stack.StackMaps;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.stack.VulnQuery;
import io.github.drsmin.sysmri.mcp.Tool;
import io.github.drsmin.sysmri.mcp.ToolArgs;
import java.util.List;
import java.util.Map;

/** 기술 스택 도구(FR-90~94, D-022). core {@link TechStack} 을 감싸고 모양은 core {@link StackMaps}. */
final class StackTools {

  private static final int MAX_EVIDENCE = 20;

  private final SnapshotContext ctx;

  StackTools(SnapshotContext ctx) {
    this.ctx = ctx;
  }

  List<Tool> all() {
    return List.of(techStack(), vulnerabilities());
  }

  private Tool techStack() {
    return new Tool(
        "tech_stack",
        "시스템의 기술 스택: 언어·대상 Java 버전(빌드 설정)과 소스 문법 수준, 프레임워크(Spring 등), 영속(iBATIS·MyBatis·JDBC), DBMS(JDBC URL·"
            + "드라이버·SQL 방언), 커넥션 풀·JNDI, 미들웨어(MCI HTTP·TCP·거래 게이트웨이), WAS, 서블릿, 화면 기술(JSP·RIA XML·React), "
            + "라이브러리 — 항목마다 버전과 근거 파일:줄, 알려진 EOL·취약 버전 판정(오프라인 목록, eolAsOf 기준일), 취약점 번들이 "
            + "있으면 항목마다 vulns(CVE)·vulnAsOf, 소스 문법이 빌드 대상 Java 보다 높으면 warnings. \"무슨 기술로 짜였나\", "
            + "\"지원 종료된 것은\", \"DB 는 무엇인가\" 질문은 이것 한 번으로 답한다.",
        object(
            List.of(),
            "category",
            str(
                "분류 하나만: LANGUAGE·FRAMEWORK·PERSISTENCE·DBMS·DBMS_DRIVER·CONNECTION_POOL·MIDDLEWARE·WAS·SERVLET·SCREEN·"
                    + "LIBRARY. 생략하면 전부"),
            "evidence_limit",
            integer("항목마다 보일 근거 수(나머지는 evidenceTotal 로 개수만)", 3, MAX_EVIDENCE),
            "system",
            str("시스템 id. 이 서버는 스냅샷 하나만 보므로 생략한다")),
        this::run);
  }

  private Tool vulnerabilities() {
    return new Tool(
        "vulnerabilities",
        "오프라인 취약점 번들(OSV 에서 만든 파일, 데이터 기준일 asOf)로 본 알려진 취약점(CVE). scope=system(기본): 이 시스템의 "
            + "라이브러리 좌표(Maven groupId:artifactId·npm)와 버전에 맞은 것 — CVE·심각도·고친 버전(fixed)·근거 파일:줄·모듈. "
            + "scope=bundle: 번들 전체에서 CVE 번호·패키지·낱말로 찾고 affectsSystem 으로 이 시스템이 걸렸는지 붙인다. "
            + "scope=changes: 서버를 지난 번들(--vuln-prev)과 함께 띄웠을 때 지난 반입 대비 change=NEW(새로 걸림)·CHANGED(심각도·"
            + "고친 버전 바뀜)·RESOLVED(해소)와 reason, previous.asOf — \"이번 반입에서 새로 생긴 취약점\" 질문에 쓴다. "
            + "\"CVE-2021-44228 영향 있나\", \"취약한 라이브러리\", \"올려야 할 버전\" 질문에 쓴다. 답에 asOf 기준일을 밝힌다. "
            + "exact:false 는 groupId 없이 artifactId 만으로 맞춘 추정이다(jarHashes.guessed 곳 — 해시 대응표 --jar-hashes 를 실으면 "
            + "SHA-1 로 정확히 맞춘다). 은행이 받아들인 예외(--vuln-exceptions)로 가려진 것은 items 가 아니라 excepted 에 "
            + "exception(승인자·사유·만료일·daysLeft)과 함께 따로 온다 — \"예외 처리됨\"으로 구분해 답한다. 만료된 예외는 items 에 "
            + "exception.state=EXPIRED 로 다시 나온다(재검토 대상). exceptions.unused 는 아무 취약점에도 안 붙은 예외 줄이다.",
        object(
            List.of(),
            "scope",
            str("system(이 시스템에 걸린 것, 기본)·bundle(번들 전체 검색)·changes(지난 번들 대비 바뀐 것)"),
            "query",
            str("CVE·GHSA 번호, 패키지 좌표 일부(jackson-databind), 요약 낱말. 생략하면 전부"),
            "min_severity",
            str("이 심각도 이상만: CRITICAL·HIGH·MEDIUM·LOW"),
            "limit",
            integer("보일 줄 수(나머지는 total 로 개수만)", 50, 500)),
        this::vulns);
  }

  private Map<String, Object> vulns(ToolArgs a) {
    TechStack s = ctx.techStack();
    if (s.vulnBundle().isEmpty()) {
      throw new IllegalArgumentException(
          "취약점 번들이 실려 있지 않다. 서버를 --vuln <sysmri-vuln.tsv.gz>(또는 환경 변수 SYSMRI_VULN)로 띄워야 한다. "
              + "번들은 인터넷 되는 곳에서 sysmri vuln-bundle 로 만든다");
    }
    return VulnQuery.search(
        s,
        a.has("scope") ? a.string("scope") : "system",
        a.has("min_severity") ? a.string("min_severity") : null,
        a.has("query") ? a.string("query") : null,
        a.integer("limit", 50, 500));
  }

  private Map<String, Object> run(ToolArgs a) {
    if (a.has("system") && !a.string("system").equals(ctx.ref().systemId())) {
      throw new IllegalArgumentException(
          "이 서버는 시스템 " + ctx.ref().systemId() + " 스냅샷만 본다: " + a.string("system"));
    }
    TechStack s = ctx.techStack();
    String category = a.has("category") ? a.string("category") : null;
    if (category != null && s.items(category).isEmpty()) {
      throw new IllegalArgumentException(
          "그 분류의 항목이 없다: "
              + category
              + ". 있는 분류: "
              + s.items().stream().map(StackItem::category).distinct().toList());
    }
    Map<String, Object> m =
        StackMaps.stack(s, category, a.integer("evidence_limit", 3, MAX_EVIDENCE));
    List<StackItem> items = category == null ? s.items() : s.items(category);
    if (!items.isEmpty() && !items.get(0).evidence().isEmpty()) {
      m.put(
          "next",
          next("get_source", "근거 원문", "location", items.get(0).evidence().get(0).location()));
    }
    return m;
  }
}
