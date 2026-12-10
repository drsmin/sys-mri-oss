package io.github.drsmin.sysmri.core.quality;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.quality.Quality.State;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 거래 ↔ 시험 잇기(D-123). 거래 처리 메서드 = 진입점(화면·API·배치)이 부르는 함수와 HTTP 라우트가 붙은 함수. 잇는 길(센 순서):
 *
 * <ol>
 *   <li>호출 — 시험 메서드에서 호출 그래프로 닿는다
 *   <li>AS-IS 회귀 테스트 — {@code sysmri asis-tests}(D-098)가 넣은 설정의 거래·핸들러
 *   <li>URL — 시험 파일이 그 라우트 경로를 글자로 부른다(MockMvc·supertest·테스트 클라이언트)
 *   <li>이름 — 시험 파일이 그 클래스와 메서드 이름을 함께 쓴다(추정)
 *   <li>간접 — 처리 메서드 아래(서비스·DAO)만 시험이 닿는다
 * </ol>
 *
 * 커버리지 보고서가 그 파일을 덮으면 실측(실행됨·실행 안 됨)이 앞선다.
 */
final class QualityTests {

  private static final int DOWN_DEPTH = 8;
  private static final int TEST_MAX = 3;
  private static final Pattern VAR = Pattern.compile("\\{[^}/]*}|:[A-Za-z_]\\w*|<[^>/]*>");

  /** 꼬리 맞춤은 변수 아닌 마디(3자 이상)가 있어야 한다. */
  private static final Pattern LITERAL_SEGMENT = Pattern.compile("/[A-Za-z][\\w\\-.]{2,}");

  /** {@link #reached} 값 머리: 호출이 아니라 시험 파일 이름으로 이은 것. */
  static final String BY_NAME = "name:";

  private final QualityIndex ix;
  private final QualityCoverage cov;

  /** 시험이 닿은 함수 → 처음 닿은 시험 메서드. */
  final Map<String, String> reached = new HashMap<>();

  /** 거래 흐름 위 함수(처리 메서드와 그 아래). */
  final Set<String> onFlow = new HashSet<>();

  /** 시험이 닿았다고 본 처리 메서드 → 근거(호출 밖 URL·AS-IS·이름·실측도). */
  final Map<String, String> linked = new HashMap<>();

  QualityTests(QualityIndex ix, QualityCoverage cov) {
    this.ix = ix;
    this.cov = cov;
    reach();
  }

  private void reach() {
    Deque<String> dq = new ArrayDeque<>();
    for (CodeNode n : new TreeMap<>(ix.g.nodes()).values()) {
      if (n.kind() == NodeKind.FUNCTION && ix.testFile(QualityIndex.path(n.location()))) {
        reached.put(n.id(), n.id());
        dq.add(n.id());
      }
    }
    // 그래프에 시험 함수가 없는 언어(파이썬·JS 시험 파일)는 시험이 쓰는 이름으로 잇는다(추정)
    for (CodeNode n : new TreeMap<>(ix.g.nodes()).values()) {
      if (n.kind() == NodeKind.FUNCTION && !reached.containsKey(n.id()) && !test(n)) {
        List<String> files = named(n);
        if (!files.isEmpty()) {
          reached.put(n.id(), BY_NAME + files.get(0));
          dq.add(n.id());
        }
      }
    }
    while (!dq.isEmpty()) {
      String cur = dq.poll();
      for (String to : ix.callees.getOrDefault(cur, List.of())) {
        if (!reached.containsKey(to)) {
          reached.put(to, reached.get(cur));
          dq.add(to);
        }
      }
    }
  }

  /** 거래 처리 메서드 id → 부르는 진입점·라우트. */
  Map<String, Set<String>> handlers() {
    Map<String, Set<String>> out = new TreeMap<>();
    ix.entryRoutes.forEach(
        (fn, entries) -> {
          CodeNode f = ix.g.nodes().get(fn);
          if (f == null || f.kind() != NodeKind.FUNCTION || test(f)) {
            return;
          }
          for (String e : entries) {
            CodeNode en = ix.g.nodes().get(e);
            if (en != null && !"agent".equals(en.attributes().get("entry.type"))) {
              out.computeIfAbsent(fn, k -> new TreeSet<>()).add(en.name());
            }
          }
        });
    for (CodeNode n : ix.g.nodes().values()) {
      String routes = n.attributes().get("http.routes");
      if (n.kind() == NodeKind.FUNCTION && routes != null && !test(n)) {
        out.computeIfAbsent(n.id(), k -> new TreeSet<>()).addAll(List.of(routes.split("\n")));
      }
    }
    return out;
  }

  private boolean test(CodeNode n) {
    return ix.testFile(QualityIndex.path(n.location()));
  }

  List<Quality.Tx> transactions() {
    List<Quality.Tx> out = new ArrayList<>();
    handlers().forEach((id, entries) -> out.add(tx(id, entries)));
    out.sort(
        (a, b) ->
            a.state() != b.state()
                ? Integer.compare(order(a.state()), order(b.state()))
                : a.name().compareTo(b.name()));
    return out;
  }

  private static int order(State s) {
    return switch (s) {
      case NOT_RUN -> 0;
      case NONE -> 1;
      case INDIRECT -> 2;
      default -> 3;
    };
  }

  private Quality.Tx tx(String id, Set<String> entries) {
    CodeNode n = ix.g.nodes().get(id);
    Set<String> down = down(id);
    onFlow.addAll(down);
    boolean writes = down.stream().anyMatch(d -> ix.writesQuery.containsKey(d));
    QualityFact.Function span = ix.span(n.location());
    Link link = link(n, entries, down);
    String coverage = "";
    State state = link.state;
    String how = link.how;
    int[] c = span == null ? null : QualityRun.body(cov, QualityIndex.path(n.location()), span);
    if (c != null && c[1] > 0) {
      coverage = c[0] + "/" + c[1] + "줄";
      state = c[0] > 0 ? State.RUN : State.NOT_RUN;
      how = (c[0] > 0 ? "커버리지 실행" : "커버리지 미실행") + (link.how.isEmpty() ? "" : " · 정적: " + link.how);
    }
    if (state.covered()) {
      linked.put(id, how);
    }
    return new Quality.Tx(
        id,
        n.name(),
        List.copyOf(entries),
        state,
        how,
        link.tests,
        coverage,
        writes,
        span == null ? 0 : span.complexity(),
        n.location(),
        link.state == State.TESTED);
  }

  private record Link(State state, String how, List<String> tests) {}

  private Link link(CodeNode n, Set<String> entries, Set<String> down) {
    String origin = reached.get(n.id());
    if (origin != null && !origin.startsWith(BY_NAME)) {
      return new Link(State.TESTED, "호출(시험 → 메서드)", List.of(label(origin)));
    }
    List<String> asis = asis(n, entries);
    if (!asis.isEmpty()) {
      return new Link(State.TESTED, "AS-IS 회귀 테스트", asis);
    }
    List<String> url = urls(entries);
    if (!url.isEmpty()) {
      return new Link(State.TESTED, "URL(시험 파일)", url);
    }
    List<String> named = named(n);
    if (!named.isEmpty()) {
      return new Link(State.TESTED, "이름(시험 파일, 추정)", named);
    }
    Set<String> below = new TreeSet<>();
    for (String d : down) {
      if (!d.equals(n.id()) && reached.containsKey(d)) {
        below.add(label(reached.get(d)));
      }
    }
    if (!below.isEmpty()) {
      return new Link(State.INDIRECT, "간접(아래 메서드만)", few(below));
    }
    return new Link(State.NONE, "", List.of());
  }

  /** 처리 메서드와 그 아래(호출·SQL). */
  private Set<String> down(String id) {
    Set<String> seen = new LinkedHashSet<>();
    Deque<String[]> dq = new ArrayDeque<>();
    dq.add(new String[] {id, "0"});
    seen.add(id);
    while (!dq.isEmpty()) {
      String[] cur = dq.poll();
      int d = Integer.parseInt(cur[1]);
      for (String to :
          d >= DOWN_DEPTH ? List.<String>of() : ix.callees.getOrDefault(cur[0], List.of())) {
        if (seen.add(to)) {
          dq.add(new String[] {to, String.valueOf(d + 1)});
        }
      }
    }
    return seen;
  }

  private List<String> asis(CodeNode n, Set<String> entries) {
    Set<String> out = new TreeSet<>();
    for (QualityIndex.Asis a : ix.asis) {
      boolean handler =
          !a.handler().isEmpty()
              && (n.id().equals("java:" + a.handler())
                  || n.id().startsWith("java:" + a.handler() + "("));
      if (handler || (!a.tx().isEmpty() && entries.contains(a.tx()))) {
        out.add(a.path().replaceAll(".*/asis/", "asis/"));
      }
    }
    return few(out);
  }

  /** 시험 파일 URL 글자가 라우트 경로와 맞는 파일들. */
  private List<String> urls(Set<String> entries) {
    List<Pattern> routes = new ArrayList<>();
    List<Pattern> tails = new ArrayList<>();
    for (String e : entries) {
      String path = e.replaceFirst("^[A-Z]+\\s+", "").trim();
      if (path.startsWith("/") && path.length() > 1) {
        routes.add(route(path));
        tails.addAll(tails(path));
      }
    }
    if (routes.isEmpty()) {
      return List.of();
    }
    Set<String> out = new TreeSet<>();
    for (QualityIndex.FileInfo f : ix.files.values()) {
      if (f.test() && f.urls().stream().anyMatch(u -> matches(routes, tails, u))) {
        out.add(file(f.path()));
      }
    }
    return few(out);
  }

  private static boolean matches(List<Pattern> routes, List<Pattern> tails, String url) {
    boolean tail = url.startsWith("*");
    String u = url.substring(tail ? 1 : 0).replaceAll("[?#].*", "");
    if (tail && !LITERAL_SEGMENT.matcher(u).find()) {
      return false;
    }
    String norm = VAR.matcher(u).replaceAll("_");
    return (tail ? tails : routes)
        .stream().anyMatch(r -> r.matcher(u).matches() || r.matcher(norm).matches());
  }

  /** 앞 마디를 하나씩 뗀 라우트 꼬리들(시험이 앞부분을 변수로 붙일 때). */
  static List<Pattern> tails(String path) {
    List<Pattern> out = new ArrayList<>();
    int i = path.indexOf('/', 1);
    while (i > 0 && i < path.length() - 1) {
      out.add(route(path.substring(i)));
      i = path.indexOf('/', i + 1);
    }
    return out;
  }

  /** 라우트 경로 → 정규식({@code {id}}·{@code :id}·{@code <id>} 는 한 마디). */
  static Pattern route(String path) {
    StringBuilder b = new StringBuilder();
    int last = 0;
    java.util.regex.Matcher m = VAR.matcher(path);
    while (m.find()) {
      b.append(Pattern.quote(path.substring(last, m.start()))).append("[^/]+");
      last = m.end();
    }
    b.append(Pattern.quote(path.substring(last))).append("/?");
    return Pattern.compile(b.toString());
  }

  /** 시험 파일이 클래스·메서드 이름을 함께 쓰나(같은 파일). */
  private List<String> named(CodeNode n) {
    String[] cm = classAndMethod(n);
    if (cm == null) {
      return List.of();
    }
    Set<String> out = new TreeSet<>();
    for (QualityIndex.FileInfo f : ix.files.values()) {
      if (f.test() && f.names().contains(cm[0]) && f.names().contains(cm[1])) {
        out.add(file(f.path()));
      }
    }
    return few(out);
  }

  /** 노드 이름 {@code Class.method} → [Class, method](모듈 함수면 [파일 이름(확장자 뺌), 함수]). */
  private static String[] classAndMethod(CodeNode n) {
    String name = n.name().replaceAll("\\(.*", "");
    int dot = name.lastIndexOf('.');
    String cls;
    if (dot > 0) {
      cls = name.substring(0, dot);
      cls = cls.substring(cls.lastIndexOf('.') + 1);
    } else {
      cls = file(QualityIndex.path(n.location())).replaceAll("\\.[^.]*$", "");
    }
    String m = name.substring(dot + 1);
    return m.length() < 3 || m.contains(" ") || cls.isEmpty() ? null : new String[] {cls, m};
  }

  private static String file(String path) {
    return path.substring(path.lastIndexOf('/') + 1);
  }

  private String label(String id) {
    if (id.startsWith(BY_NAME)) {
      return id.substring(BY_NAME.length());
    }
    CodeNode n = ix.g.nodes().get(id);
    return n == null ? id : n.name();
  }

  private static List<String> few(Set<String> xs) {
    return xs.stream().limit(TEST_MAX).toList();
  }
}
