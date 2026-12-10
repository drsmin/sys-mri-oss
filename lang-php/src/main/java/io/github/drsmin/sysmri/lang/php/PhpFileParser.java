package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.lang.php.PhpLexer.Kind;
import io.github.drsmin.sysmri.lang.php.PhpLexer.Tok;
import io.github.drsmin.sysmri.lang.php.PhpModel.Attr;
import io.github.drsmin.sysmri.lang.php.PhpModel.Cls;
import io.github.drsmin.sysmri.lang.php.PhpModel.Func;
import io.github.drsmin.sysmri.lang.php.PhpToks.Names;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code .php} 파일 → {@link PhpFile}(D-142). namespace·use 로 이름을 풀고, 클래스·함수 선언을 읽고, 선언 밖 코드는 {@code
 * __main__} 하나로 모은다. 클래스 몸체는 {@link PhpMembers}, 함수 몸체는 {@link PhpBody} 가 읽는다.
 */
final class PhpFileParser {

  static final String MAIN = "__main__";

  private final List<Tok> t;
  private final String path;
  private String ns = "";
  private final Map<String, String> uses = new HashMap<>();
  private final List<Cls> classes = new ArrayList<>();
  private final List<Func> funcs = new ArrayList<>();
  private final List<int[]> mainRanges = new ArrayList<>();
  private final List<Attr> pendingAttrs = new ArrayList<>();
  private Tok pendingDoc;

  private PhpFileParser(List<Tok> t, String path) {
    this.t = t;
    this.path = path;
  }

  static PhpFile parse(SourceFile f) {
    return parse(f.path(), f.content());
  }

  static PhpFile parse(String path, String content) {
    PhpFileParser p = new PhpFileParser(PhpLexer.tokens(content), path);
    p.top(0, p.t.size());
    return new PhpFile(
        path, p.firstNs, p.classes, p.funcs, p.main(), PhpSyntax.detect(p.t, content));
  }

  private String firstNs = "";

  Names names() {
    return new Names(ns, uses);
  }

  private void top(int from, int to) {
    int k = from;
    int mainStart = -1;
    while (k < to) {
      int next = declaration(k, to);
      if (next > k) {
        if (mainStart >= 0) {
          mainRanges.add(new int[] {mainStart, k});
          mainStart = -1;
        }
        k = next;
        continue;
      }
      if (mainStart < 0) {
        mainStart = k;
      }
      k++;
    }
    if (mainStart >= 0) {
      mainRanges.add(new int[] {mainStart, to});
    }
  }

  private boolean member(int k) {
    if (k == 0) {
      return false;
    }
    Tok p = t.get(k - 1);
    return p.is("::") || p.is("->") || p.is("?->");
  }

  /** 선언이면 읽고 다음 위치를, 아니면 k 를 돌려준다. */
  private int declaration(int k, int to) {
    Tok x = t.get(k);
    if (x.kind() == Kind.DOC) {
      pendingDoc = x;
      return k + 1;
    }
    if (x.is("#[")) {
      int c = PhpToks.close(t, k);
      pendingAttrs.addAll(PhpAttrs.attrs(t, k, c, names()));
      return c + 1;
    }
    if (!x.name() || member(k)) {
      return k;
    }
    return switch (x.text().toLowerCase(Locale.ROOT)) {
      case "namespace" -> namespace(k, to);
      case "use" -> topUse(k, to);
      case "abstract", "final", "readonly" -> modifierBeforeClass(k, to);
      case "class", "interface", "trait", "enum" -> klass(k, to);
      case "function" -> function(k, to);
      default -> k;
    };
  }

  private int modifierBeforeClass(int k, int to) {
    int j = k;
    while (j < to
        && t.get(j).name()
        && List.of("abstract", "final", "readonly")
            .contains(t.get(j).text().toLowerCase(Locale.ROOT))) {
      j++;
    }
    return j < to && t.get(j).word("class") ? klass(j, to) : k;
  }

  private int namespace(int k, int to) {
    if (k + 1 >= to || !(t.get(k + 1).name() || t.get(k + 1).is("{"))) {
      return k; // namespace\foo() 꼴 호출
    }
    int j = k + 1;
    String name = t.get(j).name() ? t.get(j++).text() : "";
    ns = name.startsWith("\\") ? name.substring(1) : name;
    uses.clear();
    if (firstNs.isEmpty()) {
      firstNs = ns;
    }
    if (j < to && t.get(j).is("{")) {
      int c = PhpToks.close(t, j);
      top(j + 1, c);
      return c + 1;
    }
    return j < to && t.get(j).is(";") ? j + 1 : j;
  }

  /** {@code use A\B;}·{@code use A\B as C;}·{@code use A\{B, C as D};}·{@code use function ...}. */
  private int topUse(int k, int to) {
    int end = PhpToks.stmtEnd(t, k + 1, to);
    int j = k + 1;
    if (j < end && (t.get(j).word("function") || t.get(j).word("const"))) {
      return end + 1;
    }
    int brace = -1;
    for (int q = j; q < end; q++) {
      if (t.get(q).is("{")) {
        brace = q;
        break;
      }
    }
    if (brace > j && t.get(brace - 1).name()) {
      String prefix = t.get(brace - 1).text().replaceAll("\\\\$", "");
      int c = PhpToks.close(t, brace);
      for (int[] r : PhpToks.split(t, brace + 1, c)) {
        one(prefix + "\\", r[0], r[1]);
      }
    } else {
      for (int[] r : PhpToks.split(t, j, end)) {
        one("", r[0], r[1]);
      }
    }
    return Math.min(to, end + 1);
  }

  private void one(String prefix, int from, int to) {
    if (from >= to || !t.get(from).name()) {
      return;
    }
    String fqn = prefix + t.get(from).text();
    fqn = fqn.startsWith("\\") ? fqn.substring(1) : fqn;
    String alias = fqn.substring(fqn.lastIndexOf('\\') + 1);
    if (from + 2 < to && t.get(from + 1).word("as")) {
      alias = t.get(from + 2).text();
    }
    uses.put(alias.toLowerCase(Locale.ROOT), fqn);
  }

  private int klass(int k, int to) {
    if (k > 0 && t.get(k - 1).word("new") || k + 1 >= to || !t.get(k + 1).name()) {
      return k; // 이름 없는 클래스는 맨 위 코드로
    }
    PhpMembers m = new PhpMembers(t, names(), path);
    int end = m.parse(k, to, takeAttrs(), funcs);
    classes.add(m.cls());
    return end;
  }

  private int function(int k, int to) {
    int j = k + 1;
    if (j < to && t.get(j).is("&")) {
      j++;
    }
    if (j >= to || !t.get(j).name() || j + 1 >= to || !t.get(j + 1).is("(")) {
      return k; // 이름 없는 함수
    }
    PhpMembers m = new PhpMembers(t, names(), path);
    Tok doc = pendingDoc;
    PhpMembers.Method fn = m.method(j, to, null, "public", takeAttrs(), doc);
    funcs.add(fn.func());
    return fn.end();
  }

  private List<Attr> takeAttrs() {
    List<Attr> out = new ArrayList<>(pendingAttrs);
    if (pendingDoc != null) {
      out.addAll(PhpAttrs.doc(pendingDoc, names()));
    }
    pendingAttrs.clear();
    pendingDoc = null;
    return out;
  }

  private Func main() {
    if (mainRanges.isEmpty()) {
      return null;
    }
    PhpBody b = new PhpBody(t, names(), path, null, Map.of());
    for (int[] r : mainRanges) {
      b.scan(r[0], r[1], -1);
    }
    if (b.chains().isEmpty()) {
      return null;
    }
    int line = t.get(mainRanges.get(0)[0]).line();
    return new Func(
        MAIN,
        null,
        line,
        List.of(),
        new LinkedHashMap<>(),
        b.types(),
        b.strs(),
        b.chains(),
        Map.of(),
        "public",
        null);
  }
}
