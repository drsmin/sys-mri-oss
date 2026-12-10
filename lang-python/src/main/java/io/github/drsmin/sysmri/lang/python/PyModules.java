package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Cls;
import io.github.drsmin.sysmri.lang.python.PyModel.Func;
import io.github.drsmin.sysmri.lang.python.PyModel.Import;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 모듈 이름과 이름 풀이(D-107). 모듈 이름은 경로에서 정한다: 파일 폴더에서 위로 {@code __init__.py} 가 있는 폴더까지가 패키지, 그 위가
 * 뿌리({@code src/app/x.py} 에 {@code app/__init__.py} 가 있으면 {@code app.x}). 패키지 밖 파일은 경로 전체를 점으로 이은
 * 이름. 이름은 모듈 안 정의 → import 순으로 풀고, 다시 내보낸 이름({@code __init__.py} 의 {@code from .x import y})은 몇 단계
 * 따라간다.
 */
final class PyModules {

  private static final int MAX_HOPS = 6;

  /** 풀린 이름. */
  sealed interface Sym permits ModuleSym, FuncSym, ClassSym, VarSym {}

  record ModuleSym(String module) implements Sym {}

  record FuncSym(String module, Func func) implements Sym {}

  record ClassSym(String module, Cls cls) implements Sym {}

  record VarSym(String module, Assign assign) implements Sym {}

  private final Map<String, PyFile> byModule = new TreeMap<>();
  private final Map<String, String> moduleOf = new HashMap<>();
  private final Map<String, Map<String, Func>> funcs = new HashMap<>();
  private final Map<String, Map<String, Cls>> classes = new HashMap<>();
  private final Map<String, Map<String, Assign>> assigns = new HashMap<>();
  private final Map<String, Map<String, Import>> imports = new HashMap<>();

  PyModules(List<PyFile> files) {
    Set<String> packages = new HashSet<>();
    for (PyFile f : files) {
      if (f.path().endsWith("/__init__.py") || f.path().equals("__init__.py")) {
        packages.add(dir(f.path()));
      }
    }
    for (PyFile f : files) {
      String m = moduleName(f.path(), packages);
      if (byModule.putIfAbsent(m, f) == null) {
        moduleOf.put(f.path(), m);
        index(m, f);
      }
    }
  }

  private void index(String m, PyFile f) {
    Map<String, Func> fs = new LinkedHashMap<>();
    f.funcs().forEach(fn -> fs.putIfAbsent(fn.qual(), fn));
    funcs.put(m, fs);
    Map<String, Cls> cs = new LinkedHashMap<>();
    f.classes().forEach(c -> cs.putIfAbsent(c.qual(), c));
    classes.put(m, cs);
    Map<String, Assign> as = new LinkedHashMap<>();
    f.assigns().forEach(a -> as.put(a.name(), a)); // 마지막 대입이 이긴다(모듈 끝 상태)
    assigns.put(m, as);
    Map<String, Import> is = new LinkedHashMap<>();
    f.imports().forEach(i -> is.putIfAbsent(i.alias(), i));
    imports.put(m, is);
  }

  static String moduleName(String path, Set<String> packages) {
    String d = dir(path);
    if (!packages.contains(d)) {
      return fullName(path); // 패키지 밖 스크립트·이름공간 패키지: 경로 전체(겹치지 않게). import 는 bySuffix 가 잇는다
    }
    String root = d;
    while (!root.isEmpty() && packages.contains(root)) { // 원본 폴더 맨 위에 __init__.py 가 있으면 "" 에서 멈춘다
      root = dir(root);
    }
    String rel = root.isEmpty() ? path : path.substring(root.length() + 1);
    rel = rel.substring(0, rel.length() - 3);
    if (rel.endsWith("/__init__")) {
      rel = rel.substring(0, rel.length() - "/__init__".length());
    } else if (rel.equals("__init__")) {
      rel = "__init__";
    }
    return rel.replace('/', '.');
  }

  private static String dir(String path) {
    int slash = path.lastIndexOf('/');
    return slash < 0 ? "" : path.substring(0, slash);
  }

  /** 경로 → 모듈 이름(같은 모듈 이름의 뒤 파일은 null). */
  String module(String path) {
    return moduleOf.get(path);
  }

  Map<String, PyFile> files() {
    return byModule;
  }

  boolean isPackage(String module) {
    PyFile f = byModule.get(module);
    return f != null && f.path().endsWith("__init__.py");
  }

  Func func(String module, String qual) {
    return funcs.getOrDefault(module, Map.of()).get(qual);
  }

  Cls cls(String module, String qual) {
    return classes.getOrDefault(module, Map.of()).get(qual);
  }

  Assign assign(String module, String name) {
    return assigns.getOrDefault(module, Map.of()).get(name);
  }

  /** import 문의 모듈을 절대 이름으로(상대 import 는 {@code from} 모듈 기준). 없는 모듈이면 끝이 같은 유일한 모듈. */
  String absolute(String from, String module) {
    String abs = module;
    if (module.startsWith(".")) {
      int dots = 0;
      while (dots < module.length() && module.charAt(dots) == '.') {
        dots++;
      }
      String base = isPackage(from) ? from : parent(from);
      for (int i = 1; i < dots; i++) {
        base = parent(base);
      }
      String rest = module.substring(dots);
      abs = base.isEmpty() ? rest : rest.isEmpty() ? base : base + "." + rest;
    }
    return byModule.containsKey(abs) ? abs : bySuffix(abs);
  }

  /**
   * 이름 그대로는 없는 모듈: 경로 전체를 점으로 이은 이름({@code __init__.py} 없는 이름공간 패키지 {@code app/repo.py} → {@code
   * app.repo})이나 모듈 이름이 그 이름으로 끝나는 모듈이 하나뿐이면 그것.
   */
  private String bySuffix(String abs) {
    String hit = null;
    for (var e : byModule.entrySet()) {
      String full = fullName(e.getValue().path());
      boolean match =
          e.getKey().endsWith("." + abs) || full.equals(abs) || full.endsWith("." + abs);
      if (match && !e.getKey().equals(hit)) {
        if (hit != null) {
          return abs;
        }
        hit = e.getKey();
      }
    }
    return hit == null ? abs : hit;
  }

  private static String fullName(String path) {
    String rel = path.substring(0, path.length() - 3);
    if (rel.endsWith("/__init__")) {
      rel = rel.substring(0, rel.length() - "/__init__".length());
    }
    return rel.replace('/', '.');
  }

  private static String parent(String module) {
    int dot = module.lastIndexOf('.');
    return dot < 0 ? "" : module.substring(0, dot);
  }

  /** 모듈 안 이름 하나. */
  Sym name(String module, String name) {
    return name(module, name, 0);
  }

  private Sym name(String module, String name, int hops) {
    if (hops > MAX_HOPS) {
      return null;
    }
    Func f = func(module, name);
    if (f != null) {
      return new FuncSym(module, f);
    }
    Cls c = cls(module, name);
    if (c != null) {
      return new ClassSym(module, c);
    }
    Import i = imports.getOrDefault(module, Map.of()).get(name);
    if (i != null) {
      return imported(module, i, hops);
    }
    Assign a = assign(module, name);
    if (a != null) {
      return new VarSym(module, a);
    }
    String sub = module.isEmpty() ? name : module + "." + name;
    return isPackage(module) && byModule.containsKey(sub) ? new ModuleSym(sub) : null;
  }

  private Sym imported(String module, Import i, int hops) {
    String target = absolute(module, i.module());
    if (i.name() == null) {
      return byModule.containsKey(target) ? new ModuleSym(target) : null;
    }
    String sub = target.isEmpty() ? i.name() : target + "." + i.name();
    if (byModule.containsKey(sub)) {
      return new ModuleSym(sub);
    }
    return byModule.containsKey(target) && !target.equals(module)
        ? name(target, i.name(), hops + 1)
        : null;
  }

  /**
   * {@code a.b.c} 를 모듈 안에서 푼다. 앞부분이 {@code import a.b} 의 별칭이면 그 모듈부터, 모듈이면 그 안 이름, 클래스면 메서드·중첩 클래스,
   * 변수면 그 타입의 메서드로 내려간다.
   */
  Sym dotted(String module, String dotted) {
    String[] parts = dotted.split("\\.");
    int start = 1;
    Sym s = null;
    for (int n = parts.length; n >= 2 && s == null; n--) {
      String prefix = String.join(".", java.util.Arrays.copyOfRange(parts, 0, n));
      Import i = imports.getOrDefault(module, Map.of()).get(prefix);
      if (i != null && i.name() == null) {
        s = imported(module, i, 0);
        start = n;
      }
    }
    if (s == null) {
      s = name(module, parts[0]);
      start = 1;
    }
    for (int k = start; k < parts.length && s != null; k++) {
      s = member(s, parts[k], 0);
    }
    return s;
  }

  /**
   * 문자열 상수 값: 모듈 상수({@code X = "..."}) 또는 클래스 속성 기본값({@code settings.API_V1_STR} 에서 {@code settings
   * = Settings()} 의 {@code API_V1_STR: str = "/api/v1"}). 모르면 null.
   */
  String constant(String module, String dotted) {
    Sym s = dotted(module, dotted);
    if (s instanceof VarSym v && v.assign().str() != null) {
      return v.assign().str();
    }
    int dot = dotted.lastIndexOf('.');
    if (dot < 0) {
      return null;
    }
    Sym owner = dotted(module, dotted.substring(0, dot));
    ClassSym c =
        owner instanceof ClassSym cs
            ? cs
            : owner instanceof VarSym v ? typeOf(v.module(), v.assign().type()) : null;
    if (c == null) {
      return null;
    }
    for (ClassSym x : lineage(c)) {
      String str = x.cls().strs().get(dotted.substring(dot + 1));
      if (str != null) {
        return str;
      }
    }
    return null;
  }

  /** 풀린 이름의 속성 하나. */
  Sym member(Sym s, String part, int hops) {
    if (hops > MAX_HOPS) {
      return null;
    }
    return switch (s) {
      case ModuleSym m -> name(m.module(), part);
      case ClassSym c -> classMember(c, part, hops);
      case VarSym v -> {
        ClassSym type = typeOf(v.module(), v.assign().type());
        yield type == null ? null : classMember(type, part, hops + 1);
      }
      case FuncSym f -> null;
    };
  }

  /** 타입 이름 → 클래스(모듈 기준으로 풀어서). */
  ClassSym typeOf(String module, String type) {
    return typeOf(module, type, 0);
  }

  private ClassSym typeOf(String module, String type, int hops) {
    if (type == null || hops > MAX_HOPS) {
      return null;
    }
    Sym s = dotted(module, type);
    if (s instanceof VarSym v && v.assign().call() == null && v.assign().type() != null) {
      return typeOf(v.module(), v.assign().type(), hops + 1); // 타입 별칭
    }
    return s instanceof ClassSym c ? c : null;
  }

  private Sym classMember(ClassSym c, String part, int hops) {
    Func f = func(c.module(), c.cls().qual() + "." + part);
    if (f != null) {
      return new FuncSym(c.module(), f);
    }
    Cls inner = cls(c.module(), c.cls().qual() + "." + part);
    if (inner != null) {
      return new ClassSym(c.module(), inner);
    }
    String attrType = c.cls().types().get(part);
    if (attrType != null) {
      ClassSym t = typeOf(c.module(), attrType);
      return t == null ? null : t;
    }
    for (String base : c.cls().bases()) {
      ClassSym b = typeOf(c.module(), base);
      if (b != null && hops < MAX_HOPS && !b.equals(c)) {
        Sym s = classMember(b, part, hops + 1);
        if (s != null) {
          return s;
        }
      }
    }
    return null;
  }

  /** 클래스와 그 조상(풀리는 것만, 가까운 순). */
  List<ClassSym> lineage(ClassSym c) {
    List<ClassSym> out = new java.util.ArrayList<>();
    java.util.ArrayDeque<ClassSym> todo = new java.util.ArrayDeque<>(List.of(c));
    while (!todo.isEmpty() && out.size() < 20) {
      ClassSym x = todo.poll();
      if (out.contains(x)) {
        continue;
      }
      out.add(x);
      x.cls()
          .bases()
          .forEach(
              b -> {
                ClassSym t = typeOf(x.module(), b);
                if (t != null) {
                  todo.add(t);
                }
              });
    }
    return out;
  }
}
