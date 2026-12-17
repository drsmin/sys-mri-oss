package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.stack.StackItem;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 현대화 브리프(D-156)의 "바꿀 것 한눈에": 이 거래 경로의 원문에서 찾은 옛 방식(설정자 주입·XML 빈·tx:advice·iBATIS·raw Map·javax·
 * ModelAndView·java.util.Date·문자열 치환 SQL 등)과 Boot 3 에서 바꿀 모습, 그리고 스택의 라이브러리 대응표.
 */
final class BriefShifts {

  /**
   * 바꿀 것 하나.
   *
   * @param id 짧은 이름(JSON·화면 꼬리표)
   * @param what 옛 방식(한국어 — 글에 쓸 때 Tr)
   * @param where 첫 근거 위치(없으면 빈 값)
   * @param count 걸린 곳 수(0 = 그래프로만 앎)
   * @param to Boot 3 모습
   */
  record Shift(String id, String what, String where, int count, String to) {}

  private record Rule(String id, String what, Pattern p, boolean xml, String to) {}

  private static final List<Rule> RULES =
      List.of(
          new Rule(
              "setter-injection",
              "설정자 주입(setXxx)",
              Pattern.compile(
                  "public\\s+void\\s+set\\w+\\s*\\(\\s*\\w*(Dao|DAO|Service|Policy|Sender|Mapper|Client|Manager)\\s+\\w+\\s*\\)"),
              false,
              "생성자 주입(final 필드)"),
          new Rule(
              "xml-bean",
              "XML 빈 정의(<bean>·<property ref>)",
              Pattern.compile("<property\\s+name=\"\\w+\"\\s+ref="),
              true,
              "@Service·@Repository 컴포넌트 스캔"),
          new Rule(
              "tx-xml",
              "XML 트랜잭션 선언(tx:advice)",
              Pattern.compile("<tx:(advice|method)\\b|TransactionProxyFactoryBean"),
              true,
              "@Transactional(서비스 메서드 하나 = 트랜잭션 하나)"),
          new Rule(
              "ibatis-dao",
              "iBATIS DAO(SqlMapClient·BaseDao)",
              Pattern.compile(
                  "extends\\s+(BaseDao|SqlMapClientDaoSupport)\\b|SqlMapClient|getSqlMapClientTemplate|queryForList\\(|queryForObject\\("),
              false,
              "JdbcClient 저장소(동적 SQL 이면 MyBatis 3 @Mapper)"),
          new Rule(
              "ibatis-sqlmap",
              "iBATIS SqlMap XML(#x# 바인딩)",
              Pattern.compile("<sqlMap\\b"),
              false,
              "SQL 문장은 그대로, 바인딩만 :x(JdbcClient)·#{x}(MyBatis 3)"),
          new Rule(
              "sql-substitution",
              "문자열 치환 SQL($x$·${x})",
              Pattern.compile("\\$\\w+\\$|\\$\\{\\w+}"),
              false,
              "바인딩으로 — 치환이 꼭 필요하면 허용 값 목록으로 거른다"),
          new Rule(
              "raw-map",
              "raw Map·List 입출력과 형 변환((String) input.get)",
              Pattern.compile(
                  "\\(String\\)\\s*\\w+\\.get\\(\"|public\\s+(Map|List)\\s+\\w+\\s*\\(\\s*Map\\b"),
              false,
              "요청·응답 record(키 이름 그대로)"),
          new Rule(
              "javax",
              "javax.* 패키지",
              Pattern.compile(
                  "import\\s+javax\\.(servlet|annotation|validation|persistence|transaction|xml\\.bind|inject)\\b"),
              false,
              "jakarta.*(Boot 3 = Jakarta EE 10)"),
          new Rule(
              "model-and-view",
              "옛 MVC 컨트롤러(ModelAndView·Controller 상속·Struts Action)",
              Pattern.compile(
                  "ModelAndView|extends\\s+\\w*(Abstract|Simple|MultiAction)\\w*Controller|extends\\s+(Dispatch)?Action\\b"),
              false,
              "@RestController + record 응답"),
          new Rule(
              "legacy-date",
              "java.util.Date·SimpleDateFormat",
              Pattern.compile("java\\.util\\.Date|new\\s+SimpleDateFormat|Calendar\\.getInstance"),
              false,
              "java.time(LocalDate·LocalDateTime) — 형식 문자열은 같게"),
          new Rule(
              "biz-exception",
              "업무 오류 예외(오류 코드 문자열)",
              Pattern.compile(
                  "throw\\s+new\\s+\\w*(Biz|Business|Service)\\w*Exception\\s*\\(\\s*\""),
              false,
              "오류 코드 enum + @RestControllerAdvice(코드 값·문구 그대로)"));

  private BriefShifts() {}

  static List<Shift> of(BriefTx t, BriefSource src) {
    List<String> java = t.files().stream().filter(f -> f.endsWith(".java")).toList();
    List<String> xml = t.files().stream().filter(f -> f.endsWith(".xml")).toList();
    List<Shift> out = new ArrayList<>();
    for (Rule r : RULES) {
      if (r.xml()) {
        BriefSource.Snippet s = src.xmlLine(t.module(), r.p());
        if (s != null) {
          out.add(new Shift(r.id(), r.what(), s.where(), 1, r.to()));
        }
        continue;
      }
      boolean onXml = r.id().equals("ibatis-sqlmap") || r.id().equals("sql-substitution");
      BriefSource.Hit h = src.first(onXml ? xml : java, r.p());
      if (h != null) {
        out.add(new Shift(r.id(), r.what(), h.location(), h.count(), r.to()));
      }
    }
    if (t.mybatis()) {
      List<BriefSource.Statement> dyn =
          t.statements().stream().filter(x -> BriefCode.dynamic(x.body())).toList();
      BriefSource.Statement s = dyn.get(0);
      out.add(
          new Shift(
              "dynamic-sql",
              "동적 SQL 태그(isNotEmpty·iterate 등)",
              s.path() + ":" + s.line(),
              dyn.size(),
              "MyBatis 3 <if>·<foreach>·<where>"));
    }
    if (t.mci()) {
      out.add(new Shift("mci", "MCI 경유(채널 → 허브 → 백엔드)", "", 0, "채널·MCI·전문은 그대로, 수신부 뒤 백엔드만 바꾼다"));
    }
    if (!t.screen().isEmpty()
        && !t.screen().equals("API_ENDPOINT")
        && !t.screen().equals("BATCH_JOB")) {
      out.add(
          new Shift(
              "screen",
              "화면(JSP·RIA·XML)",
              t.x().location(),
              0,
              "화면은 그대로 — 거래코드 입구(호환 /tx.do, D-048)가 새 서비스를 부른다"));
    }
    return out;
  }

  /** 라이브러리 대응표 한 줄. */
  record Lib(String from, String to) {}

  /** 스택에서 아는 이름만 골라 Boot 3 대응을 단다. */
  static List<Lib> libraries(TechStack stack, boolean mybatis) {
    List<Lib> out = new ArrayList<>();
    if (stack == null) {
      return out;
    }
    for (StackItem i : stack.items()) {
      String to = target(i.name(), mybatis);
      if (!to.isEmpty()) {
        String from =
            i.name() + (i.versions().isEmpty() ? "" : " " + String.join(", ", i.versions()));
        if (out.stream().noneMatch(l -> l.from().equals(from))) {
          out.add(new Lib(from, to));
        }
      }
    }
    return out;
  }

  /** 이름 조각 → Boot 3 대응(앞에서부터 처음 맞는 것). iBATIS 는 SQL 층에 따라 따로. */
  private static final List<String[]> TARGETS =
      List.of(
          new String[] {"spring framework", "Spring Boot 3.5 (Spring Framework 6.2)"},
          new String[] {"mybatis", "mybatis-spring-boot-starter 3.0"},
          new String[] {"struts", "spring-boot-starter-web"},
          new String[] {"dbcp", "HikariCP(Boot 기본 풀)"},
          new String[] {"c3p0", "HikariCP(Boot 기본 풀)"},
          new String[] {"junit", "JUnit 5 (spring-boot-starter-test)"},
          new String[] {"servlet", "jakarta.servlet 6 (Tomcat 10.1)"},
          new String[] {"quartz", "spring-boot-starter-quartz"});

  private static String target(String name, boolean mybatis) {
    String n = name.toLowerCase(Locale.ROOT);
    if (n.equals("java")) {
      return "Java 21";
    }
    if (n.contains("ibatis")) {
      return mybatis
          ? "mybatis-spring-boot-starter 3.0 (MyBatis 3.5)"
          : Tr.t("spring-boot-starter-jdbc 의 JdbcClient");
    }
    if (n.contains("log4j") && !n.contains("2")) {
      return "SLF4J + Logback (spring-boot-starter-logging)";
    }
    for (String[] t : TARGETS) {
      if (n.contains(t[0])) {
        return Tr.t(t[1]);
      }
    }
    return "";
  }

  /** 원문 없이 쓴 표시(근거 위치 대신). */
  static String noSource() {
    return Tr.t("(원문 없음 — 그래프로만)");
  }
}
