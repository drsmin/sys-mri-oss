package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.php.PhpModel.Attr;
import io.github.drsmin.sysmri.lang.php.PhpModel.Cls;
import io.github.drsmin.sysmri.lang.php.PhpModel.Func;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 진입점(D-142): Laravel·Lumen·Slim 라우트 등록({@link PhpRouteCalls}), Symfony {@code
 * #[Route]}·{@code @Route}, 콘솔 명령(Laravel {@code $signature}·Symfony {@code #[AsCommand]}) → {@code
 * batch}. 명시 라우트가 하나도 없으면 관례 라우팅({@code XController::m} → {@code /x/m}, CodeIgniter·MVC 자작 프레임워크)을,
 * 그것도 없으면 스크립트 페이지({@code /a/b.php})를 진입점으로 본다.
 */
final class PhpRoutes {

  /**
   * 진입점 하나.
   *
   * @param type api·batch
   * @param key 경로·명령 이름
   * @param verbs HTTP 메서드
   * @param target 받는 함수 id
   * @param location 등록 위치
   * @param basis 근거(laravel·symfony·slim·command·convention·script)
   */
  record Entry(
      String type, String key, Set<String> verbs, String target, String location, String basis) {}

  private final PhpIndex idx;
  private final Map<String, Entry> entries = new LinkedHashMap<>();

  PhpRoutes(PhpIndex idx) {
    this.idx = idx;
  }

  void collect() {
    new PhpRouteCalls(idx, this).collect();
    for (Cls c : idx.classes()) {
      symfony(c);
      command(c);
    }
    boolean framework = entries.values().stream().anyMatch(e -> e.type().equals("api"));
    if (!framework) {
      convention();
      scripts();
    }
  }

  /** 진입점을 더한다(같은 종류·경로·대상은 한 번). */
  void add(
      String type, String path, Set<String> verbs, String target, String location, String basis) {
    String key = type.equals("api") ? normalize(path) : path;
    entries.merge(
        type + " " + key + " " + target,
        new Entry(type, key, new java.util.TreeSet<>(verbs), target, location, basis),
        (a, b) -> {
          Set<String> v = new java.util.TreeSet<>(a.verbs());
          v.addAll(b.verbs());
          return new Entry(a.type(), a.key(), v, a.target(), a.location(), a.basis());
        });
  }

  static String normalize(String path) {
    String p = ("/" + path).replaceAll("/+", "/");
    return p.length() > 1 && p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
  }

  Set<String> handlers() {
    Set<String> out = new LinkedHashSet<>();
    entries.values().stream().filter(e -> e.type().equals("api")).forEach(e -> out.add(e.target()));
    return out;
  }

  // ---- Symfony ----

  private void symfony(Cls c) {
    String prefix = "";
    Attr classRoute = route(c.attrs());
    if (classRoute != null) {
      prefix = path(classRoute);
    }
    PhpFile f = idx.fileOf(c);
    for (Func fn : f.funcs()) {
      if (!c.fqn().equals(fn.cls())) {
        continue;
      }
      List<Attr> rs = fn.attrs().stream().filter(PhpRoutes::isRoute).toList();
      if (rs.isEmpty() && classRoute != null && fn.name().equals("__invoke")) {
        rs = List.of(classRoute);
        prefix = "";
      }
      for (Attr r : rs) {
        Set<String> verbs = new LinkedHashSet<>();
        PhpModel.Arg m = r.named("methods");
        if (m != null) {
          m.strings().forEach(v -> verbs.add(v.toUpperCase(Locale.ROOT)));
        }
        add(
            "api",
            prefix + "/" + path(r),
            verbs,
            PhpLinker.funcId(f, fn),
            f.path() + ":" + r.line(),
            "symfony");
      }
    }
  }

  private static Attr route(List<Attr> attrs) {
    return attrs.stream().filter(PhpRoutes::isRoute).findFirst().orElse(null);
  }

  private static boolean isRoute(Attr a) {
    return a.simple().equals("Route") && !a.name().contains("Mapping"); // Doctrine 이 아닌 것
  }

  private static String path(Attr r) {
    PhpModel.Arg a = r.named("path") != null ? r.named("path") : r.positional(0);
    if (a == null) {
      return "";
    }
    String s = a.str();
    if (s != null) {
      return s;
    }
    List<String> strs = a.strings();
    return strs.isEmpty() ? "" : strs.get(strs.size() > 1 ? 1 : 0); // 언어별 경로 배열은 값 하나
  }

  // ---- 명령 ----

  private void command(Cls c) {
    String name = null;
    String method = "handle";
    Attr as =
        c.attrs().stream().filter(a -> a.simple().equals("AsCommand")).findFirst().orElse(null);
    if (as != null) {
      PhpModel.Arg a = as.named("name") != null ? as.named("name") : as.positional(0);
      name = a == null ? null : a.str();
      method = "execute";
    } else if (idx.extendsAny(c, "Illuminate\\Console\\Command")) {
      String sig = idx.strProp(c, "signature");
      name = sig != null ? sig : idx.strProp(c, "name");
    } else if (idx.extendsAny(c, "Symfony\\Component\\Console\\Command\\Command")) {
      name = idx.strProp(c, "defaultName");
      method = "execute";
    }
    if (name == null || name.isBlank()) {
      return;
    }
    name = name.strip().split("[\\s{]")[0];
    PhpIndex.Hit h = idx.method(c.fqn(), method);
    if (h == null) {
      h = idx.method(c.fqn(), method.equals("handle") ? "fire" : "__invoke");
    }
    if (h != null) {
      add(
          "batch",
          name,
          Set.of(),
          PhpLinker.funcId(h.file(), h.func()),
          idx.fileOf(c).path() + ":" + c.line(),
          "command");
    }
  }

  // ---- 관례·스크립트 ----

  private void convention() {
    for (Cls c : idx.classes()) {
      String s = c.simple();
      if (!c.kind().equals("class")
          || !s.endsWith("Controller")
          || s.length() == 10
          || s.startsWith("Abstract")
          || s.startsWith("Base")) {
        continue;
      }
      String ctl = s.substring(0, s.length() - 10).toLowerCase(Locale.ROOT);
      PhpFile f = idx.fileOf(c);
      for (Func fn : f.funcs()) {
        if (c.fqn().equals(fn.cls())
            && fn.visibility().equals("public")
            && !fn.name().startsWith("_")) {
          add(
              "api",
              "/" + ctl + "/" + fn.name(),
              Set.of(),
              PhpLinker.funcId(f, fn),
              f.path() + ":" + fn.line(),
              "convention");
        }
      }
    }
  }

  /** 스크립트 페이지로 보지 않는 폴더(설정·공용 include·화면 조각·라이브러리). */
  private static final java.util.regex.Pattern SCRIPT_SKIP =
      java.util.regex.Pattern.compile(
          "/(config|configs|includes?|inc|lib|libs|bootstrap|database|tests?|views?|templates?|layouts?|partials?"
              + "|lang|locale|resources|vendor|classes)/",
          java.util.regex.Pattern.CASE_INSENSITIVE);

  private void scripts() {
    for (PhpFile f : idx.files()) {
      String p = "/" + f.path();
      if (f.main() == null || SCRIPT_SKIP.matcher(p).find()) {
        continue;
      }
      add("api", f.path(), Set.of(), PhpLinker.funcId(f, f.main()), f.path() + ":1", "script");
    }
  }

  // ---- 내보내기 ----

  void emit(PhpLinker out) {
    Map<String, Integer> perPath = new HashMap<>();
    entries.values().forEach(e -> perPath.merge(e.type() + " " + e.key(), 1, Integer::sum));
    for (Entry e : entries.values()) {
      if (!out.has(e.target())) {
        continue;
      }
      boolean shared = perPath.get(e.type() + " " + e.key()) > 1;
      String fn = e.target().substring(e.target().lastIndexOf('#') + 1);
      String verbs = String.join(",", e.verbs());
      String id =
          e.type()
              + ":"
              + e.key()
              + (shared ? "#" + (verbs.isEmpty() ? fn : verbs + ":" + fn) : "");
      Map<String, String> a = new TreeMap<>();
      a.put("entry.type", e.type());
      a.put("php.route", e.basis());
      if (e.type().equals("api")) {
        a.put("web.path", e.key());
      } else {
        a.put("batch.name", e.key());
      }
      if (!e.verbs().isEmpty()) {
        a.put("http.verbs", verbs);
      }
      String name = verbs.isEmpty() ? e.key() : verbs + " " + e.key();
      if (out.node(
          new CodeNode(id, NodeKind.ENTRYPOINT, PhpLinker.LANGUAGE, name, e.location(), a))) {
        Map<String, String> ea = new TreeMap<>();
        ea.put("location", e.location());
        ea.put("route.url", e.key());
        if (e.basis().equals("convention")) {
          ea.put("confidence", "medium");
        }
        out.edge(id, e.target(), EdgeKind.ROUTES_TO, ea);
      }
    }
  }

  /** 시험용. */
  List<Entry> entries() {
    return new ArrayList<>(entries.values());
  }
}
