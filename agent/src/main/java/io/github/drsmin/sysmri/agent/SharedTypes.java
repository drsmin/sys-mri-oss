package io.github.drsmin.sysmri.agent;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.lang.model.element.Modifier;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

/**
 * 여러 거래를 모을 때 거래마다 똑같이 생성된 DAO·VO(레코드·enum·예외·{@code @Repository} 등)를 공통 패키지 타입 하나로 합친다(D-061). 거래
 * 코드를 바꾸지 않고 옮기기만 한다 — 같은 원문이라 동작이 같고, 거래별 특성 테스트가 그대로 돌며 확인한다.
 *
 * <p>합치는 조건: 거래 패키지 기준 같은 상대 경로·이름이고, 패키지·주석·공백·거래 패키지 이름을 빼면 같은 원문이며, 그 타입이 쓰는 거래 패키지 타입도 모두 같이
 * 합쳐진다. 옮겨도 그대로 컴파일되도록 최상위는 public, 멤버는 public 또는 private 이어야 한다(패키지 전용·protected 는 다른 패키지에서 못 쓴다).
 * 빈 하나를 거래들이 같이 쓰게 되므로 상태를 갖는 빈(final 아닌 인스턴스 필드)은 합치지 않는다. 서비스·컨트롤러·설정·외부 연동 포트({@link
 * SharedPorts})는 대상이 아니다.
 */
final class SharedTypes {

  private static final Pattern PACKAGE = Pattern.compile("(?m)^package\\s+([\\w.]+)\\s*;");
  private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);
  private static final Set<String> NOT_SHARED =
      Set.of(
          "Service",
          "Controller",
          "RestController",
          "ControllerAdvice",
          "RestControllerAdvice",
          "Configuration",
          "SpringBootApplication");
  private static final Set<String> BEANS = Set.of("Component", "Repository");
  private static final String ENTRY = " 라 거래마다 둔다";

  /** 공통 타입을 머리에 적는 주석. */
  static final String HEADER =
      "// SYS-MRI 현대화 에이전트가 여러 거래에서 똑같이 생성된 타입을 하나로 모았다(D-061). 고치면 쓰는 거래 모두의 특성 테스트로 확인한다.\n";

  private SharedTypes() {}

  /**
   * 공통 타입 하나.
   *
   * @param fqcn 공통 패키지의 FQCN
   * @param txs 쓰는 거래(모은 순서)
   */
  record Common(String fqcn, List<String> txs) {

    Common {
      txs = List.copyOf(txs);
    }
  }

  /**
   * 합친 결과.
   *
   * @param common 공통 타입(이미 있던 것 포함)
   * @param separate 여러 거래에 같은 이름으로 있지만 합치지 못한 타입(거래 패키지 기준 이름) → 까닭
   * @param files 공통 패키지에 새로 쓸 파일
   * @param moved 타입을 공통 패키지로 옮긴 거래
   */
  record Result(
      List<Common> common,
      Map<String, String> separate,
      Map<String, String> files,
      Set<String> moved) {}

  /**
   * 이미 모은 프로젝트의 공통 타입(D-045 거래 더하기).
   *
   * @param users 쓰는 거래
   * @param source 디스크의 원문
   */
  record Existing(List<String> users, String source) {}

  /** 거래 파일 하나의 분석. */
  private record Info(String sig, Set<String> deps, String problem) {}

  /** 처음 모을 때. */
  static Result merge(List<SharedPorts.Module> modules, String commonPkg) {
    return merge(modules, commonPkg, Map.of(), List.of());
  }

  /**
   * @param existing 이미 있는 공통 타입 FQCN → 쓰는 거래·원문. 새 거래가 같은 모양이면 그것을 쓰게 고친다(거래 하나라도)
   * @param outside 거래 밖 파일(어댑터·사람이 둔 파일) 원문 — 거래 타입을 FQCN 으로 쓰면 그 타입은 옮기지 않는다
   */
  static Result merge(
      List<SharedPorts.Module> modules,
      String commonPkg,
      Map<String, Existing> given,
      Collection<String> outside) {
    Map<String, Existing> existing = new LinkedHashMap<>(given);
    Map<String, String> carried = carried(modules, commonPkg, existing);
    Result r = mergeWith(modules, commonPkg, existing, outside);
    if (carried.isEmpty()) {
      return r;
    }
    Map<String, String> files = new LinkedHashMap<>(carried);
    files.putAll(r.files());
    return new Result(r.common(), r.separate(), files, r.moved());
  }

  /**
   * 생성 때 이미 모은 공통 타입을 import 해 쓴 거래(D-062)는 그 원문을 공통 패키지 경로에 들고 온다. 모듈에서 떼어 이미 있는 공통 타입의 사용자로 붙인다 —
   * 프로젝트(또는 함께 모으는 다른 거래)의 것과 원문이 다르면 거절한다(고친 공통 타입은 다른 거래 동작을 바꾼다).
   *
   * @param existing 이미 있는 공통 타입 — 들고 온 것을 더한다
   * @return 디스크에 아직 없어 새로 쓸 공통 타입 파일(경로 → 원문)
   */
  private static Map<String, String> carried(
      List<SharedPorts.Module> modules, String commonPkg, Map<String, Existing> existing) {
    Map<String, String> out = new LinkedHashMap<>();
    String commonDir = "src/main/java/" + commonPkg.replace('.', '/') + "/";
    for (SharedPorts.Module m : modules) {
      String own = "src/main/java/" + m.manifest().pkg().replace('.', '/') + "/";
      for (String path : List.copyOf(m.files().keySet())) {
        // 거래 패키지 밖이라도 공통 패키지가 아니면(원본 VO 쌍둥이 등, D-052) 그대로 둔다
        if (!path.startsWith(commonDir) || !path.endsWith(".java") || path.startsWith(own)) {
          continue;
        }
        String tx = m.manifest().tx();
        String src = m.files().remove(path);
        String fqcn =
            path.substring("src/main/java/".length(), path.length() - ".java".length())
                .replace('/', '.');
        Existing ex = existing.get(fqcn);
        if (ex == null) {
          existing.put(fqcn, new Existing(List.of(tx), src));
          out.put(path, src);
        } else if (!sig(ex.source(), commonPkg, commonPkg).equals(sig(src, commonPkg, commonPkg))) {
          throw new IllegalArgumentException(
              tx
                  + " 가 가져온 공통 타입 "
                  + fqcn
                  + " 의 원문이 이미 있는 것과 다르다 — 공통 타입은 고치지 않는다(다른 거래가 같이 쓴다). "
                  + "고칠 것이면 그 거래 패키지에 따로 두고 다시 modernize");
        } else {
          List<String> users = new ArrayList<>(ex.users());
          if (!users.contains(tx)) {
            users.add(tx);
          }
          existing.put(fqcn, new Existing(users, ex.source()));
        }
      }
    }
    return out;
  }

  private static Result mergeWith(
      List<SharedPorts.Module> modules,
      String commonPkg,
      Map<String, Existing> existing,
      Collection<String> outside) {
    Map<String, String> existingRel = new LinkedHashMap<>();
    existing
        .keySet()
        .forEach(
            f ->
                existingRel.put(
                    f.substring(commonPkg.length() + 1).replace('.', '/') + ".java", f));
    Map<String, Map<String, Info>> byRel = new TreeMap<>();
    for (SharedPorts.Module m : modules) {
      boolean supported = supportsCommon(m);
      candidates(m)
          .forEach(
              (rel, src) -> {
                Info info = info(m, rel, src, commonPkg, existingRel.keySet());
                if (entry(info)) {
                  // 서비스·컨트롤러 등은 본래 거래마다 둔다 — 검토 목록에도 올리지 않는다
                  return;
                }
                if (!supported) {
                  info =
                      new Info(
                          info.sig(),
                          info.deps(),
                          m.manifest().tx() + " 의 특성 테스트가 공통 타입 패키지를 모르는 옛 틀이다(다시 modernize)");
                } else if (info.problem() == null && pinned(m, rel, outside)) {
                  info =
                      new Info(
                          info.sig(), info.deps(), "거래 밖 파일(어댑터 등)이 " + oldFqcn(m, rel) + " 를 쓴다");
                }
                byRel.computeIfAbsent(rel, k -> new LinkedHashMap<>()).put(m.manifest().tx(), info);
              });
    }
    Map<String, String> separate = new TreeMap<>();
    Map<String, Set<String>> groups = new TreeMap<>();
    for (Map.Entry<String, Map<String, Info>> e : byRel.entrySet()) {
      String rel = e.getKey();
      Existing ex = existingRel.containsKey(rel) ? existing.get(existingRel.get(rel)) : null;
      String exSig =
          ex == null ? null : info(null, rel, ex.source(), commonPkg, existingRel.keySet()).sig();
      Set<String> g = group(rel, e.getValue(), exSig, separate);
      if (!g.isEmpty() || ex != null) {
        groups.put(rel, g);
      }
    }
    Map<String, Set<String>> fixedUsers = new LinkedHashMap<>();
    existingRel.forEach((rel, f) -> fixedUsers.put(rel, new TreeSet<>(existing.get(f).users())));
    settle(groups, byRel, fixedUsers, existingRel.keySet(), separate);
    return apply(modules, commonPkg, groups, fixedUsers, existingRel, separate);
  }

  private static boolean entry(Info info) {
    return info.problem() != null && info.problem().endsWith(ENTRY);
  }

  /** 같은 이름(상대 경로) 파일들에서 합칠 거래 묶음. 이미 공통 타입이 있으면 그 모양과 같은 것만. */
  private static Set<String> group(
      String rel, Map<String, Info> infos, String exSig, Map<String, String> separate) {
    Map<String, Set<String>> bySig = new LinkedHashMap<>();
    List<String> problems = new ArrayList<>();
    infos.forEach(
        (tx, info) -> {
          if (info.problem() != null) {
            problems.add(info.problem());
          } else {
            bySig.computeIfAbsent(info.sig(), k -> new TreeSet<>()).add(tx);
          }
        });
    Set<String> best = new TreeSet<>();
    if (exSig != null) {
      best.addAll(bySig.getOrDefault(exSig, Set.of()));
    } else {
      for (Set<String> s : bySig.values()) {
        if (s.size() >= 2 && s.size() > best.size()) {
          best = s;
        }
      }
    }
    int total = infos.size() + (exSig == null ? 0 : 1);
    if (total >= 2 && best.size() < infos.size()) {
      List<String> why = new ArrayList<>(problems);
      Set<String> other = new TreeSet<>(infos.keySet());
      other.removeAll(best);
      other.removeIf(tx -> infos.get(tx).problem() != null);
      if (!other.isEmpty()) {
        why.add(
            (exSig != null ? "이미 모은 공통 타입과 모양이 다르다: " : "거래마다 생성된 모양이 다르다: ")
                + String.join(", ", other));
      }
      separate.put(typeName(rel), String.join("; ", why));
    }
    return best;
  }

  /** 합칠 묶음의 거래가 쓰는 거래 패키지 타입도 그 거래에서 같이 합쳐질 때까지 줄인다. */
  private static void settle(
      Map<String, Set<String>> groups,
      Map<String, Map<String, Info>> byRel,
      Map<String, Set<String>> fixedUsers,
      Set<String> existingRels,
      Map<String, String> separate) {
    boolean changed = true;
    while (changed) {
      changed = false;
      for (Map.Entry<String, Set<String>> g : groups.entrySet()) {
        for (String tx : List.copyOf(g.getValue())) {
          for (String dep : byRel.get(g.getKey()).get(tx).deps()) {
            boolean ok =
                groups.getOrDefault(dep, Set.of()).contains(tx)
                    || fixedUsers.getOrDefault(dep, Set.of()).contains(tx);
            if (!ok) {
              g.getValue().remove(tx);
              separate.merge(
                  typeName(g.getKey()),
                  tx + " 의 " + typeName(g.getKey()) + " 가 합치지 않는 " + typeName(dep) + " 를 쓴다",
                  (a, b) -> a + "; " + b);
              changed = true;
              break;
            }
          }
        }
        if (!existingRels.contains(g.getKey()) && g.getValue().size() == 1) {
          String tx = g.getValue().iterator().next();
          g.getValue().clear();
          separate.merge(
              typeName(g.getKey()), "같이 합칠 거래가 " + tx + " 하나만 남았다", (a, b) -> a + "; " + b);
          changed = true;
        }
      }
    }
  }

  private static Result apply(
      List<SharedPorts.Module> modules,
      String commonPkg,
      Map<String, Set<String>> groups,
      Map<String, Set<String>> fixedUsers,
      Map<String, String> existingRel,
      Map<String, String> separate) {
    Map<String, String> files = new LinkedHashMap<>();
    Set<String> moved = new TreeSet<>();
    Map<String, Set<String>> users = new TreeMap<>();
    Set<String> rels = new TreeSet<>(groups.keySet());
    rels.addAll(fixedUsers.keySet());
    for (String rel : rels) {
      Set<String> u = new LinkedHashSet<>(fixedUsers.getOrDefault(rel, Set.of()));
      u.addAll(groups.getOrDefault(rel, Set.of()));
      if (!u.isEmpty()) {
        users.put(rel, u);
      }
    }
    for (SharedPorts.Module m : modules) {
      Map<String, String> renames = new LinkedHashMap<>();
      for (Map.Entry<String, Set<String>> g : groups.entrySet()) {
        if (!g.getValue().contains(m.manifest().tx())) {
          continue;
        }
        String rel = g.getKey();
        String fqcn = commonPkg + "." + typeName(rel);
        if (!existingRel.containsKey(rel) && !files.containsKey(javaPath(fqcn))) {
          files.put(javaPath(fqcn), commonSource(m, rel, commonPkg));
        }
        renames.put(oldFqcn(m, rel), fqcn);
      }
      if (!renames.isEmpty()) {
        rewrite(m, renames);
        moved.add(m.manifest().tx());
      }
    }
    List<Common> common = new ArrayList<>();
    users.forEach(
        (rel, u) -> {
          List<String> ordered = new ArrayList<>();
          modules.forEach(
              m -> {
                if (u.contains(m.manifest().tx())) {
                  ordered.add(m.manifest().tx());
                }
              });
          u.stream().filter(t -> !ordered.contains(t)).forEach(ordered::add);
          common.add(new Common(commonPkg + "." + typeName(rel), ordered));
        });
    return new Result(common, separate, files, moved);
  }

  /** 거래 패키지의 합칠 수 있는 종류 파일: 상대 경로({@code dto/X.java}) → 원문. 호환 입구·포트는 뺀다. */
  private static Map<String, String> candidates(SharedPorts.Module m) {
    String base = "src/main/java/" + m.manifest().pkg().replace('.', '/') + "/";
    Set<String> ports = new TreeSet<>();
    m.manifest().ports().forEach(p -> ports.add(p.type().substring(p.type().lastIndexOf('.') + 1)));
    Map<String, String> out = new TreeMap<>();
    m.files()
        .forEach(
            (path, src) -> {
              if (!path.startsWith(base) || !path.endsWith(".java")) {
                return;
              }
              String rel = path.substring(base.length());
              String simple =
                  rel.substring(rel.lastIndexOf('/') + 1, rel.length() - ".java".length());
              if (rel.startsWith("compat/")
                  || simple.equals("package-info")
                  || ports.contains(simple)) {
                return;
              }
              out.put(rel, src);
            });
    return out;
  }

  /** 모듈의 특성 테스트(있으면)가 공통 타입 패키지도 스캔하는 틀인가 — 옛 틀이면 옮긴 빈을 못 찾는다. */
  static boolean supportsCommon(SharedPorts.Module m) {
    boolean anyTest = false;
    for (Map.Entry<String, String> f : m.files().entrySet()) {
      if (f.getKey().endsWith("/TargetTxProbe.java")) {
        anyTest = true;
        if (f.getValue().contains("common.package")) {
          return true;
        }
      }
    }
    return !anyTest;
  }

  private static boolean pinned(SharedPorts.Module m, String rel, Collection<String> outside) {
    Pattern p = Pattern.compile("\\b" + Pattern.quote(oldFqcn(m, rel)) + "\\b");
    return outside.stream().anyMatch(s -> p.matcher(s).find());
  }

  /**
   * 파일 하나를 읽어 견줄 모양·쓰는 거래 타입·옮길 수 없는 까닭을 낸다. {@code m} 이 null 이면 공통 패키지의 이미 있는 타입.
   *
   * @param rel 거래 패키지(또는 공통 패키지) 기준 상대 경로
   */
  private static Info info(
      SharedPorts.Module m, String rel, String src, String commonPkg, Set<String> existingRels) {
    String own = m == null ? commonPkg : m.manifest().pkg();
    CompilationUnitTree cu = parse(src, rel);
    if (cu == null
        || cu.getTypeDecls().size() != 1
        || !(cu.getTypeDecls().get(0) instanceof ClassTree)) {
      return new Info("", Set.of(), typeName(rel) + " 를 읽지 못했다(최상위 타입 하나가 아니다)");
    }
    Refs refs = new Refs();
    refs.scan(cu.getImports(), null);
    refs.scan(cu.getTypeDecls(), null);
    Set<String> deps = new TreeSet<>();
    String unknown = deps(refs, rel, new Scope(m, own, commonPkg, existingRels), deps);
    String problem = problem((ClassTree) cu.getTypeDecls().get(0));
    if (problem == null) {
      problem = unknown;
    }
    if (problem == null && m != null) {
      problem = unmergeable(m, rel, deps, existingRels);
    }
    return new Info(sig(src, own, commonPkg) + " | " + deps, deps, problem);
  }

  /** 파일을 읽는 자리: 거래 모듈(null 이면 공통 패키지)·자기 패키지·공통 패키지·이미 있는 공통 타입. */
  private record Scope(
      SharedPorts.Module m, String own, String commonPkg, Set<String> existingRels) {}

  /** 원문이 쓰는 거래(또는 공통) 패키지 타입을 {@code deps} 에 모은다. 알 수 없는 이름을 쓰면 그 까닭. */
  private static String deps(Refs refs, String rel, Scope sc, Set<String> deps) {
    String dir = rel.contains("/") ? rel.substring(0, rel.lastIndexOf('/') + 1) : "";
    Set<String> local =
        sc.m() == null ? names(sc.existingRels(), dir) : names(candidatesAndOthers(sc.m()), dir);
    for (String id : refs.ids) {
      String r = dir + id + ".java";
      if (local.contains(id) && !r.equals(rel)) {
        deps.add(r);
      }
    }
    return qualifiedDeps(refs, rel, sc, deps);
  }

  /** 점으로 이은 이름(import·FQCN) 중 거래·공통 패키지 것을 {@code deps} 에. 알 수 없는 이름이면 그 까닭. */
  private static String qualifiedDeps(Refs refs, String rel, Scope sc, Set<String> deps) {
    String unknown = null;
    for (String q : refs.qualified()) {
      for (String pkg : new LinkedHashSet<>(List.of(sc.own(), sc.commonPkg()))) {
        if (!q.startsWith(pkg + ".")) {
          continue;
        }
        boolean common = pkg.equals(sc.commonPkg());
        String r =
            resolve(q.substring(pkg.length() + 1), sc.m(), common ? sc.existingRels() : null);
        if (r == null && unknown == null) {
          unknown = typeName(rel) + " 가 알 수 없는 거래 패키지 이름 " + q + " 를 쓴다";
        } else if (r != null && !r.equals(rel)) {
          deps.add(r);
        }
      }
    }
    return unknown;
  }

  /** 거래 파일이 쓰는 타입 중 합칠 수 있는 종류가 아닌 것(포트 등)이 있으면 그 까닭. */
  private static String unmergeable(
      SharedPorts.Module m, String rel, Set<String> deps, Set<String> existingRels) {
    Map<String, String> cands = candidates(m);
    for (String d : deps) {
      if (!cands.containsKey(d) && !existingRels.contains(d)) {
        return m.manifest().tx() + " 의 " + typeName(rel) + " 가 합칠 수 없는 " + typeName(d) + " 를 쓴다";
      }
    }
    return null;
  }

  /** 디렉터리 {@code dir} 바로 아래 타입 이름들. */
  private static Set<String> names(Collection<String> rels, String dir) {
    Set<String> out = new TreeSet<>();
    for (String r : rels) {
      if (r.startsWith(dir) && r.indexOf('/', dir.length()) < 0) {
        out.add(r.substring(dir.length(), r.length() - ".java".length()));
      }
    }
    return out;
  }

  private static Set<String> candidatesAndOthers(SharedPorts.Module m) {
    String base = "src/main/java/" + m.manifest().pkg().replace('.', '/') + "/";
    Set<String> out = new TreeSet<>();
    m.files().keySet().stream()
        .filter(p -> p.startsWith(base) && p.endsWith(".java"))
        .forEach(p -> out.add(p.substring(base.length())));
    return out;
  }

  /** {@code a.b.C.D}(패키지 뒤) → 있는 파일 {@code a/b/C.java}. 없으면 null. */
  private static String resolve(String tail, SharedPorts.Module m, Set<String> existingRels) {
    if (tail.endsWith("*")) {
      return null;
    }
    String[] parts = tail.split("\\.");
    for (int n = parts.length; n >= 1; n--) {
      String r = String.join("/", java.util.Arrays.copyOf(parts, n)) + ".java";
      boolean found =
          existingRels != null
              ? existingRels.contains(r)
              : m == null || candidatesAndOthers(m).contains(r);
      if (found) {
        return r;
      }
    }
    return null;
  }

  /** 옮기면 컴파일되지 않거나 동작이 바뀌는 까닭(없으면 null). */
  private static String problem(ClassTree top) {
    String name = top.getSimpleName().toString();
    for (String a : annotations(top.getModifiers())) {
      if (NOT_SHARED.contains(a)) {
        return name + " 는 @" + a + ENTRY;
      }
    }
    if (!top.getModifiers().getFlags().contains(Modifier.PUBLIC)) {
      return name + " 가 public 이 아니다(다른 패키지에서 못 쓴다)";
    }
    boolean bean = annotations(top.getModifiers()).stream().anyMatch(BEANS::contains);
    if (bean) {
      for (Tree t : top.getMembers()) {
        if (t instanceof VariableTree v
            && !v.getModifiers().getFlags().contains(Modifier.STATIC)
            && !v.getModifiers().getFlags().contains(Modifier.FINAL)) {
          return name + " 빈이 상태(final 아닌 필드 " + v.getName() + ")를 가져 거래끼리 나눠 쓰면 동작이 바뀔 수 있다";
        }
      }
    }
    return access(top);
  }

  /** 패키지 전용·protected 멤버(옮기면 거래 코드가 못 쓴다)를 찾는다. 인터페이스 멤버·enum 생성자는 본래 정해져 있다. */
  private static String access(ClassTree c) {
    Tree.Kind k = c.getKind();
    boolean iface = k == Tree.Kind.INTERFACE || k == Tree.Kind.ANNOTATION_TYPE;
    for (Tree t : c.getMembers()) {
      String why =
          t instanceof ClassTree nested ? nested(c, nested, iface) : iface ? null : member(c, t);
      if (why != null) {
        return why;
      }
    }
    return null;
  }

  private static String nested(ClassTree outer, ClassTree nested, boolean inInterface) {
    if (!inInterface && !visible(nested.getModifiers())) {
      return outer.getSimpleName() + "." + nested.getSimpleName() + " 가 public 이 아니다";
    }
    return access(nested);
  }

  /** 클래스·record·enum 의 메서드·필드 하나(enum 생성자는 본래 private). */
  private static String member(ClassTree c, Tree t) {
    if (t instanceof MethodTree mt) {
      boolean enumCtor = c.getKind() == Tree.Kind.ENUM && mt.getName().contentEquals("<init>");
      if (!enumCtor && !visible(mt.getModifiers())) {
        return c.getSimpleName() + "." + mt.getName() + " 가 패키지 전용이다(public 이어야 옮긴다)";
      }
    } else if (t instanceof VariableTree v && !visible(v.getModifiers())) {
      return c.getSimpleName() + "." + v.getName() + " 가 패키지 전용이다(public 이어야 옮긴다)";
    }
    return null;
  }

  private static boolean visible(ModifiersTree mods) {
    return mods.getFlags().contains(Modifier.PUBLIC) || mods.getFlags().contains(Modifier.PRIVATE);
  }

  private static List<String> annotations(ModifiersTree mods) {
    List<String> out = new ArrayList<>();
    mods.getAnnotations()
        .forEach(
            a -> {
              String n = a.getAnnotationType().toString();
              out.add(n.substring(n.lastIndexOf('.') + 1));
            });
    return out;
  }

  private static CompilationUnitTree parse(String src, String rel) {
    JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
    if (javac == null) {
      throw new IllegalStateException("JDK 컴파일러가 없다(JRE 가 아니라 JDK 로 실행한다)");
    }
    JavaFileObject fo =
        new SimpleJavaFileObject(URI.create("string:///" + rel), JavaFileObject.Kind.SOURCE) {
          @Override
          public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return src;
          }
        };
    boolean[] error = {false};
    JavacTask task =
        (JavacTask)
            javac.getTask(
                null,
                null,
                d -> error[0] |= d.getKind() == javax.tools.Diagnostic.Kind.ERROR,
                List.of("-proc:none"),
                null,
                List.of(fo));
    try {
      for (CompilationUnitTree cu : task.parse()) {
        return error[0] ? null : cu;
      }
    } catch (java.io.IOException e) {
      return null;
    }
    return null;
  }

  /** 견줄 모양: 패키지·주석·공백을 빼고, 거래·공통 패키지 이름을 같은 자리표시로, 그 패키지 import 줄은 뺀다(대신 쓰는 타입 목록을 견준다). */
  static String sig(String src, String own, String commonPkg) {
    String s = PACKAGE.matcher(src).replaceFirst("");
    s = COMMENTS.matcher(s).replaceAll(" ");
    for (String p : new LinkedHashSet<>(List.of(own, commonPkg))) {
      s = s.replaceAll("\\b" + Pattern.quote(p) + "\\.", "@.");
    }
    s = s.replaceAll("(?m)^\\s*import\\s+@\\.[\\w.]+\\s*;", "");
    return s.replaceAll("\\s+", " ").strip();
  }

  /** 공통 패키지 타입 원문: 패키지와 거래 패키지 참조를 공통 패키지로. */
  private static String commonSource(SharedPorts.Module m, String rel, String commonPkg) {
    String src = m.files().get(path(m, rel));
    String fqcn = commonPkg + "." + typeName(rel);
    String pkg = fqcn.substring(0, fqcn.lastIndexOf('.'));
    String s = PACKAGE.matcher(src).replaceFirst(Matcher.quoteReplacement("package " + pkg + ";"));
    s =
        s.replaceAll(
            "\\b" + Pattern.quote(m.manifest().pkg()) + "\\.",
            Matcher.quoteReplacement(commonPkg + "."));
    return HEADER + s;
  }

  /**
   * 모듈에서 옮긴 타입 파일을 지우고 남은 Java 파일의 참조를 새 FQCN 으로 바꾼다(FQCN·import 는 바꾸고, 같은 패키지라 import 가 없던 파일엔
   * import 를 더한다).
   */
  static void rewrite(SharedPorts.Module m, Map<String, String> renames) {
    renames.keySet().forEach(old -> m.files().remove(javaPath(old)));
    for (Map.Entry<String, String> f : m.files().entrySet()) {
      if (!f.getKey().endsWith(".java")) {
        continue;
      }
      String s = f.getValue();
      for (Map.Entry<String, String> r : renames.entrySet()) {
        s = rename(s, r.getKey(), r.getValue());
      }
      f.setValue(s);
    }
  }

  /** 원문 하나에서 타입 하나의 참조를 바꾼다(SharedPorts 와 같은 규칙). */
  static String rename(String src, String oldFqcn, String fqcn) {
    String oldPkg = oldFqcn.substring(0, oldFqcn.lastIndexOf('.'));
    String simple = oldFqcn.substring(oldFqcn.lastIndexOf('.') + 1);
    String s =
        Pattern.compile("\\b" + Pattern.quote(oldFqcn) + "\\b")
            .matcher(src)
            .replaceAll(Matcher.quoteReplacement(fqcn));
    Matcher pk = PACKAGE.matcher(s);
    boolean visible =
        pk.find() && (pk.group(1).equals(oldPkg) || s.contains("import " + oldPkg + ".*;"));
    if (visible
        && Pattern.compile("\\b" + simple + "\\b")
            .matcher(COMMENTS.matcher(s).replaceAll(" "))
            .find()
        && !s.contains("import " + fqcn + ";")) {
      s = s.substring(0, pk.end()) + "\n\nimport " + fqcn + ";" + s.substring(pk.end());
    }
    return s;
  }

  private static String path(SharedPorts.Module m, String rel) {
    return "src/main/java/" + m.manifest().pkg().replace('.', '/') + "/" + rel;
  }

  private static String oldFqcn(SharedPorts.Module m, String rel) {
    return m.manifest().pkg() + "." + typeName(rel);
  }

  /** {@code dto/X.java} → {@code dto.X}. */
  static String typeName(String rel) {
    return rel.substring(0, rel.length() - ".java".length()).replace('/', '.');
  }

  private static String javaPath(String fqcn) {
    return "src/main/java/" + fqcn.replace('.', '/') + ".java";
  }

  /** 원문에 나온 이름: 단순 이름과 점으로 이은 이름(더 긴 이름의 앞부분은 뺀다). */
  private static final class Refs extends TreeScanner<Void, Void> {
    private final Set<String> ids = new TreeSet<>();
    private final Set<String> dotted = new TreeSet<>();

    @Override
    public Void visitIdentifier(IdentifierTree node, Void p) {
      ids.add(node.getName().toString());
      return null;
    }

    @Override
    public Void visitMemberSelect(MemberSelectTree node, Void p) {
      dotted.add(node.toString());
      return super.visitMemberSelect(node, p);
    }

    @Override
    public Void visitImport(ImportTree node, Void p) {
      dotted.add(node.getQualifiedIdentifier().toString());
      return super.visitImport(node, p);
    }

    Set<String> qualified() {
      Set<String> out = new TreeSet<>();
      for (String d : dotted) {
        boolean prefix =
            dotted.stream().anyMatch(o -> o.length() > d.length() && o.startsWith(d + "."));
        if (!prefix) {
          out.add(d);
        }
      }
      return out;
    }
  }
}
