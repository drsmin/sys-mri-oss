package io.github.drsmin.sysmri.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 여러 거래를 모을 때 원본이 같은 외부 연동 포트를 공통 패키지 인터페이스 하나로 합친다(D-043). 운영 어댑터를 거래마다 따로 만들지 않게 — 원본 {@code
 * NoticeSender} 하나에 SMS 어댑터 하나.
 *
 * <p>합치는 조건: 원본 포트 타입이 같고, 거래마다 생성된 인터페이스가 패키지·주석·공백을 빼면 같은 원문이며, 그 거래 패키지의 다른 타입을 쓰지 않는다(옮기면 컴파일되지
 * 않는다). 하나라도 어긋나면 그 포트는 거래마다 그대로 두고 까닭을 남긴다.
 */
final class SharedPorts {

  private static final Pattern PACKAGE = Pattern.compile("(?m)^package\\s+([\\w.]+)\\s*;");
  private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);
  private static final Pattern WORD = Pattern.compile("\\b[A-Z]\\w*\\b");

  private SharedPorts() {}

  /** 모을 거래 하나: 정보 파일과 프로젝트 기준 경로 → 원문(편집 가능). */
  record Module(ProjectManifest manifest, Map<String, String> files) {}

  /**
   * 합친 포트.
   *
   * @param type 원본 포트 FQCN
   * @param fqcn 공통 패키지의 새 인터페이스
   * @param txs 이 포트를 쓰는 거래
   */
  record Shared(String type, String fqcn, List<String> txs) {}

  /**
   * 합친 결과.
   *
   * @param shared 합친 포트
   * @param separate 여러 거래가 쓰지만 합치지 못한 포트 → 까닭
   * @param files 공통 패키지에 새로 쓸 파일(프로젝트 기준 경로 → 원문)
   * @param moved 포트를 공통 패키지로 옮긴 거래
   */
  record Result(
      List<Shared> shared,
      Map<String, String> separate,
      Map<String, String> files,
      Set<String> moved) {}

  /** 모듈 원문을 바꾼다(포트 파일을 지우고 참조를 새 FQCN 으로). */
  static Result merge(List<Module> modules, String portsPkg) {
    return merge(modules, portsPkg, Map.of());
  }

  /**
   * 이미 모은 프로젝트에 거래를 더할 때(D-045). {@code existing} = 이미 공통 패키지로 옮긴 원본 포트 → 그 인터페이스 원문. 새 거래가 같은 원본
   * 포트를 쓰고 모양이 같으면 그 인터페이스를 쓰게 고친다(거래 하나라도). 아직 안 합친 포트는 처음 모을 때처럼 거래 둘 이상이면 합친다 — 이미 모은 거래의 원문도
   * 바뀐다.
   */
  static Result merge(List<Module> modules, String portsPkg, Map<String, String> existing) {
    Map<String, List<Module>> byType = new LinkedHashMap<>();
    for (Module m : modules) {
      for (ExternalPorts.Port p : m.manifest().ports()) {
        byType.computeIfAbsent(p.type(), k -> new ArrayList<>()).add(m);
      }
    }
    List<Shared> shared = new ArrayList<>();
    Map<String, String> separate = new LinkedHashMap<>();
    Map<String, String> files = new LinkedHashMap<>();
    Set<String> moved = new TreeSet<>();
    Set<String> names = new TreeSet<>();
    existing.keySet().forEach(t -> names.add(simpleName(t)));
    for (Map.Entry<String, List<Module>> e : byType.entrySet()) {
      String simple = simpleName(e.getKey());
      String fqcn = portsPkg + "." + simple;
      if (existing.containsKey(e.getKey())) {
        joinExisting(e.getValue(), e.getKey(), fqcn, existing.get(e.getKey()), separate, moved);
        shared.add(new Shared(e.getKey(), fqcn, txs(e.getValue())));
        continue;
      }
      if (e.getValue().size() < 2) {
        continue;
      }
      List<String> sources = new ArrayList<>();
      String why =
          names.contains(simple)
              ? "같은 이름의 다른 원본 포트를 이미 합쳤다"
              : reason(e.getValue(), simple, sources);
      if (why != null) {
        separate.put(e.getKey(), why);
        continue;
      }
      names.add(simple);
      files.put(
          "src/main/java/" + fqcn.replace('.', '/') + ".java",
          sharedSource(sources.get(0), portsPkg));
      for (Module m : e.getValue()) {
        rewrite(m, simple, fqcn);
        moved.add(m.manifest().tx());
      }
      shared.add(new Shared(e.getKey(), fqcn, txs(e.getValue())));
    }
    return new Result(shared, separate, files, moved);
  }

  /** 이미 합친 포트: 자기 인터페이스를 가진 거래(새로 더한 것)만 모양을 견줘 공통 인터페이스로 바꾼다. */
  private static void joinExisting(
      List<Module> users,
      String type,
      String fqcn,
      String sharedSrc,
      Map<String, String> separate,
      Set<String> moved) {
    String simple = simpleName(type);
    for (Module m : users) {
      String src = source(m, simple);
      if (src == null) {
        continue;
      }
      String why = local(m, simple, src);
      if (why == null && !normalizedShared(src).equals(normalizedShared(sharedSrc))) {
        why = m.manifest().tx() + " 의 " + simple + " 가 이미 합친 공통 인터페이스와 모양이 다르다";
      }
      if (why != null) {
        separate.merge(type, why, (a, b) -> a + "; " + b);
        continue;
      }
      rewrite(m, simple, fqcn);
      moved.add(m.manifest().tx());
    }
  }

  /** 인터페이스 원문을 견줄 모양으로(공통 인터페이스에 붙인 public 은 거래 쪽에 없을 수 있어 뗀다). */
  private static String normalizedShared(String src) {
    return normalized(src).replaceFirst("\\bpublic interface ", "interface ");
  }

  private static String simpleName(String type) {
    return type.substring(type.lastIndexOf('.') + 1);
  }

  private static List<String> txs(List<Module> users) {
    return users.stream().map(m -> m.manifest().tx()).toList();
  }

  /** 합칠 수 없는 까닭(없으면 null). 각 거래의 인터페이스 원문을 {@code sources} 에 모은다. */
  private static String reason(List<Module> users, String simple, List<String> sources) {
    for (Module m : users) {
      String src = source(m, simple);
      String why =
          src == null ? m.manifest().tx() + " 에 인터페이스 " + simple + " 가 없다" : local(m, simple, src);
      if (why != null) {
        return why;
      }
      sources.add(src);
    }
    return sources.stream().map(SharedPorts::normalized).distinct().count() > 1
        ? "거래마다 생성된 인터페이스 모양이 다르다"
        : null;
  }

  /** 모듈 base 패키지 아래 {@code <이름>.java} 중 그 이름의 인터페이스를 선언한 원문의 경로. */
  private static String path(Module m, String simple) {
    Pattern decl = Pattern.compile("\\binterface\\s+" + simple + "\\b");
    String base = "src/main/java/" + m.manifest().pkg().replace('.', '/') + "/";
    for (Map.Entry<String, String> f : m.files().entrySet()) {
      if (f.getKey().startsWith(base)
          && f.getKey().endsWith("/" + simple + ".java")
          && decl.matcher(f.getValue()).find()) {
        return f.getKey();
      }
    }
    return null;
  }

  private static String source(Module m, String simple) {
    String p = path(m, simple);
    return p == null ? null : m.files().get(p);
  }

  /** 인터페이스가 같은 패키지의 다른 타입을 쓰면 옮길 수 없다 — 그 까닭, 아니면 null. */
  private static String local(Module m, String simple, String src) {
    String dir = path(m, simple);
    String pkgDir = dir.substring(0, dir.lastIndexOf('/') + 1);
    Set<String> sameDir = new TreeSet<>();
    for (String f : m.files().keySet()) {
      if (f.startsWith(pkgDir) && f.endsWith(".java") && f.indexOf('/', pkgDir.length()) < 0) {
        sameDir.add(f.substring(pkgDir.length(), f.length() - ".java".length()));
      }
    }
    sameDir.remove(simple);
    Matcher w = WORD.matcher(normalized(src));
    while (w.find()) {
      if (sameDir.contains(w.group())) {
        return m.manifest().tx() + " 의 " + simple + " 가 같은 패키지의 " + w.group() + " 를 쓴다";
      }
    }
    return null;
  }

  /** 패키지 선언·주석·공백을 뺀 원문(같은 모양인지 견준다). */
  static String normalized(String src) {
    String s = PACKAGE.matcher(src).replaceFirst("");
    s = COMMENTS.matcher(s).replaceAll(" ");
    return s.replaceAll("\\s+", " ").strip();
  }

  private static String sharedSource(String src, String portsPkg) {
    String s = PACKAGE.matcher(src).replaceFirst("package " + portsPkg + ";");
    // 다른 거래 패키지에서 쓰려면 public 이어야 한다
    s = s.replaceFirst("(?m)^(\\s*)interface\\s", "$1public interface ");
    return "// SYS-MRI 현대화 에이전트가 여러 거래의 같은 원본 포트를 하나로 모은 인터페이스(D-043). 운영 어댑터는 이것 하나를 구현한다.\n" + s;
  }

  /** 모듈에서 포트 파일을 지우고, 참조를 새 FQCN 으로 바꾼다(같은 패키지라 import 가 없던 파일엔 import 를 더한다). */
  private static void rewrite(Module m, String simple, String fqcn) {
    String old = path(m, simple);
    String oldPkg =
        old.substring("src/main/java/".length(), old.lastIndexOf('/')).replace('/', '.');
    String oldFqcn = oldPkg + "." + simple;
    m.files().remove(old);
    Pattern ref = Pattern.compile("\\b" + simple + "\\b");
    Pattern qualified = Pattern.compile("\\b" + Pattern.quote(oldFqcn) + "\\b");
    for (Map.Entry<String, String> f : m.files().entrySet()) {
      if (!f.getKey().endsWith(".java")) {
        continue;
      }
      String s = qualified.matcher(f.getValue()).replaceAll(Matcher.quoteReplacement(fqcn));
      Matcher pk = PACKAGE.matcher(s);
      boolean visible =
          pk.find() && (pk.group(1).equals(oldPkg) || s.contains("import " + oldPkg + ".*;"));
      if (visible && ref.matcher(s).find() && !s.contains("import " + fqcn + ";")) {
        s = s.substring(0, pk.end()) + "\n\nimport " + fqcn + ";" + s.substring(pk.end());
      }
      f.setValue(s);
    }
  }
}
