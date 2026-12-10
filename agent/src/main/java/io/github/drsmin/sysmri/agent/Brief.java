package io.github.drsmin.sysmri.agent;

import io.github.drsmin.sysmri.core.pattern.Step;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 생성기에 줄 브리프(markdown, D-026): 거래 흐름(그래프 근거 위치) · 원본 소스 · SQL · 테이블 선언 · 대상 규칙 · 특성 케이스(원본이 실제로 낸
 * 결과). 사람·외부 에이전트·LLM 이 같은 문서를 읽는다. 원본 소스는 흐름이 지나는 파일과 그 파일이 같은 모듈에서 import 한 파일까지 싣는다.
 */
final class Brief {

  static final int MAX_FILE_LINES = 300;
  static final int MAX_IMPORTED = 8;
  static final int MAX_CASE_CHARS = 700;
  private static final Pattern IMPORT = Pattern.compile("(?m)^import\\s+([\\w.]+)\\s*;");

  private Brief() {}

  /** 대상 규칙(생성 계약). 검증 하네스가 이 규칙에 기대어 새 코드를 부른다. */
  static String contract(
      TransactionSlice s,
      String pkg,
      Set<String> outputFields,
      List<String> stateTables,
      List<ExternalPorts.Port> ports) {
    return contract(s, pkg, outputFields, stateTables, ports, CommonTypes.NONE);
  }

  /**
   * @param commons 이미 모은 프로젝트의 공통 타입(D-062) — 있으면 그것을 import 해 쓰라는 규칙을 더한다(원문은 브리프 끝 절)
   */
  static String contract(
      TransactionSlice s,
      String pkg,
      Set<String> outputFields,
      List<String> stateTables,
      List<ExternalPorts.Port> ports,
      CommonTypes commons) {
    List<String> keys = s.inputNames();
    List<String> lines =
        new ArrayList<>(
            List.of(
                "## 만들 것 (생성 규칙 — 검증이 이 규칙으로 새 코드를 부른다)",
                "",
                "- 대상 스택: **Java 21 · Spring Boot 3.4 (jakarta.\\*) · 생성자 주입 · Spring JDBC**(`JdbcClient` 또는"
                    + " `NamedParameterJdbcTemplate`). iBATIS·XML 빈 정의·`javax.*`·raw 타입을 쓰지 않는다.",
                "- 파일은 `src/main/java/` 아래, base 패키지 **`"
                    + pkg
                    + "`**. 빌드 파일(pom.xml·build.gradle)은 쓰지 않는다 — 통과하면 에이전트가 검증에 쓴 라이브러리 버전으로 Maven"
                    + " `pom.xml` 을 쓴다.",
                "- `@Service` 클래스 하나에 public 메서드 **`"
                    + s.serviceMethod()
                    + "(…)`** — 검증 대상이다. 매개변수는 record 하나"
                    + "(구성 요소 이름은 입력 키 "
                    + code(keys)
                    + " 중 쓰는 것, 타입 `String`) 또는 Map. 원본이 무시하는 키는 받지 않아도 된다.",
                "- 반환값은 원본과 같은 필드 이름 "
                    + code(List.copyOf(outputFields))
                    + " 을 가진 record(목록). null 필드와 없는 필드는 같게,"
                    + " 숫자는 값만 비교한다(long·BigDecimal 무관).",
                "- 업무 오류는 `code()` 메서드가 있는 예외로 던진다(원본 errCode 와 같은 값).",
                "- 화면용 REST 엔드포인트(`@RestController`, GET)도 같은 패키지에 둔다. 검증은 서비스 메서드로만 한다.",
                "- 검증 하네스가 `DataSource`·`JdbcClient`·`NamedParameterJdbcTemplate`·`JdbcTemplate` 빈만 넣고 base 패키지를"
                    + " 스캔한다(`@SpringBootApplication` 클래스는 뺀다). DB 는 H2(Oracle 모드)에 원본 스키마·시드를 넣은 것이다.",
                "- LLM 응답이면 파일마다 `<file path=\"src/main/java/…\">` … `</file>` 로 감싼다."));
    lines.addAll(boundaryRules(s.boundary()));
    lines.addAll(voBinding(s.inputs()));
    if (s.daoDirect()) {
      lines.add(
          "- **비정형 거래다 — 경계가 서비스 없이 DAO 를 바로 부른다**(`"
              + s.serviceClass().substring(s.serviceClass().lastIndexOf('.') + 1)
              + "#"
              + s.serviceMethod()
              + "`). 새 코드는 `@Service` 와 저장소(Repository)로 계층을 바로잡되, 동작은 DAO 그대로 둔다: 원본은 입력 검증·trim·"
              + "\"없음\" 오류 없이 SQL 결과를 그대로 돌려준다(행이 없으면 null). 서비스 계층 관행(값 검증·없으면 업무 오류)을 덧붙이지"
              + " 않는다 — 덧붙일 규칙이면 원본을 바꾸는 별도 결정이다. 원본 DAO 는 트랜잭션 선언 밖이다.");
    }
    if (volatileTime(s)) {
      lines.add(
          "- 결과의 `"
              + DbState.NOW
              + "` = 거래가 도는 동안 찍힌 시각(SQL 의 SYSDATE·`now()` 등)이다. 값 대신 \"그 순간에 찍혔나\"만 비교한다 —"
              + " 원본처럼 실행 시각을 내면 된다(타입은 `Timestamp`·`LocalDateTime` 무관).");
    }
    lines.add(
        "- 업무 오류가 아닌 예외(SQL 오류·숫자 변환 실패 등)는 잡지 말고 던진다. 원본 게이트웨이처럼 종류·메시지를 묻지 않고 시스템 오류"
            + " `SYSTEM_ERROR` 하나로 본다.");
    if (!stateTables.isEmpty()) {
      lines.add(
          "- **쓰기 거래다.** 응답뿐 아니라 거래 뒤 테이블 상태("
              + code(stateTables)
              + ")도 원본과 비교한다 — 바뀐 행(`db.<테이블>.removed`·`added`)이 같아야 한다. 거래 중에 찍힌 시각(SYSDATE 등)은"
              + " `"
              + DbState.NOW
              + "` 로 본다.");
      lines.add(
          "- 트랜잭션 경계는 원본과 같게: 원본 빈 구성의 트랜잭션 선언(아래 빈 구성)을 보고 서비스 메서드 하나를 트랜잭션 하나로 둔다. 중간에 실패하면"
              + " 원본이 되돌린 만큼 되돌려야 한다. 하네스는 `DataSourceTransactionManager`·`TransactionTemplate` 빈과"
              + " `@EnableTransactionManagement` 를 넣는다(`@Transactional` 을 쓸 수 있다 — 클래스는 final 이 아니어야 한다).");
    }
    lines.addAll(portRules(ports, pkg));
    if (!commons.isEmpty()) {
      lines.add(commons.rule());
    }
    lines.add("");
    return String.join("\n", lines);
  }

  /**
   * 외부 연동 포트 규칙(D-034·D-036). 응답·테이블에 흔적이 없어 옮기다 빠뜨리기 쉬운 호출(알림 등)과 바깥에서 값을 받아 오는 호출(실명확인 등)을 계약으로 못
   * 박는다. {@code ports} = 원본이 특성 케이스에서 실제로 부른 포트.
   */
  static List<String> portRules(List<ExternalPorts.Port> ports, String pkg) {
    if (ports.isEmpty()) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    List<ExternalPorts.Port> sends = ports.stream().filter(p -> !p.query()).toList();
    List<ExternalPorts.Port> queries = ports.stream().filter(ExternalPorts.Port::query).toList();
    if (!sends.isEmpty()) {
      out.add(
          "- **외부 부작용이 있다** — 원본은 결과를 돌려받지 않는 포트 "
              + signatures(sends)
              + " 로 바깥(알림 발송 등)에 내보낸다. 응답·테이블에는 흔적이 없어도 호출(`"
              + ExternalPorts.KEY
              + "`: 포트.메서드·인자·순서)을 원본과 비교한다.");
    }
    if (!queries.isEmpty()) {
      out.add(
          "- **값을 돌려받는 외부 연동이 있다** — 원본은 포트 "
              + signatures(queries)
              + " 로 바깥 시스템(대외계 조회 등)에서 값을 받아 쓴다. 검증은 원본이 받은 값(`"
              + ExternalPorts.KEY
              + "[].ret`)을 기록해 두고, 새 코드의 같은 포트.메서드 n번째 호출에 원본의 n번째 값을 돌려준다(재생). 호출(인자·순서)과"
              + " 받은 값으로 한 일(응답·오류·테이블)을 원본과 비교한다. 반환 타입은 원본과 같은 모양으로 둔다(문자열·숫자·record·List·Map).");
    }
    out.add(
        "- 새 코드도 **같은 이름의 인터페이스**("
            + String.join(", ", ports.stream().map(p -> "`" + p.simpleName() + "`").toList())
            + ")를 base 패키지 `"
            + pkg
            + "` 아래에 두고 생성자로 주입받아, 원본과 같은 순간·같은 인자(문구 포함)로 부른다. 원본이 부르지 않는 케이스(업무 오류 등)에서는"
            + " 부르지 않는다. **구현체는 만들지 않는다** — 하네스가 기록용 구현을 넣는다(운영 어댑터 SMS·푸시·대외계 등은 이 거래 밖에서 따로 옮긴다).");
    return out;
  }

  private static String signatures(List<ExternalPorts.Port> ports) {
    return String.join(
        ", ",
        ports.stream()
            .flatMap(p -> p.methods().stream().map(m -> "`" + p.simpleName() + "." + m + "`"))
            .toList());
  }

  /** SQL 에 실행 시각 함수가 있나(SYSDATE·SYSTIMESTAMP·CURRENT_TIMESTAMP·NOW()). */
  static boolean volatileTime(TransactionSlice s) {
    Pattern p =
        Pattern.compile(
            "\\b(SYSDATE|SYSTIMESTAMP|CURRENT_TIMESTAMP|CURRENT_DATE|NOW\\s*\\()",
            Pattern.CASE_INSENSITIVE);
    return s.queries().stream().anyMatch(q -> p.matcher(q.source() + "\n" + q.sql()).find());
  }

  /** MCI 경유 거래의 경계 규칙(D-029). 새 서비스는 MCI 수신부 뒤에 선다 — 채널·허브·전문은 그대로다. */
  static List<String> boundaryRules(Boundary b) {
    return switch (b.kind()) {
      case TX -> List.of();
      case MCI_HTTP ->
          List.of(
              "- **MCI HTTP 경유 거래다**("
                  + b.label()
                  + "). 채널·MCI 허브는 그대로 두고 허브가 부르는 백엔드만 바꾼다. 허브는 요청 매개변수(문자열)를 Map 으로 넘기고, 반환값을"
                  + " 응답 `body` 에 싣는다(`rspCode` 00). 원본 수신부는 업무 오류도 허브에 실패 하나로 돌려주지만, 검증은 서비스 경계에서 하므로"
                  + " 원본과 같은 `code()` 를 던진다.",
              "- **응답도 비교한다(결과의 `mci`)**: 허브는 반환값을 Java 직렬화로 채널에 보낸다. 채널은 JDK 타입(`List`·`Map`·`String`·숫자·"
                  + "날짜)과 채널 클래스패스에 있는 클래스만 읽는다(백엔드 모듈 클래스는 채널에 없다) — 새 record·DTO 를 그대로 돌려주면 `mci.channel` 이 \"읽지 못함\" 이 된다."
                  + " 직렬화 가능한 JDK 타입(예: 행마다 `LinkedHashMap`)으로 돌려준다.");
      case MCI_TCP ->
          List.of(
              "- **MCI TCP 고정길이 전문 경유 거래다**("
                  + b.label()
                  + "). 채널·전문 레이아웃은 그대로 두고 수신부가 부르는 백엔드만 바꾼다. 개별부 레이아웃 = "
                  + b.telegram().describe()
                  + " (EUC-KR 바이트).",
              "- 입력은 수신부가 레이아웃으로 잘라 앞뒤 공백을 뗀 값이다: **레이아웃 필드가 늘 모두 온다**(안 보낸 값 = 빈 문자열, 긴 값은"
                  + " 바이트 길이에서 잘림, 숫자 필드는 0 채움 그대로 예 `000000000010000`). 레이아웃에 없는 키는 오지 않는다. 아래 특성"
                  + " 케이스 입력이 이미 그 값이다.",
              "- **응답 전문도 비교한다(결과의 `mci`)**: 수신부는 반환값이 `Map` 이고 응답 레이아웃이 있으면 그 레이아웃으로 응답"
                  + " 개별부를 조립하고(필드 이름 = Map 키, 값은 `String.valueOf` 후 앞뒤 공백 뗌, 문자는 공백·숫자는 0 채움, 없는 키는 빈 값),"
                  + " 아니면 `String.valueOf` 로 싣는다. 예외는 종류 무관 응답코드 `99`·빈 본문. 반환 타입을 원본과 같게(Map 이면 Map,"
                  + " 문자열이면 문자열) 둔다 — record 를 돌려주면 레이아웃 조립 대신 `Record[…]` 문자열이 실린다.",
              b.response() == null
                  ? "- 응답 레이아웃이 없어 본문 문자열(`mci.body`)을 그대로 비교한다."
                  : "- 채널은 응답 개별부를 레이아웃 "
                      + b.response().id()
                      + " = "
                      + b.response().describe()
                      + " 대로 읽는다(`mci.fields`, 앞뒤 공백은 뗀다). "
                      + (b.response().openField() == null
                          ? "레이아웃보다 긴 본문은 `mci.overflow` 로 드러난다 — 넘는 바이트는 채널이 읽지 못한다."
                          : "마지막 필드 `"
                              + b.response().openField()
                              + "` 는 채널이 본문 끝까지 잘라 읽는다 — 레이아웃보다 긴 본문은 넘는 바이트까지 그 필드 값이 된다."));
    };
  }

  /** 문자열 속 시각 표지 앞부분(D-032, {@link TimeText}). */
  static final String TIME_TEXT = DbState.NOW.substring(0, DbState.NOW.length() - 1) + " ";

  static String write(
      TransactionSlice s,
      Path root,
      String contract,
      List<String> ddl,
      List<CharacterizationCase> cases,
      Map<String, Object> golden)
      throws IOException {
    StringBuilder sb = new StringBuilder();
    sb.append("# 현대화 브리프 — ").append(s.name()).append(" (").append(s.txCode()).append(")\n\n");
    sb.append(
        "원본 거래를 같은 동작의 새 코드로 옮긴다. 아래 특성 케이스는 **원본을 실제로 돌려 얻은 결과**이고, 새 코드는 모든 케이스에서"
            + " 같은 결과를 내야 통과한다.\n\n");
    sb.append("- 진입점 `")
        .append(s.entry())
        .append("` · 패턴 ")
        .append(s.pattern())
        .append(" · 경계 ")
        .append(s.boundary().label())
        .append("\n");
    sb.append("- 백엔드 `")
        .append(s.serviceClass())
        .append('#')
        .append(s.serviceMethod())
        .append("`\n\n");
    sb.append("## 흐름 (그래프 근거)\n\n| 단계 | 노드 | 위치 |\n| --- | --- | --- |\n");
    for (Step st : s.steps()) {
      sb.append("| ")
          .append(st.stage())
          .append(" | `")
          .append(st.ref())
          .append("` | ")
          .append(st.location())
          .append(" |\n");
    }
    sb.append('\n').append(contract);
    if (AgentJson.write(golden).contains(TIME_TEXT)) {
      sb.append(
          "- 결과의 `"
              + TIME_TEXT
              + "형식>` = 거래가 도는 동안 **문자열로** 찍힌 시각이다(예: `yyyyMMddHHmmss`). 값은 그 순간이면 되지만 형식은 원본과"
              + " 같아야 한다 — 채널·전문 레이아웃이 그 형식으로 읽는다(ISO 문자열을 내면 다르다).\n");
    }
    sb.append('\n');
    sb.append("## 원본 소스\n\n");
    for (String f : sourceFiles(s, root)) {
      sb.append("### ")
          .append(f)
          .append("\n\n```")
          .append(lang(f))
          .append('\n')
          .append(head(root.resolve(f)))
          .append("```\n\n");
    }
    for (SliceQuery q : s.queries()) {
      sb.append("### SQL `")
          .append(q.id())
          .append("` (")
          .append(q.location())
          .append(")\n\n```xml\n")
          .append(q.source())
          .append("```\n\n");
    }
    sb.append("## 테이블 선언\n\n```sql\n");
    ddl.forEach(d -> sb.append(d).append(";\n\n"));
    sb.append("```\n\n## 특성 케이스 (원본 결과, ").append(cases.size()).append("개)\n\n");
    sb.append("| id | 바꾼 것 | 입력 | 원본 결과 |\n| --- | --- | --- | --- |\n");
    for (CharacterizationCase c : cases) {
      sb.append("| ")
          .append(c.id())
          .append(" | ")
          .append(c.label())
          .append(" | `")
          .append(cell(AgentJson.write(c.input())))
          .append("` | `")
          .append(cell(clip(AgentJson.write(golden.get(c.id())))))
          .append("` |\n");
    }
    return sb.toString();
  }

  /**
   * 거래코드 뒤 경로가 지나는 원본 파일 + 같은 모듈에서 import 한 파일 + 백엔드 클래스가 나오는 빈 구성 XML(분석 루트 기준 경로, 나온 순서). 빈 구성에는
   * 인터페이스 주입의 구현체(수수료 정책)와 트랜잭션 선언이 있다.
   */
  static List<String> sourceFiles(TransactionSlice s, Path root) throws IOException {
    Set<String> files = new LinkedHashSet<>(s.sourceFiles());
    for (Step st : s.steps()) {
      if (st.stage().equals("DAO")) {
        files.add(SliceBuilder.file(st.location()));
      }
    }
    Path src = s.legacyModule().resolve("src/main/java");
    Set<String> imported = new TreeSet<>();
    for (String f : List.copyOf(files)) {
      Matcher m = IMPORT.matcher(Files.readString(root.resolve(f), StandardCharsets.UTF_8));
      while (m.find()) {
        Path p = src.resolve(m.group(1).replace('.', '/') + ".java");
        if (Files.isRegularFile(p)) {
          imported.add(root.relativize(p).toString().replace('\\', '/'));
        }
      }
    }
    imported.stream().limit(MAX_IMPORTED).forEach(files::add);
    if (s.writes()) {
      files.addAll(beanXml(s, root));
    }
    return List.copyOf(files);
  }

  /** 백엔드 클래스가 나오거나 트랜잭션을 선언한 Spring 빈 구성 XML. */
  private static List<String> beanXml(TransactionSlice s, Path root) throws IOException {
    List<String> files = new ArrayList<>();
    Path res = s.legacyModule().resolve("src/main/resources");
    if (Files.isDirectory(res)) {
      try (java.util.stream.Stream<Path> w = Files.walk(res)) {
        for (Path p : w.filter(p -> p.toString().endsWith(".xml")).sorted().toList()) {
          String t = Files.readString(p, StandardCharsets.UTF_8);
          if (t.contains("<beans")
              && (t.contains(s.serviceClass())
                  || t.contains("<tx:advice")
                  || t.contains("<aop:config"))) {
            files.add(root.relativize(p).toString().replace('\\', '/'));
          }
        }
      }
    }
    return files;
  }

  private static String head(Path f) throws IOException {
    List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
    StringBuilder sb = new StringBuilder();
    lines.stream().limit(MAX_FILE_LINES).forEach(l -> sb.append(l).append('\n'));
    if (lines.size() > MAX_FILE_LINES) {
      sb.append("// … ").append(lines.size() - MAX_FILE_LINES).append("줄 더\n");
    }
    return sb.toString();
  }

  private static String lang(String f) {
    int i = f.lastIndexOf('.');
    return i < 0 ? "" : f.substring(i + 1).toLowerCase(Locale.ROOT);
  }

  private static String code(List<String> names) {
    return names.isEmpty() ? "(없음)" : "`" + String.join("`, `", names) + "`";
  }

  private static String clip(String s) {
    return s.length() <= MAX_CASE_CHARS ? s : s.substring(0, MAX_CASE_CHARS) + " …";
  }

  private static String cell(String s) {
    return s.replace("|", "\\|").replace("`", "'");
  }

  /** 원본이 입력 Map 을 VO 에 바인딩하면(D-038) 키가 소스에 문자열로 드러나지 않는다 — 어느 VO 의 어느 속성인지 알린다. */
  static List<String> voBinding(List<InputKey> inputs) {
    Map<String, List<String>> byVo = new java.util.LinkedHashMap<>();
    Map<String, List<String>> numbers = new java.util.LinkedHashMap<>();
    for (InputKey k : inputs) {
      if (k.boundTo() != null) {
        byVo.computeIfAbsent(k.boundTo(), v -> new ArrayList<>()).add(k.name());
        if (k.numeric()) {
          numbers.computeIfAbsent(k.boundTo(), v -> new ArrayList<>()).add(k.name());
        }
      }
    }
    List<String> out = new ArrayList<>();
    byVo.forEach(
        (vo, names) ->
            out.add(
                "- 원본은 입력 Map 을 `"
                    + vo.substring(vo.lastIndexOf('.') + 1)
                    + "` 에 바인딩해 "
                    + code(names)
                    + " 를 받는다(키 = VO 속성 이름)."
                    + (numbers.containsKey(vo)
                        ? " 숫자 속성 "
                            + code(numbers.get(vo))
                            + " 은 원본 바인더가 문자열을 변환한다 — 빈 값·숫자 아닌 값의 결과는 특성 케이스(원본 결과)를 따른다."
                        : "")));
    return out;
  }
}
