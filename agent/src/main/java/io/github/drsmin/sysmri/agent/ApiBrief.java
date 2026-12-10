package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** REST API 현대화 브리프(D-095): 원본 핸들러·닿는 코드·공통 처리(예외 처리기·Aspect)·SQL·테이블·특성 케이스와 생성 규칙. */
final class ApiBrief {

  static final int MAX_FILE_LINES = 300;
  static final int MAX_FILES = 14;
  static final int MAX_CASE_CHARS = 900;
  static final int MAX_MESSAGE_CHARS = 6000;
  private static final Pattern IMPORT = Pattern.compile("(?m)^import\\s+([\\w.]+)\\s*;");

  private ApiBrief() {}

  /**
   * 브리프 입력.
   *
   * @param pkg 새 코드 base 패키지
   * @param common 모듈의 공통 처리 파일({@code @ControllerAdvice}·{@code @Aspect}, 분석 루트 기준)
   * @param messages 원본 메시지 묶음 파일(분석 루트 기준)
   * @param ddl 닿는 테이블의 CREATE 문
   * @param run 원본 실행 결과(상태 비교 테이블·케이스·기대값)
   */
  record Inputs(
      ApiSlice s,
      String pkg,
      List<String> common,
      List<String> messages,
      List<String> ddl,
      ApiRun run) {}

  /** {@code root} 는 분석 루트. */
  static String write(Path root, Inputs in) throws IOException {
    ApiSlice s = in.s();
    StringBuilder sb = new StringBuilder(overview(s));
    sb.append(contract(s, in.pkg(), in.run().state(), !in.messages().isEmpty())).append('\n');
    sb.append("## 원본 소스\n\n");
    sources(sb, root, in);
    for (SliceQuery q : s.queries()) {
      sb.append("### SQL `")
          .append(q.id())
          .append("` (")
          .append(q.location())
          .append(")\n\n```xml\n")
          .append(q.source())
          .append("```\n\n");
    }
    messages(sb, root, in.messages());
    sb.append("## 테이블 선언 (검증 DB = H2 MySQL 모드)\n\n```sql\n");
    in.ddl().forEach(d -> sb.append(d.strip()).append(";\n\n"));
    sb.append("```\n\n");
    cases(sb, in.run());
    return sb.append('\n').toString();
  }

  private static String overview(ApiSlice s) {
    StringBuilder sb = new StringBuilder();
    sb.append("# 현대화 브리프 — API `").append(s.verb()).append(' ').append(s.path()).append("`\n\n");
    sb.append("- 진입점 `")
        .append(s.entry())
        .append("` · 패턴 ")
        .append(s.pattern().isEmpty() ? "-" : s.pattern())
        .append('\n');
    sb.append("- 원본 핸들러 `")
        .append(s.handlerClass())
        .append('#')
        .append(s.handlerMethod())
        .append("` (")
        .append(s.handlerFile())
        .append(")\n");
    List<String> ps = new ArrayList<>();
    for (ApiSlice.Param p : s.params()) {
      ps.add(
          "`"
              + p.name()
              + "`("
              + label(p.kind())
              + ", "
              + p.type()
              + (p.required() ? ", 필수" : "")
              + ")");
    }
    sb.append("- 매개변수: ").append(ps.isEmpty() ? "없음" : String.join(" · ", ps)).append('\n');
    if (!s.bodyKeys().isEmpty()) {
      sb.append("- 본문 키(SQL·코드가 읽는 것): ").append(code(s.bodyKeys())).append('\n');
    }
    sb.append("- 테이블 ")
        .append(String.join(", ", s.tables()))
        .append(" · SQL ")
        .append(s.queries().size())
        .append("개\n\n");
    return sb.toString();
  }

  private static void sources(StringBuilder sb, Path root, Inputs in) throws IOException {
    ApiSlice s = in.s();
    Set<String> files = new LinkedHashSet<>(s.sourceFiles());
    files.addAll(imported(root, s.handlerFile(), s.module()));
    files.addAll(in.common());
    for (String c : in.common()) {
      files.addAll(imported(root, c, s.module()));
    }
    int n = 0;
    for (String f : files) {
      if (n++ >= MAX_FILES) {
        sb.append("… 파일 ").append(files.size() - MAX_FILES).append("개 더 있음(생략)\n\n");
        break;
      }
      sb.append("### ")
          .append(f)
          .append("\n\n```java\n")
          .append(head(root.resolve(f)))
          .append("```\n\n");
    }
  }

  private static void messages(StringBuilder sb, Path root, List<String> messages)
      throws IOException {
    for (String m : messages) {
      String t = Files.readString(root.resolve(m), StandardCharsets.UTF_8);
      sb.append("### 메시지 묶음 ")
          .append(m)
          .append("\n\n```\n")
          .append(
              t.length() > MAX_MESSAGE_CHARS ? t.substring(0, MAX_MESSAGE_CHARS) + "\n… (생략)\n" : t)
          .append(t.endsWith("\n") ? "" : "\n")
          .append("```\n\n");
    }
  }

  private static void cases(StringBuilder sb, ApiRun run) {
    sb.append("## 특성 케이스 (원본을 실제로 돌린 결과, ").append(run.cases().size()).append("개)\n\n");
    sb.append("요청 → 원본 응답(`status`·`body`")
        .append(run.state().isEmpty() ? "" : "·요청 뒤 테이블 차이 `db`")
        .append("). 새 코드도 같은 요청에 같은 값을 내야 한다.\n\n");
    for (CharacterizationCase c : run.cases()) {
      sb.append("- **")
          .append(c.id())
          .append("** ")
          .append(c.label())
          .append(" — `")
          .append(c.input().get("method"))
          .append(' ')
          .append(c.input().get("path"));
      if (c.input().containsKey("query")) {
        sb.append("` 쿼리 `").append(c.input().get("query"));
      }
      if (c.input().containsKey("body")) {
        sb.append("` 본문 `").append(c.input().get("body"));
      }
      sb.append("`\n  → `").append(clip(AgentJson.write(run.golden().get(c.id())))).append("`\n");
    }
  }

  static String contract(ApiSlice s, String pkg, List<String> state, boolean messages) {
    List<String> l = new ArrayList<>();
    l.add("## 만들 것 (생성 규칙 — 검증이 이 규칙으로 새 코드를 부른다)");
    l.add("");
    l.add(
        "- 대상 스택: **Java 21 · Spring Boot 3.4 (jakarta.\\*) · 생성자 주입 · Spring JDBC**(`JdbcClient` 또는"
            + " `NamedParameterJdbcTemplate`). MyBatis·`SqlSessionTemplate`·매퍼 XML·`javax.*`·lombok·raw 타입을 쓰지 않는다 — SQL 은 문자열로 옮기고"
            + " 동적 조건(`<if>`)은 Java 로 푼다.");
    l.add(
        "- 파일은 `src/main/java/` 아래, base 패키지 **`"
            + pkg
            + "`**. 빌드 파일은 쓰지 않는다(통과하면 에이전트가 `pom.xml` 을 쓴다).");
    l.add(
        "- `@RestController` 에 **`"
            + s.verb()
            + " "
            + s.path()
            + "`** 핸들러 하나(같은 경로 변수 이름·쿼리 이름·JSON 본문). 원본 HTTP"
            + " 계약이 곧 거래 경계다 — 화면(SPA)은 바뀌지 않는다.");
    l.add(
        "- 계층: 컨트롤러 → `@Service` → 저장소(`@Repository`, JdbcClient). 원본이 서비스 없이 컨트롤러에서 SQL 을 바로 부르면(P08) 계층은"
            + " 바로잡되 동작(검사 순서·오류 코드·빈 결과 처리)은 원본 그대로 둔다. 원본에 없는 검증·기본값을 덧붙이지 않는다.");
    l.add(
        "- 응답은 원본과 **같은 HTTP 상태와 JSON 본문**: 필드 이름·값·빈 문자열이 같아야 한다(키 순서·숫자 타입은 안 보고, null 필드와 없는 필드는 같게 본다)."
            + " 원본 공통 응답 타입(아래 원문)의 필드를 그대로 둔 record·클래스로 옮긴다. 결과 행 Map 의 키는 원본 MyBatis 설정"
            + "(`mapUnderscoreToCamelCase`·결과 Map 타입)이 만든 이름 그대로다 — 아래 케이스 결과를 본다.");
    l.add(
        "- 예외 → 응답 규칙은 원본 예외 처리기(`@ControllerAdvice`, 아래 원문)를 base 패키지의 `@RestControllerAdvice` 로 옮긴다."
            + " 처리기가 못 잡는 예외는 하네스가 `status 500 · body SYSTEM_ERROR` 로 본다.");
    if (messages) {
      l.add(
          "- 오류 문구가 메시지 묶음에서 오면 `MessageSource` 로 원본처럼 찾는다. **묶음 파일은 쓰지 않는다** — 에이전트가 원본 묶음(아래 원문)을"
              + " 같은 경로의 UTF-8 `.properties` 로 옮겨 싣고(XML 은 바꿔서) 하네스가 그것으로 `messageSource` 빈을 넣는다. 요청 로캘은"
              + " MockMvc 기본(영어)이라 영어 묶음에 없는 키는 기본 묶음으로 간다 — 키를 더하거나 번역하지 않는다.");
    }
    l.add(
        "- 원본 `@Aspect` 가 SQL 매개변수나 응답을 바꾸면(감사 컬럼 값 등, 아래 원문) 그 동작을 새 코드에 **명시적으로** 옮긴다 — Aspect 를 다시"
            + " 만들지 않는다.");
    l.add(
        "- 검증 하네스: base 패키지를 스캔하고(`@SpringBootApplication` 클래스는 뺀다) `DataSource`·`JdbcClient`·"
            + "`NamedParameterJdbcTemplate`·`JdbcTemplate`·`DataSourceTransactionManager`·`TransactionTemplate` 과"
            + " `@EnableTransactionManagement` 를 넣는다. `@RestController` 빈 전부와 `@RestControllerAdvice` 빈을 MockMvc 에 올려 원본과 같은"
            + " 요청을 보낸다. JSON 은 Spring Boot 기본 Jackson 설정이다. DB 는 H2(MySQL 모드)에 원본 스키마·시드를 넣은 것이다.");
    if (!state.isEmpty()) {
      l.add(
          "- **쓰기 API 다.** 응답뿐 아니라 요청 뒤 테이블 상태("
              + code(state)
              + ")도 비교한다 — 바뀐 행(`db.<테이블>.removed`·`added`)이"
              + " 같아야 한다. 요청 중에 찍힌 시각(`NOW()`·`CURRENT_TIMESTAMP`)은 `"
              + DbState.NOW
              + "` 로 본다. 원본처럼 트랜잭션 하나로 둔다.");
    }
    l.add(
        "- LLM 응답이면 파일마다 `<file path=\"src/main/java/…\">` … `</file>` 로 감싼다(자원은 `src/main/resources/…`).");
    l.add("");
    return String.join("\n", l);
  }

  /** 파일이 import 하는 모듈 안 타입의 원문(분석 루트 기준). */
  static List<String> imported(Path root, String file, Path module) throws IOException {
    String src = Files.readString(root.resolve(file), StandardCharsets.UTF_8);
    Path java = module.resolve("src/main/java");
    List<String> out = new ArrayList<>();
    Matcher m = IMPORT.matcher(src);
    while (m.find()) {
      Path f = java.resolve(m.group(1).replace('.', '/') + ".java");
      if (Files.isRegularFile(f)) {
        out.add(root.relativize(f).toString().replace('\\', '/'));
      }
    }
    return out;
  }

  private static String head(Path f) throws IOException {
    List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < Math.min(lines.size(), MAX_FILE_LINES); i++) {
      sb.append(lines.get(i)).append('\n');
    }
    if (lines.size() > MAX_FILE_LINES) {
      sb.append("// … ").append(lines.size() - MAX_FILE_LINES).append("줄 생략\n");
    }
    return sb.toString();
  }

  private static String label(ApiSlice.Kind k) {
    return switch (k) {
      case PATH -> "경로 변수";
      case QUERY -> "쿼리";
      case BODY -> "JSON 본문";
    };
  }

  private static String code(List<String> names) {
    return String.join(", ", names.stream().map(n -> "`" + n + "`").toList());
  }

  private static String clip(String s) {
    return s.length() <= MAX_CASE_CHARS ? s : s.substring(0, MAX_CASE_CHARS) + " …";
  }
}
