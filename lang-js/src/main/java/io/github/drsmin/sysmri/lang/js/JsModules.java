package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsModel.Cls;
import io.github.drsmin.sysmri.lang.js.JsModel.Func;
import io.github.drsmin.sysmri.lang.js.JsModel.Import;
import io.github.drsmin.sysmri.lang.js.JsModel.ReExport;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 파일 간 이름 풀기(D-111): 모듈 지정자 → 파일(상대 경로·확장자·{@code index}·tsconfig {@code paths}·{@code baseUrl}·작업
 * 공간 패키지 이름), 내보낸 이름 → 선언(다시 내보내기·{@code export *} 묶음 파일 따라감), 파일 안 이름 → 선언·import.
 */
final class JsModules {

  /** 이름이 가리키는 것. */
  sealed interface Sym permits FuncSym, ClsSym, NsSym {}

  record FuncSym(JsFile file, Func func) implements Sym {}

  record ClsSym(JsFile file, Cls cls) implements Sym {}

  /** 이름공간({@code import * as x}·{@code require}). */
  record NsSym(JsFile file, boolean cjs) implements Sym {}

  private final Map<String, JsFile> byModule = new LinkedHashMap<>();
  private final List<JsConfig.Ts> ts;
  private final List<JsStack.Pkg> pkgs;

  JsModules(List<JsFile> files, List<JsConfig.Ts> ts, List<JsStack.Pkg> pkgs) {
    files.forEach(f -> byModule.putIfAbsent(f.module(), f));
    this.ts = ts.stream().sorted(Comparator.comparingInt(x -> -x.dir().length())).toList();
    this.pkgs = pkgs.stream().filter(p -> !p.name().isEmpty()).toList();
  }

  Map<String, JsFile> files() {
    return byModule;
  }

  // ---- 모듈 지정자 ----

  /** 지정자 → 프로젝트 안 파일(못 찾으면 null — 외부 패키지). */
  JsFile resolve(JsFile from, String spec) {
    for (String base : bases(from.path(), spec)) {
      JsFile f = file(base);
      if (f != null) {
        return f;
      }
    }
    return null;
  }

  private JsFile file(String base) {
    String b = JsFileParser.module(base);
    JsFile f = byModule.get(b);
    if (f == null) {
      f = byModule.get(b + "/index");
    }
    return f;
  }

  private List<String> bases(String fromPath, String spec) {
    List<String> out = new ArrayList<>();
    if (spec.startsWith(".")) {
      out.add(JsConfig.join(JsConfig.dir(fromPath), spec));
      return out;
    }
    for (JsConfig.Ts t : ts) {
      if (t.dir().isEmpty() || fromPath.startsWith(t.dir() + "/")) {
        tsPaths(t, spec, out);
        break;
      }
    }
    for (JsStack.Pkg p : pkgs) {
      if (spec.equals(p.name()) || spec.startsWith(p.name() + "/")) {
        String rest = spec.substring(p.name().length());
        String dir = p.dir();
        out.add(JsConfig.join(dir, "." + rest));
        out.add(JsConfig.join(dir, "src" + (rest.isEmpty() ? "/index" : rest)));
      }
    }
    return out;
  }

  // ---- 이름 ----

  /** 파일 안 맨 위 이름 → 선언(이 파일 함수·클래스, 아니면 import). */
  Sym local(JsFile f, String name) {
    for (Func fn : f.funcs()) {
      if (fn.cls() == null && fn.name().equals(name)) {
        return new FuncSym(f, fn);
      }
    }
    for (Cls c : f.classes()) {
      if (c.name().equals(name)) {
        return new ClsSym(f, c);
      }
    }
    for (Import im : f.imports()) {
      if (name.equals(im.local())) {
        JsFile target = resolve(f, im.source());
        if (target == null) {
          return null;
        }
        return switch (im.imported()) {
          case "*" -> new NsSym(target, false);
          case "cjs" -> new NsSym(target, true);
          default -> exported(target, im.imported(), 0);
        };
      }
    }
    return null;
  }

  /** tsconfig {@code paths}·{@code baseUrl} 후보. */
  private static void tsPaths(JsConfig.Ts t, String spec, List<String> out) {
    t.paths()
        .forEach(
            (pat, targets) -> {
              if (pat.endsWith("*") && spec.startsWith(pat.substring(0, pat.length() - 1))) {
                String rest = spec.substring(pat.length() - 1);
                targets.forEach(x -> out.add(x.replace("*", rest)));
              } else if (pat.equals(spec)) {
                out.addAll(targets);
              }
            });
    if (t.baseUrl() != null) {
      out.add(JsConfig.join(t.baseUrl(), spec));
    }
  }

  /** 모듈이 내보낸 이름 → 선언. */
  Sym exported(JsFile f, String name, int depth) {
    if (f == null || depth > 8) {
      return null;
    }
    Sym own = own(f, name);
    if (own != null) {
      return own;
    }
    for (ReExport r : f.reexports()) {
      if (r.exported().equals(name)) {
        JsFile target = resolve(f, r.source());
        if (r.imported().equals("*")) {
          return target == null ? null : new NsSym(target, false);
        }
        return exported(target, r.imported(), depth + 1);
      }
    }
    return name.equals("default") ? null : star(f, name, depth);
  }

  /** 이 파일이 직접 선언해 내보낸 것. */
  private Sym own(JsFile f, String name) {
    for (Map.Entry<String, List<String>> e : f.exports().entrySet()) {
      Sym s = e.getValue().contains(name) ? local(f, e.getKey()) : null;
      if (s != null) {
        return s;
      }
    }
    if (!name.equals("default")) {
      return null;
    }
    for (Func fn : f.funcs()) {
      if (fn.isDefault() && fn.cls() == null) {
        return new FuncSym(f, fn);
      }
    }
    for (Cls c : f.classes()) {
      if (c.isDefault()) {
        return new ClsSym(f, c);
      }
    }
    return null;
  }

  /** {@code export * from './x'} 로 다시 내보낸 것. */
  private Sym star(JsFile f, String name, int depth) {
    for (ReExport r : f.reexports()) {
      Sym s = r.exported().equals("*") ? exported(resolve(f, r.source()), name, depth + 1) : null;
      if (s != null) {
        return s;
      }
    }
    return null;
  }

  /** {@code sym.name}. */
  Sym member(Sym s, String name) {
    if (s instanceof NsSym ns) {
      Sym hit = exported(ns.file(), name, 0);
      if (hit == null && ns.cjs()) {
        Sym def = exported(ns.file(), "default", 0);
        return def instanceof ClsSym ? member(def, name) : null;
      }
      return hit;
    }
    return s instanceof ClsSym c ? method(c, name) : null;
  }

  /** 클래스 메서드(없으면 같은 파일 부모 클래스에서). */
  private Sym method(ClsSym c, String name) {
    for (Func fn : c.file().funcs()) {
      if (c.cls().name().equals(fn.cls()) && fn.name().equals(name)) {
        return new FuncSym(c.file(), fn);
      }
    }
    if (c.cls().base() != null && !c.cls().base().contains(".")) {
      Sym base = local(c.file(), c.cls().base());
      if (base instanceof ClsSym && base != c) {
        return member(base, name);
      }
    }
    return null;
  }

  /** 클래스 선언. */
  ClsSym cls(JsFile f, String name) {
    for (Cls c : f.classes()) {
      if (c.name().equals(name)) {
        return new ClsSym(f, c);
      }
    }
    return null;
  }
}
