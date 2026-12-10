package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 이미 모은 프로젝트에 거래를 더한다(D-045, {@code sysmri assemble --into}). 처음부터 다시 모으지 않는다 — 사람이 더한 파일·옮겨 붙인
 * 어댑터(D-044)· 손댄 pom 은 그대로 두고, 거래 파일·공통 포트·상태·README 만 쓴다.
 *
 * <p>이미 모은 거래의 파일은 상태 파일의 거래 패키지로 다시 읽는다(코드 {@code src/main/java/<패키지>/}, 테스트 {@code
 * src/test/java/<패키지>/}, 기대값 {@code src/test/resources/sysmri/<거래>/}). 더한 거래가 이미 합친 원본 포트를 쓰면 그 공통
 * 인터페이스를 쓰게 고치고, 아직 안 합친 포트를 이미 모은 거래와 같이 쓰면 둘 다 공통 패키지로 옮긴다 — 그 포트에 어댑터가 이미 붙어 있으면 어댑터가 옛 인터페이스를
 * 가리키게 되므로 거절한다.
 */
public final class ProjectExtension {

  private static final Pattern DESCRIPTION = Pattern.compile("(?s)<description>.*?</description>");

  private ProjectExtension() {}

  /**
   * 더한 결과.
   *
   * @param result 모은 프로젝트 전체 모양(거래·공통 포트 등)
   * @param added 이번에 더한 거래
   * @param written 새로 쓰거나 바꾼 파일(프로젝트 기준)
   * @param deleted 지운 파일(공통 패키지로 옮긴 거래 포트)
   */
  public record Extension(
      ProjectAssembly.Result result,
      List<String> added,
      List<String> written,
      List<String> deleted) {

    public Extension {
      added = List.copyOf(added);
      written = List.copyOf(written);
      deleted = List.copyOf(deleted);
    }
  }

  /**
   * @param project {@code sysmri assemble} 로 만든 프로젝트
   * @param from 더할 거래마다 {@code sysmri modernize --out} 폴더 또는 그 {@code attempt-n/generated}
   */
  public static Extension extend(Path project, List<Path> from) throws IOException {
    return extend(project, from, false);
  }

  /**
   * @param replace 이미 모은 같은 거래(거래코드)를 갈아 끼운다(D-051) — 옛 거래 파일은 지우고 새 것을 그 자리에. 거래 패키지의 포트에 붙은 어댑터는
   *     새 거래에도 같은 인터페이스가 있어야 한다
   */
  public static Extension extend(Path project, List<Path> from, boolean replace)
      throws IOException {
    ProjectState st = state(project);
    if (from.isEmpty()) {
      throw new IllegalArgumentException("더할 거래가 없다");
    }
    Map<String, String> disk = read(project);
    List<String> loaded = new ArrayList<>();
    List<SharedPorts.Module> added = new ArrayList<>();
    for (Path f : from) {
      added.add(ProjectAssembly.load(f, loaded));
    }
    Map<String, SharedPorts.Module> byTx = new LinkedHashMap<>();
    added.forEach(m -> byTx.put(m.manifest().tx(), m));
    List<String> swapped =
        st.modules().stream().map(ProjectManifest::tx).filter(byTx::containsKey).toList();
    if (!replace && !swapped.isEmpty()) {
      throw new IllegalArgumentException("이미 모은 거래다: " + swapped + " — 갈아 끼우려면 --replace (D-051)");
    }
    if (replace && swapped.isEmpty()) {
      throw new IllegalArgumentException("갈아 끼울 거래가 프로젝트에 없다: " + byTx.keySet());
    }
    Set<String> before = new TreeSet<>();
    List<SharedPorts.Module> all = new ArrayList<>();
    String kitPkg = kitPackage(st);
    Map<String, String> kitOnDisk = SharedKit.existing(disk, kitPkg);
    collect(st, disk, byTx, kitOnDisk, all, before);
    all.addAll(byTx.values());
    keepAdapters(st, swapped, all);
    List<String> dropped = new ArrayList<>(st.dropped());
    dropped.removeIf(d -> swapped.stream().anyMatch(t -> d.startsWith(t + ": ")));
    dropped.addAll(loaded);
    ProjectAssembly.check(all, st.base());
    String commonPkg = st.commonPackage();
    SharedTypes.Result types =
        SharedTypes.merge(
            all, commonPkg, existingCommons(st, swapped, disk), outside(disk, before));
    String portsPkg = st.portsPackage();
    Map<String, String> sharedSrc = new LinkedHashMap<>();
    st.shared().forEach((t, fqcn) -> sharedSrc.put(t, disk.get(javaPath(fqcn))));
    SharedPorts.Result ports = SharedPorts.merge(all, portsPkg, sharedSrc);
    refuseMovingAdapted(st, ports);
    Map<String, String> shared =
        ProjectAssembly.sharedFiles(all, ports, portsPkg, types, commonPkg);
    SharedKit.Result kit = SharedKit.share(all, kitPkg, kitOnDisk);
    shared.putAll(kit.files());
    Map<String, String> files = ProjectAssembly.combine(all, shared);
    ProjectState.Commons commons = unusedCommons(st, types, before);
    HttpRoutes.check(all);
    noClash(files, disk, before);
    Map<String, String> sharedAll = new LinkedHashMap<>(st.shared());
    sharedAll.putAll(ProjectAssembly.sharedMap(ports));
    ProjectState next =
        st.withModules(
            all.stream().map(SharedPorts.Module::manifest).toList(),
            sharedAll,
            separate(st, ports),
            dropped,
            commons);
    java.util.Set<String> paths = new TreeSet<>(disk.keySet());
    paths.addAll(files.keySet());
    if (kit.files().isEmpty()) {
      paths.removeAll(kitOnDisk.keySet());
    }
    // 호환 입구는 없을 때만 넣는다(손댔을 수 있다)
    LegacyCompat.sources(st.base(), paths)
        .forEach(
            (k, v) -> {
              if (!disk.containsKey(k)) {
                files.put(k, v);
              }
            });
    files.put("README.md", AssemblyReadme.text(next, paths));
    files.putAll(next.files());
    regenerated(files, disk, st, ProjectAssembly.txs(all));
    return write(project, files, disk, before, next, new Added(added, kit));
  }

  /** 이미 모은 거래를 디스크에서 읽고(갈아 끼울 것은 새 것으로) 거래 파일 경로를 {@code before} 에 모은다. */
  private static void collect(
      ProjectState st,
      Map<String, String> disk,
      Map<String, SharedPorts.Module> byTx,
      Map<String, String> kitOnDisk,
      List<SharedPorts.Module> all,
      Set<String> before) {
    String kitPkg = kitPackage(st);
    for (ProjectManifest mf : st.modules()) {
      Map<String, String> own = owned(disk, mf);
      before.addAll(own.keySet());
      SharedPorts.Module now = byTx.remove(mf.tx());
      if (now == null) {
        now = new SharedPorts.Module(mf, own);
        // 공통 테스트 지원 파일을 쓰던 거래는 처음 모양으로 되돌려 다시 줄인다(D-064)
        SharedKit.inflate(now, kitPkg, kitOnDisk);
      }
      all.add(now);
    }
    // 공통 지원 파일은 다시 쓰지 않으면(쓰는 거래가 없어지면) 지운다
    before.addAll(kitOnDisk.keySet());
  }

  /** 거래를 뺀 뒤 공통 테스트 지원 파일을 쓰는 거래. 없으면 지원 파일을 지울 파일에 넣는다(D-064). */
  private static SharedKit.Result keptKit(
      ProjectState st,
      Map<String, String> disk,
      List<ProjectManifest> keep,
      Set<String> before,
      Set<String> paths) {
    String kitPkg = kitPackage(st);
    List<String> users =
        keep.stream()
            .filter(mf -> SharedKit.uses(owned(disk, mf), mf, kitPkg))
            .map(ProjectManifest::tx)
            .toList();
    if (users.isEmpty()) {
      Map<String, String> kitOnDisk = SharedKit.existing(disk, kitPkg);
      before.addAll(kitOnDisk.keySet());
      paths.removeAll(kitOnDisk.keySet());
    }
    return new SharedKit.Result(users, Map.of(), Map.of());
  }

  /** 더한 거래와 테스트 지원 파일 결과(쓰기 결과에 싣는다). */
  private record Added(List<SharedPorts.Module> modules, SharedKit.Result kit) {}

  private static String kitPackage(ProjectState st) {
    return st.base() + "." + SharedKit.PACKAGE;
  }

  private static ProjectState state(Path project) throws IOException {
    return ProjectState.read(project)
        .orElseThrow(
            () ->
                new IllegalArgumentException(
                    "sysmri assemble 로 모은 프로젝트가 아니다(" + ProjectState.FILE + " 없음): " + project));
  }

  /** 갈아 끼우는 거래 패키지의 포트에 어댑터가 붙어 있으면, 새 거래에도 그 인터페이스 파일이 있어야 한다(어댑터가 그것을 구현한다). */
  private static void keepAdapters(
      ProjectState st, List<String> swapped, List<SharedPorts.Module> all) {
    for (Map.Entry<String, ProjectState.Adapter> a : st.adapters().entrySet()) {
      if (st.shared().containsKey(a.getKey())) {
        continue;
      }
      String iface = st.iface(a.getKey()).orElse(null);
      for (SharedPorts.Module m : all) {
        if (iface != null
            && swapped.contains(m.manifest().tx())
            && iface.startsWith(m.manifest().pkg() + ".")
            && !m.files().containsKey(javaPath(iface))) {
          throw new IllegalArgumentException(
              "어댑터 "
                  + a.getValue().fqcn()
                  + " 가 구현하는 "
                  + iface
                  + " 가 갈아 끼울 "
                  + m.manifest().tx()
                  + " 에 없다 — 같은 패키지·이름의 포트로 다시 만들거나 어댑터를 먼저 지운다");
        }
      }
    }
  }

  /**
   * 모은 프로젝트에서 거래를 뺀다(D-051, {@code sysmri assemble --into --drop}). 그 거래 파일(코드·테스트·기대값·호환 정보)과 상태를
   * 지우고, 아무 거래도 안 쓰게 된 공통 포트 인터페이스·필요 없어진 호환 입구(손대지 않았을 때)를 지운다. 남는 거래가 쓰지 않는 포트에 어댑터가 붙어 있으면 거절 —
   * 어댑터는 사람이 검증해 붙인 코드라 말없이 지우지 않는다.
   *
   * @param txs 뺄 거래코드
   */
  public static Extension drop(Path project, List<String> txs) throws IOException {
    ProjectState st = state(project);
    Set<String> gone = new TreeSet<>(txs);
    Set<String> have = new TreeSet<>(st.modules().stream().map(ProjectManifest::tx).toList());
    if (gone.isEmpty() || !have.containsAll(gone)) {
      Set<String> unknown = new TreeSet<>(gone);
      unknown.removeAll(have);
      throw new IllegalArgumentException("뺄 거래가 프로젝트에 없다: " + unknown + " (모은 거래 " + have + ")");
    }
    if (gone.containsAll(have)) {
      throw new IllegalArgumentException("거래를 모두 뺄 수는 없다 — 프로젝트 폴더를 지운다");
    }
    Map<String, String> disk = read(project);
    List<ProjectManifest> keep = st.modules().stream().filter(m -> !gone.contains(m.tx())).toList();
    Set<String> before = new TreeSet<>();
    for (ProjectManifest mf : st.modules()) {
      if (gone.contains(mf.tx())) {
        before.addAll(owned(disk, mf).keySet());
        before.add(ProjectState.moduleFile(mf.tx()));
      }
    }
    for (Map.Entry<String, ProjectState.Adapter> a : st.adapters().entrySet()) {
      if (keep.stream().noneMatch(m -> uses(m, a.getKey()))) {
        throw new IllegalArgumentException(
            "어댑터 "
                + a.getValue().fqcn()
                + " 가 빼는 거래만 쓰는 포트 "
                + a.getKey()
                + " 를 구현한다 — 어댑터(와 sysmri/project.properties 의 adapter 줄)를 먼저 지운다");
      }
    }
    Map<String, String> shared = new LinkedHashMap<>();
    st.shared()
        .forEach(
            (t, fqcn) -> {
              if (keep.stream().anyMatch(m -> uses(m, t))) {
                shared.put(t, fqcn);
              } else {
                before.add(javaPath(fqcn));
              }
            });
    Map<String, String> separate = new LinkedHashMap<>(st.separate());
    separate.keySet().removeIf(t -> keep.stream().filter(m -> uses(m, t)).count() < 2);
    List<String> dropped = new ArrayList<>(st.dropped());
    dropped.removeIf(d -> gone.stream().anyMatch(t -> d.startsWith(t + ": ")));
    ProjectState next =
        st.withModules(keep, shared, separate, dropped, keptCommons(st, keep, gone, disk, before));
    Set<String> paths = new TreeSet<>(disk.keySet());
    paths.removeAll(before);
    Map<String, String> needed = LegacyCompat.sources(st.base(), paths);
    for (String simple : LegacyCompat.CLASSES) {
      String path = LegacyCompat.classPath(st.base(), simple);
      if (!needed.containsKey(path)
          && LegacyCompat.source(st.base(), simple).equals(disk.get(path))) {
        before.add(path);
        paths.remove(path);
      }
    }
    SharedKit.Result kit = keptKit(st, disk, keep, before, paths);
    Map<String, String> files = new LinkedHashMap<>();
    files.put("README.md", AssemblyReadme.text(next, paths));
    files.putAll(next.files());
    regenerated(files, disk, st, keep.stream().map(ProjectManifest::tx).toList());
    return write(project, files, disk, before, next, new Added(List.of(), kit));
  }

  /** 더한 뒤의 공통 타입. 아무 거래도 안 쓰게 된 것(갈아 끼운 거래만 쓰던 것)은 지울 파일에 넣는다. */
  private static ProjectState.Commons unusedCommons(
      ProjectState st, SharedTypes.Result types, Set<String> before) {
    ProjectState.Commons commons = ProjectState.Commons.of(types);
    st.commons().types().keySet().stream()
        .filter(f -> !commons.types().containsKey(f))
        .forEach(f -> before.add(javaPath(f)));
    return commons;
  }

  /** 이미 있는 공통 타입(D-061): 쓰는 거래(갈아 끼울 거래는 빼고 — 새 것이 같은 모양이면 다시 붙는다)·디스크 원문. */
  private static Map<String, SharedTypes.Existing> existingCommons(
      ProjectState st, List<String> swapped, Map<String, String> disk) {
    Map<String, SharedTypes.Existing> out = new LinkedHashMap<>();
    st.commons()
        .types()
        .forEach(
            (fqcn, users) -> {
              String src = disk.get(javaPath(fqcn));
              if (src == null) {
                throw new IllegalArgumentException("상태에 있는 공통 타입 파일이 없다: " + javaPath(fqcn));
              }
              List<String> u = users.stream().filter(t -> !swapped.contains(t)).toList();
              out.put(fqcn, new SharedTypes.Existing(u, src));
            });
    return out;
  }

  /** 거래 밖 Java 파일 원문(어댑터·사람이 둔 것) — 거래 타입을 FQCN 으로 쓰면 그 타입은 공통으로 옮기지 않는다. */
  private static List<String> outside(Map<String, String> disk, Set<String> owned) {
    List<String> out = new ArrayList<>();
    disk.forEach(
        (k, v) -> {
          if (k.endsWith(".java") && !owned.contains(k)) {
            out.add(v);
          }
        });
    return out;
  }

  /** 거래를 뺀 뒤의 공통 타입: 쓰는 거래가 없어지면 파일을 지우고, 합치지 않은 까닭은 남는 거래 둘 이상이 그 이름을 가질 때만 남긴다. */
  private static ProjectState.Commons keptCommons(
      ProjectState st,
      List<ProjectManifest> keep,
      Set<String> gone,
      Map<String, String> disk,
      Set<String> before) {
    Map<String, List<String>> types = new LinkedHashMap<>();
    st.commons()
        .types()
        .forEach(
            (fqcn, users) -> {
              List<String> u = users.stream().filter(t -> !gone.contains(t)).toList();
              if (u.isEmpty()) {
                before.add(javaPath(fqcn));
              } else {
                types.put(fqcn, u);
              }
            });
    Map<String, String> separate = new LinkedHashMap<>();
    st.commons()
        .separate()
        .forEach(
            (name, why) -> {
              long have =
                  keep.stream()
                      .filter(m -> disk.containsKey(javaPath(m.pkg() + "." + name)))
                      .count();
              if (have >= 2) {
                separate.put(name, why);
              }
            });
    return new ProjectState.Commons(types, separate);
  }

  private static boolean uses(ProjectManifest m, String type) {
    return m.ports().stream().anyMatch(p -> p.type().equals(type));
  }

  private static Extension write(
      Path project,
      Map<String, String> files,
      Map<String, String> disk,
      Set<String> before,
      ProjectState next,
      Added added)
      throws IOException {
    List<String> written = new ArrayList<>();
    for (Map.Entry<String, String> e : files.entrySet()) {
      if (!e.getValue().equals(disk.get(e.getKey()))) {
        Path p = project.resolve(e.getKey());
        Files.createDirectories(p.getParent());
        Files.writeString(p, e.getValue(), StandardCharsets.UTF_8);
        written.add(e.getKey());
      }
    }
    List<String> deleted = new ArrayList<>();
    for (String old : before) {
      if (!files.containsKey(old)) {
        Files.deleteIfExists(project.resolve(old));
        deleted.add(old);
      }
    }
    List<String> txs = next.modules().stream().map(ProjectManifest::tx).toList();
    ProjectAssembly.Result r =
        new ProjectAssembly.Result(
            project,
            next.base(),
            next.boot(),
            txs,
            next.shared().entrySet().stream().map(e -> e.getKey() + " → " + e.getValue()).toList(),
            next.separate(),
            next.dropped(),
            written.size(),
            ProjectAssembly.Result.commonLines(next.commons()),
            next.commons().separate(),
            added.kit().users(),
            added.kit().separate());
    return new Extension(
        r, added.modules().stream().map(m -> m.manifest().tx()).toList(), written, deleted);
  }

  /** 새로 합친 포트(이미 모은 거래의 것을 옮긴다)에 어댑터가 붙어 있으면 거절 — 어댑터가 옛 인터페이스를 구현한다. */
  private static void refuseMovingAdapted(ProjectState st, SharedPorts.Result ports) {
    for (SharedPorts.Shared s : ports.shared()) {
      ProjectState.Adapter a = st.adapters().get(s.type());
      if (a != null && !st.shared().containsKey(s.type())) {
        throw new IllegalArgumentException(
            "어댑터 "
                + a.fqcn()
                + " 가 붙은 포트 "
                + s.type()
                + " 를 공통 패키지로 옮기게 된다 — 어댑터를 지우고(sysmri/project.properties 의 adapter 줄도) 더한 뒤 다시 adapt 한다");
      }
    }
  }

  private static Map<String, String> separate(ProjectState st, SharedPorts.Result ports) {
    Map<String, String> m = new LinkedHashMap<>(st.separate());
    m.keySet().removeIf(t -> ports.shared().stream().anyMatch(s -> s.type().equals(t)));
    m.putAll(ports.separate());
    return m;
  }

  /** 더한 거래 파일이 거래 밖 파일(사람이 둔 것·공통 포트·어댑터)과 같은 경로에 다른 원문이면 거절. */
  private static void noClash(
      Map<String, String> files, Map<String, String> disk, Set<String> owned) {
    List<String> clash = new ArrayList<>();
    for (Map.Entry<String, String> e : files.entrySet()) {
      String now = disk.get(e.getKey());
      if (now != null && !owned.contains(e.getKey()) && !now.equals(e.getValue())) {
        clash.add(e.getKey());
      }
    }
    if (!clash.isEmpty()) {
      throw new IllegalArgumentException("더할 거래 파일이 프로젝트에 이미 있는 다른 파일과 겹친다: " + clash);
    }
  }

  /** 이미 모은 거래 하나의 파일: 거래 패키지의 코드·테스트, 거래 기대값. */
  private static Map<String, String> owned(Map<String, String> disk, ProjectManifest mf) {
    String dir = mf.pkg().replace('.', '/') + "/";
    String key = mf.tx().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    Map<String, String> out = new TreeMap<>();
    disk.forEach(
        (k, v) -> {
          if (k.startsWith("src/main/java/" + dir)
              || k.startsWith("src/test/java/" + dir)
              || k.startsWith("src/test/resources/sysmri/" + key + "/")
              || k.equals(LegacyCompat.DIR + mf.tx() + ".json")
              || k.equals(LegacyCompat.MCI_DIR + mf.tx() + ".json")) {
            out.put(k, v);
          }
        });
    return out;
  }

  private static Map<String, String> read(Path project) throws IOException {
    Map<String, String> out = new TreeMap<>();
    try (Stream<Path> s = Files.walk(project)) {
      for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
        String rel = project.relativize(p).toString().replace('\\', '/');
        if (rel.startsWith("target/") || rel.startsWith(".")) {
          continue;
        }
        try {
          out.put(rel, Files.readString(p, StandardCharsets.UTF_8));
        } catch (java.nio.charset.CharacterCodingException e) {
          // 글자 파일이 아닌 것(이미지 등)은 거래 파일일 수 없다 — 건너뛴다
        }
      }
    }
    return out;
  }

  static String javaPath(String fqcn) {
    return "src/main/java/" + fqcn.replace('.', '/') + ".java";
  }

  /** pom·실행 클래스: 처음 모을 때 쓴 그대로면 거래 목록을 새로 해 다시 쓰고, 사람이 고쳤으면 pom 설명만 바꾸고 실행 클래스는 둔다. */
  private static void regenerated(
      Map<String, String> files, Map<String, String> disk, ProjectState st, List<String> txs) {
    List<String> old = st.modules().stream().map(ProjectManifest::tx).toList();
    String pom = disk.get("pom.xml");
    if (pom != null) {
      files.put(
          "pom.xml",
          pom.equals(ProjectAssembly.pom(st.base(), st.artifact(), st.boot(), old))
              ? ProjectAssembly.pom(st.base(), st.artifact(), st.boot(), txs)
              : description(pom, txs));
    }
    String app = ProjectAssembly.appPath(st.base(), st.artifact());
    if (ProjectAssembly.application(st.base(), st.artifact(), old).equals(disk.get(app))) {
      files.put(app, ProjectAssembly.application(st.base(), st.artifact(), txs));
    }
    // 외부 WAS 진입(D-056) — 그 전에 모은 프로젝트에도 없으면 더한다
    String appFqcn = st.base() + "." + ProjectAssembly.className(st.artifact()) + "Application";
    String init = ProjectBuild.servletInitPath(appFqcn);
    if (!disk.containsKey(init)) {
      files.put(init, ProjectBuild.servletInitializer(appFqcn));
    }
  }

  private static String description(String pom, List<String> txs) {
    return DESCRIPTION
        .matcher(pom)
        .replaceFirst(
            Matcher.quoteReplacement(
                "<description>현대화 거래 " + String.join(", ", txs) + " (SYS-MRI 현대화)</description>"));
  }
}
