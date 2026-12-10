package io.github.drsmin.sysmri.agent;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 게이트웨이 업그레이드 판정(D-054) 사례를 거래 표·그래프에서 뽑는다(D-055). 손으로 적던 {@code cases.txt} 가 거래코드·인터페이스를 빠뜨리지 않게
 * 한다.
 *
 * <ul>
 *   <li>거래 = 백엔드 메서드 노드의 {@code gateway.routes}(거래코드 표 {@code tx.code}·MCI 인터페이스 표 {@code mci.id})
 *       — 채널이 부르지 않는 거래코드도 든다
 *   <li>입력 키·값 = 특성 케이스와 같은 규칙({@link SliceBuilder#backendInputs}·{@link InputCases}): 공용 시드 + 그 거래
 *       추가 시드의 값, 키 하나씩 바꾸기, 그 거래 업무 케이스 파일({@code cases/<코드>.tsv})
 *   <li>MCI TCP 는 요청 전문 레이아웃 필드 순서·길이·숫자 여부로 조립(빠진 필드는 빈 값 — 채널은 모든 필드를 보낸다)
 *   <li>게이트웨이 규약 사례: 없는 코드(종류마다), 거래코드 머리 없음(/tx.do), 짧은 전문(TCP), 끝에 거래마다 기준 케이스 한 번 더(쓰기 뒤 상태)
 * </ul>
 *
 * <p>줄 형식은 {@code compare.sh} 가 읽는 {@code 이름 종류 코드 인자…}(인자는 셸 따옴표). 쓰기 거래가 섞여 순서가 곧 DB 상태다 — 전·후 같은
 * 순서로 돌려 견주므로 맞다.
 */
public final class GatewayCases {

  /**
   * 거래 하나.
   *
   * @param kind tx(거래코드 /tx.do)·mci(MCI HTTP /mci.do)·tcp(MCI TCP 전문)
   * @param code 거래코드·인터페이스 ID
   * @param method 백엔드 메서드 노드 id
   * @param layout TCP 요청 레이아웃 id(아니면 null)
   */
  public record Route(String kind, String code, String method, String layout) {}

  /**
   * @param routes 거래(종류·코드 순)
   * @param lines {@code cases.txt} 줄(주석 포함)
   * @param notes 사람이 볼 것(입력 키를 못 찾은 거래 등)
   */
  public record Result(List<Route> routes, List<String> lines, List<String> notes) {
    public long caseCount() {
      return lines.stream().filter(l -> !l.startsWith("#")).count();
    }
  }

  private GatewayCases() {}

  /**
   * @param root 분석 루트(백엔드 원문을 읽는다)
   * @param module 모듈 경로 접두(빈 값이면 전부)
   * @param db 스키마·시드 폴더({@code seed.sql}·{@code cases/<코드>.seed.sql}·{@code cases/<코드>.tsv})
   */
  public static Result of(CodeGraph graph, Path root, String module, Path db) throws IOException {
    String prefix = module == null || module.isBlank() ? "" : module.replaceAll("/+$", "") + "/";
    List<Route> routes = routes(graph, prefix);
    SliceBuilder slices = new SliceBuilder(graph, null, root);
    List<String> seed = seed(db.resolve("seed.sql"));
    List<String> lines = new ArrayList<>();
    List<String> notes = new ArrayList<>();
    lines.add(
        "# sysmri gateway-cases (D-055) — 이름 종류 코드 인자… · 거래 표·그래프에서 뽑았다. 쓰기 거래가 섞여 순서가 곧 DB 상태다");
    Map<Route, String> base = new LinkedHashMap<>();
    Ctx x = new Ctx(graph, root, slices, seed, db, lines, notes, base);
    for (Route r : routes) {
      route(r, x);
    }
    protocol(routes, base, lines);
    lines.add("# ── 앞 거래들이 바꾼 상태에서 거래마다 기준 케이스 한 번 더");
    base.forEach(
        (r, args) ->
            lines.add(
                r.kind()
                    + "-"
                    + r.code().toLowerCase(Locale.ROOT)
                    + "-after "
                    + r.kind()
                    + " "
                    + r.code()
                    + args));
    if (routes.isEmpty()) {
      notes.add(
          "모듈 "
              + (prefix.isEmpty() ? "(전체)" : prefix)
              + " 에 거래 표(gateway.routes)가 없다 — 분석 루트·모듈 경로를 확인");
    }
    return new Result(routes, lines, notes);
  }

  /** 사례를 모으는 동안 같이 쓰는 것. */
  private record Ctx(
      CodeGraph graph,
      Path root,
      SliceBuilder slices,
      List<String> seed,
      Path db,
      List<String> lines,
      List<String> notes,
      Map<Route, String> base) {}

  /** 거래 하나의 사례 줄. 입력 키를 못 구하면 알림만. */
  private static void route(Route r, Ctx x) throws IOException {
    CodeGraph graph = x.graph();
    Path root = x.root();
    Path db = x.db();
    List<String> lines = x.lines();
    List<String> notes = x.notes();
    List<InputKey> keys;
    Telegram telegram = null;
    try {
      keys = x.slices().backendInputs(r.method());
      if (r.layout() != null) {
        telegram = new BoundaryResolver(graph, root).telegram(r.layout());
        if (telegram == null) {
          notes.add(r.code() + ": 요청 전문 레이아웃 " + r.layout() + " 을 그래프에서 못 찾았다 — 건너뜀");
          return;
        }
        keys = BoundaryResolver.telegramInputs(telegram, keys);
      }
    } catch (UnsupportedTransactionException e) {
      notes.add(r.code() + ": " + e.getMessage());
      return;
    }
    if (keys.isEmpty()) {
      notes.add(r.code() + ": 입력 키를 못 찾았다(" + r.method() + ") — 기준 케이스 하나만");
    }
    List<String> values = new ArrayList<>(x.seed());
    values.addAll(seed(db.resolve("cases").resolve(r.code() + ".seed.sql")));
    Path caseFile = db.resolve("cases").resolve(r.code() + ".tsv");
    List<CaseFile.Row> extra = Files.isRegularFile(caseFile) ? CaseFile.read(caseFile) : List.of();
    List<CharacterizationCase> cases =
        InputCases.derive(keys, SqlTexts.insertedValues(values), extra);
    lines.add("# ── " + r.kind() + " " + r.code() + " → " + r.method() + " · 키 " + names(keys));
    String stem = r.kind() + "-" + r.code().toLowerCase(Locale.ROOT);
    java.util.Set<String> sent = new java.util.HashSet<>();
    for (CharacterizationCase c : cases) {
      String args = args(r, telegram, keys, c.input());
      if (!sent.add(args)) {
        continue; // TCP: 안 보냄·빈 값은 같은 전문이다
      }
      lines.add("# " + stem + "-" + c.id() + " " + c.label().replace('\n', ' '));
      lines.add(stem + "-" + c.id() + " " + r.kind() + " " + r.code() + args);
      x.base().putIfAbsent(r, args);
    }
  }

  /** 게이트웨이 규약 사례: 종류마다 없는 코드, 거래코드 머리 없음(/tx.do), 짧은 전문(TCP). */
  private static void protocol(List<Route> routes, Map<Route, String> base, List<String> lines) {
    lines.add("# ── 게이트웨이 규약: 없는 코드 · 거래코드 머리 없음 · 짧은 전문");
    for (String kind : List.of("tx", "mci", "tcp")) {
      Route first = routes.stream().filter(r -> r.kind().equals(kind)).findFirst().orElse(null);
      if (first == null) {
        continue;
      }
      String unknown = unknownCode(first.code());
      lines.add(
          kind + "-unknown " + kind + " " + unknown + (kind.equals("tcp") ? " 'a:5=1'" : " 'a=1'"));
      String args = base.get(first);
      if (kind.equals("tx") && args != null) {
        lines.add("tx-noheader tx -" + args);
      }
      if (kind.equals("tcp") && args != null) {
        int sp = args.indexOf(' ', 1);
        lines.add(
            "tcp-"
                + first.code().toLowerCase(Locale.ROOT)
                + "-short tcp "
                + first.code()
                + (sp < 0 ? args : args.substring(0, sp)));
      }
    }
  }

  /** 그래프의 거래 표 줄 → 거래. 종류·코드 순. */
  static List<Route> routes(CodeGraph graph, String prefix) {
    List<Route> out = new ArrayList<>();
    for (CodeNode n : graph.nodes().values()) {
      String g = n.attributes().get("gateway.routes");
      if (g == null
          || !(prefix.isEmpty() || (n.location() != null && n.location().startsWith(prefix)))) {
        continue;
      }
      for (String line : g.split("\n")) {
        Map<String, String> a = pairs(line);
        if (a.containsKey("tx.code")) {
          out.add(new Route("tx", a.get("tx.code"), n.id(), null));
        } else if (a.containsKey("mci.id")) {
          boolean tcp = "tcp".equalsIgnoreCase(a.get("mci.protocol"));
          out.add(
              new Route(
                  tcp ? "tcp" : "mci", a.get("mci.id"), n.id(), tcp ? a.get("mci.layout") : null));
        }
      }
    }
    List<String> order = List.of("tx", "mci", "tcp");
    out.sort(Comparator.comparing((Route r) -> order.indexOf(r.kind())).thenComparing(Route::code));
    return out;
  }

  private static Map<String, String> pairs(String line) {
    Map<String, String> a = new LinkedHashMap<>();
    for (String kv : line.trim().split(" ")) {
      int eq = kv.indexOf('=');
      if (eq > 0) {
        a.put(kv.substring(0, eq), kv.substring(eq + 1));
      }
    }
    return a;
  }

  /** 셸 인자(앞 공백 포함). TCP 는 레이아웃 필드 전부(빠진 값 = 빈 값), 정수면 숫자 정렬. */
  private static String args(Route r, Telegram t, List<InputKey> keys, Map<String, String> input) {
    StringBuilder sb = new StringBuilder();
    if (t != null) {
      for (Telegram.Field f : t.fields()) {
        String v = input.getOrDefault(f.name(), "");
        boolean num = f.numeric() && v.strip().matches("\\d+");
        sb.append(' ')
            .append(
                quote(
                    f.name() + ":" + f.length() + (num ? "n" : "") + "=" + (num ? v.strip() : v)));
      }
      return sb.toString();
    }
    for (InputKey k : keys) {
      if (input.containsKey(k.name())) {
        sb.append(' ').append(quote(k.name() + "=" + input.get(k.name())));
      }
    }
    return sb.isEmpty() ? " 'sysmri=1'" : sb.toString();
  }

  /** 같은 모양의 없는 코드(영문 → Z, 숫자 → 9). */
  static String unknownCode(String code) {
    StringBuilder sb = new StringBuilder();
    for (char c : code.toCharArray()) {
      sb.append(Character.isDigit(c) ? '9' : Character.isLetter(c) ? 'Z' : c);
    }
    return sb.toString();
  }

  static String quote(String s) {
    return "'" + s.replace("'", "'\\''") + "'";
  }

  private static String names(List<InputKey> keys) {
    return keys.isEmpty() ? "(없음)" : String.join(",", keys.stream().map(InputKey::name).toList());
  }

  private static List<String> seed(Path f) throws IOException {
    return Files.isRegularFile(f)
        ? SqlTexts.statements(Files.readString(f, StandardCharsets.UTF_8))
        : List.of();
  }

  /** {@code cases.txt} 본문. */
  public static String text(Result r) {
    StringBuilder sb = new StringBuilder();
    r.notes().forEach(n -> sb.append("# 알림: ").append(n.replace('\n', ' ')).append('\n'));
    r.lines().forEach(l -> sb.append(l).append('\n'));
    return sb.toString();
  }
}
