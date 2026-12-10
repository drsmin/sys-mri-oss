package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.difficulty.ModuleScore;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 거래 → 업무 묶음(D-100). 큰 시스템 결과서는 거래를 하나씩 늘어놓는 대신 업무 묶음으로 모아 센다. 묶음은 진입점 파일의 폴더(패키지)에서 정한다:
 *
 * <ol>
 *   <li>모듈(난이도 집계의 모듈)을 떼고, {@code src/main/java/}·{@code webapp/}·{@code WEB-INF/} 같은 소스 뿌리까지 뗀다.
 *   <li>Java 와 그 밖(JSP·XML 화면)을 따로, 거래의 90% 이상이 한 폴더로 모이는 동안 내려간다(공통 접두어 — {@code
 *       kr/sample/web/controller}). 그 아래 첫 폴더가 묶음 이름이다({@code def}·{@code set}). 화면 폴더도 같은 이름이면 한
 *       묶음이 된다.
 *   <li>공통 접두어 밖의 몇 건은 갈라지는 폴더 이름으로({@code batch}). 모듈이 둘 이상이면 이름 앞에 {@code 모듈/}.
 *   <li>그래도 한 묶음뿐이면(모든 컨트롤러가 한 폴더) 파일 이름(클래스)으로 묶는다. 여러 묶음 중 하나가 파일 3개 이상을 한 폴더에 담으면({@code
 *       admin/controller}) 그 묶음만 클래스로 가른다(D-105).
 * </ol>
 *
 * 같은 입력 → 같은 묶음(정렬된 결정론).
 */
final class MriGroups {

  /** 위치가 없는 거래의 묶음. */
  static final String NO_FILE = "(위치 없음)";

  private static final List<String> ROOTS =
      List.of(
          "src/main/java/",
          "src/java/",
          "src/main/webapp/",
          "src/main/resources/",
          "WebContent/",
          "WebRoot/",
          "webapp/",
          "WEB-INF/",
          "java/");

  private static final double DESCEND = 0.9;

  /** 한 폴더에 몰린 묶음을 클래스로 가르는 최소 파일 수(D-105). */
  private static final int CLASS_SPLIT = 3;

  private final Map<String, String> byFile;
  private final Map<String, String> where;

  /** 대응표를 붙였을 때: 폴더 묶음 이름 → 맞은 키(D-101). 맞지 않은 묶음은 없다. */
  private final Map<String, String> applied;

  /** 대응표를 붙이기 전 폴더 묶음 이름 → 대표 폴더. */
  private final Map<String, String> folders;

  private MriGroups(Map<String, String> byFile, Map<String, String> where) {
    this(byFile, where, Map.of(), where);
  }

  private MriGroups(
      Map<String, String> byFile,
      Map<String, String> where,
      Map<String, String> applied,
      Map<String, String> folders) {
    this.byFile = byFile;
    this.where = where;
    this.applied = applied;
    this.folders = folders;
  }

  /** 거래(분류)와 CRUD 행의 위치를 모두 모아 묶는다. */
  static MriGroups of(MriInput in) {
    TreeSet<String> files = new TreeSet<>();
    for (Transaction t : in.patterns().transactions()) {
      files.add(MriChapters.fileOf(t.location()));
    }
    for (var t : in.difficulty().transactions()) {
      files.add(MriChapters.fileOf(t.location()));
    }
    for (CrudMatrix.Row r : in.crud().screens()) {
      files.add(MriChapters.fileOf(r.location()));
    }
    files.remove("");
    return of(files, in.difficulty().modules().stream().map(ModuleScore::module).toList())
        .named(in.criteria().groupNames());
  }

  /**
   * 업무명 대응표(D-101)로 묶음 이름을 바꿔 끼운다. 표에 없는 묶음은 그대로, 같은 업무명이 된 묶음은 하나로 합친다(대표 폴더는 {@code , } 로 잇는다).
   */
  MriGroups named(MriGroupNames names) {
    if (names == null || names.isEmpty()) {
      return this;
    }
    Map<String, String> rename = new TreeMap<>();
    Map<String, String> applied = new TreeMap<>();
    for (Map.Entry<String, String> e : where.entrySet()) {
      names
          .keyFor(e.getKey(), e.getValue())
          .ifPresent(
              k -> {
                rename.put(e.getKey(), names.name(k));
                applied.put(e.getKey(), k);
              });
    }
    if (rename.isEmpty()) {
      return new MriGroups(byFile, where, Map.of(), where);
    }
    Map<String, String> files = new TreeMap<>();
    byFile.forEach((f, g) -> files.put(f, rename.getOrDefault(g, g)));
    Map<String, String> w = new TreeMap<>();
    where.forEach(
        (g, d) -> w.merge(rename.getOrDefault(g, g), d, (a, b) -> a.equals(b) ? a : a + ", " + b));
    return new MriGroups(files, w, applied, where);
  }

  /** 묶음을 정한 파일들. */
  java.util.Set<String> files() {
    return byFile.keySet();
  }

  /** 대응표가 맞은 폴더 묶음 → 키(D-101, 부록용). */
  Map<String, String> applied() {
    return applied;
  }

  /** 대응표 붙이기 전 폴더 묶음 → 대표 폴더(D-101, 부록용). */
  Map<String, String> folders() {
    return folders;
  }

  static MriGroups of(java.util.Collection<String> files, List<String> modules) {
    List<String> roots = new ArrayList<>(modules);
    roots.sort(Comparator.comparingInt(String::length).reversed().thenComparing(s -> s));
    boolean multi = roots.stream().filter(r -> !r.equals(".")).count() > 1;
    // (모듈, 종류) 마다 폴더 조각
    Map<String, Map<String, List<String>>> buckets = new TreeMap<>();
    Map<String, String> moduleOf = new TreeMap<>();
    for (String f : new TreeSet<>(files)) {
      String module = module(f, roots);
      String rel = module.isEmpty() ? f : f.substring(module.length() + 1);
      String kind = f.endsWith(".java") ? "java" : "web";
      buckets
          .computeIfAbsent(module + "\t" + kind, k -> new TreeMap<>())
          .put(f, Arrays.asList(dirs(rel)));
      moduleOf.put(f, module);
    }
    Map<String, String> byFile = new TreeMap<>();
    Map<String, String> where = new TreeMap<>();
    for (Map<String, List<String>> bucket : buckets.values()) {
      Map<String, String[]> named = bucket(bucket);
      for (Map.Entry<String, String[]> e : named.entrySet()) {
        String module = multi ? moduleOf.get(e.getKey()) : "";
        String[] nd = e.getValue();
        String n = module.isEmpty() ? nd[0] : module + "/" + nd[0];
        String d = module.isEmpty() ? nd[1] : module + "/" + nd[1];
        byFile.put(e.getKey(), n);
        where.putIfAbsent(n, d);
      }
    }
    if (new TreeSet<>(byFile.values()).size() == 1 && byFile.size() > 1) {
      byFile.replaceAll((f, g) -> stem(f));
      where.clear();
      for (Map.Entry<String, String> e : byFile.entrySet()) {
        where.putIfAbsent(e.getValue(), e.getKey());
      }
    }
    return new MriGroups(byFile, where);
  }

  /** (모듈, 종류) 하나의 파일 → {묶음 이름, 대표 폴더}(모듈 앞붙이기 전). */
  private static Map<String, String[]> bucket(Map<String, List<String>> bucket) {
    List<String> base = base(bucket.values());
    Map<String, String[]> first = new TreeMap<>();
    Map<String, Map<String, List<String>>> under = new TreeMap<>();
    for (Map.Entry<String, List<String>> e : bucket.entrySet()) {
      String[] nd = name(e.getValue(), base, "");
      first.put(e.getKey(), nd);
      List<String> p = e.getValue();
      int at = diverge(p, base);
      if (at < p.size()) {
        under
            .computeIfAbsent(nd[0], k -> new TreeMap<>())
            .put(e.getKey(), p.subList(at + 1, p.size()));
      }
    }
    Map<String, String[]> out = new TreeMap<>(first);
    out.putAll(refine(under, first));
    return out;
  }

  /**
   * 한 묶음이 거래 대부분을 차지해 공통 접두어가 그 위에서 멈춘 경우(예: {@code web} 73건·{@code api} 19건 — 90% 미만), 그 묶음 안에서 같은
   * 규칙으로 한 번 더 내려가 하위 폴더 둘 이상으로 갈라지면 그것을 묶음으로 쓴다({@code web/controller/def} → {@code def}). 다른 묶음과
   * 이름이 겹치면 {@code 위/아래}.
   */
  private static Map<String, String[]> refine(
      Map<String, Map<String, List<String>>> under, Map<String, String[]> first) {
    Map<String, String[]> out = new TreeMap<>();
    TreeSet<String> taken = new TreeSet<>();
    first.values().forEach(nd -> taken.add(nd[0]));
    Map<String, Map<String, List<String>>> bySubfolderless = new TreeMap<>();
    for (Map.Entry<String, Map<String, List<String>>> g : under.entrySet()) {
      Map<String, List<String>> files = g.getValue();
      if (files.size() < 2) {
        continue;
      }
      List<String> sub = base(files.values());
      Map<String, String[]> named = new TreeMap<>();
      for (Map.Entry<String, List<String>> e : files.entrySet()) {
        named.put(e.getKey(), name(e.getValue(), sub, ""));
      }
      if (named.values().stream().map(nd -> nd[0]).distinct().count() < 2) {
        bySubfolderless.put(g.getKey(), files);
        continue;
      }
      String parentDir = first.get(files.keySet().iterator().next())[1];
      for (Map.Entry<String, String[]> e : named.entrySet()) {
        String n = e.getValue()[0];
        String d = e.getValue()[1].isEmpty() ? parentDir : parentDir + "/" + e.getValue()[1];
        if (taken.contains(n) && !n.equals(g.getKey())) {
          n = g.getKey() + "/" + n;
        }
        out.put(e.getKey(), new String[] {n, d});
      }
    }
    if (out.isEmpty()) {
      splitByClass(bySubfolderless, first, taken, out);
    }
    return out;
  }

  /** 하위 폴더로 갈린 묶음이 하나도 없을 때(D-105) 묶음 파일 {@link #CLASS_SPLIT}개 이상이 모두 그 아래 한 폴더면 클래스로 가른다. */
  private static void splitByClass(
      Map<String, Map<String, List<String>>> groups,
      Map<String, String[]> first,
      TreeSet<String> taken,
      Map<String, String[]> out) {
    // 하위 폴더로 갈린 묶음이 하나도 없고(D-105) 묶음 파일이 모두 그 아래 한 폴더(admin/controller 에 컨트롤러 8개)면 클래스로 가른다 —
    // 시스템 전체가 한 폴더일 때와 같은 규칙. 다른 묶음이 하위 폴더로 갈렸으면(예: web/def·set) 한 폴더 묶음(api)은 그대로 둔다.
    for (Map.Entry<String, Map<String, List<String>>> g : groups.entrySet()) {
      Map<String, List<String>> files = g.getValue();
      List<String> sub = files.values().iterator().next();
      if (files.size() < CLASS_SPLIT
          || sub.isEmpty()
          || files.values().stream().distinct().count() != 1
          || !g.getKey().equals(first.get(files.keySet().iterator().next())[0])) {
        continue;
      }
      String dir = first.get(files.keySet().iterator().next())[1] + "/" + String.join("/", sub);
      for (String f : files.keySet()) {
        String n = stem(f);
        out.put(f, new String[] {taken.contains(n) ? g.getKey() + "/" + n : n, dir});
      }
    }
  }

  /** 경로의 묶음 이름과 대표 폴더. {@code module} 이 비지 않으면 앞에 붙인다. */
  private static String[] name(List<String> p, List<String> base, String module) {
    int at = diverge(p, base);
    String name;
    String dir;
    if (at < p.size()) {
      name = p.get(at);
      dir = String.join("/", p.subList(0, at + 1));
    } else {
      name = p.isEmpty() ? "(최상위)" : p.get(p.size() - 1);
      dir = String.join("/", p);
    }
    return module.isEmpty()
        ? new String[] {name, dir}
        : new String[] {module + "/" + name, module + "/" + dir};
  }

  /** 거래 위치({@code 파일:줄})의 업무 묶음. */
  String of(String location) {
    String f = MriChapters.fileOf(location);
    return f.isEmpty() ? NO_FILE : byFile.getOrDefault(f, NO_FILE);
  }

  /** 묶음의 대표 폴더(표의 "위치" 칸). */
  String where(String group) {
    return where.getOrDefault(group, "");
  }

  private static String module(String f, List<String> roots) {
    for (String r : roots) {
      if (r.equals(".")) {
        return "";
      }
      if (f.startsWith(r + "/")) {
        return r;
      }
    }
    return "";
  }

  /** 소스 뿌리까지 떼고 파일 이름을 뺀 폴더 조각. */
  static String[] dirs(String rel) {
    String f = rel.replace('\\', '/');
    int cut = 0;
    for (String r : ROOTS) {
      int i = f.indexOf(r);
      if (i >= 0 && (i == 0 || f.charAt(i - 1) == '/')) {
        cut = Math.max(cut, i + r.length());
      }
    }
    f = f.substring(cut);
    int slash = f.lastIndexOf('/');
    return slash < 0 ? new String[0] : f.substring(0, slash).split("/");
  }

  /** 거래의 {@link #DESCEND} 이상이 한 폴더로 모이고 그 아래 폴더가 더 있는 동안 내려간 공통 접두어. */
  private static List<String> base(java.util.Collection<List<String>> paths) {
    List<String> base = new ArrayList<>();
    while (true) {
      int d = base.size();
      List<List<String>> cur = paths.stream().filter(p -> startsWith(p, base)).toList();
      Map<String, Integer> next = new TreeMap<>();
      for (List<String> p : cur) {
        if (p.size() > d) {
          next.merge(p.get(d), 1, Integer::sum);
        }
      }
      String best = null;
      int n = 0;
      for (Map.Entry<String, Integer> e : next.entrySet()) {
        if (e.getValue() > n) {
          best = e.getKey();
          n = e.getValue();
        }
      }
      if (best == null || n < DESCEND * cur.size()) {
        return base;
      }
      String b = best;
      boolean deeper = cur.stream().anyMatch(p -> p.size() > d + 1 && p.get(d).equals(b));
      if (!deeper) {
        return base;
      }
      base.add(best);
    }
  }

  private static boolean startsWith(List<String> p, List<String> base) {
    return p.size() >= base.size() && p.subList(0, base.size()).equals(base);
  }

  /** 경로가 공통 접두어 밑이면 접두어 길이, 아니면 처음 갈라지는 자리. */
  private static int diverge(List<String> p, List<String> base) {
    int i = 0;
    while (i < base.size() && i < p.size() && p.get(i).equals(base.get(i))) {
      i++;
    }
    return i;
  }

  private static String stem(String file) {
    String name = file.substring(file.lastIndexOf('/') + 1);
    int dot = name.lastIndexOf('.');
    return dot > 0 ? name.substring(0, dot) : name;
  }

  /** 거래 수 많은 순 → 이름 순으로 센 묶음. */
  static <T> Map<String, List<T>> collect(
      List<T> items, java.util.function.Function<T, String> group) {
    Map<String, List<T>> m = new TreeMap<>();
    for (T t : items) {
      m.computeIfAbsent(group.apply(t), k -> new ArrayList<>()).add(t);
    }
    Map<String, List<T>> out = new LinkedHashMap<>();
    m.entrySet().stream()
        .sorted(
            Comparator.<Map.Entry<String, List<T>>>comparingInt(e -> -e.getValue().size())
                .thenComparing(Map.Entry::getKey))
        .forEach(e -> out.put(e.getKey(), e.getValue()));
    return out;
  }
}
