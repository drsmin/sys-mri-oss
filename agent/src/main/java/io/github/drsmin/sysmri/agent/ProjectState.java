package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;

/**
 * 모은 프로젝트의 상태(D-045): 어떤 거래를 어떤 패키지로 모았고, 어떤 원본 포트를 공통 인터페이스로 합쳤고, 어떤 포트에 운영 어댑터를 옮겨 붙였나(D-044).
 * 프로젝트 최상위 {@code sysmri/} 에 둔다 — 거래를 더하거나({@code assemble --into}) 어댑터를 옮길 때({@code adapt}) 읽고 고쳐
 * 쓴다.
 *
 * @param artifact Maven artifactId
 * @param base 실행 클래스 패키지(공통 상위)
 * @param boot Spring Boot 버전
 * @param modules 모은 거래(모은 순서)
 * @param shared 공통 인터페이스로 합친 원본 포트 FQCN → 새 FQCN
 * @param separate 여러 거래가 쓰지만 합치지 못한 원본 포트 → 까닭
 * @param dropped 거래 폴더에서 빼고 하나로 다시 쓴 실행 클래스(거래: 경로)
 * @param adapters 운영 어댑터를 옮겨 붙인 원본 포트 FQCN → 어댑터
 * @param commons 거래끼리 합친 공통 타입(DAO·VO, D-061)
 */
record ProjectState(
    String artifact,
    String base,
    String boot,
    List<ProjectManifest> modules,
    Map<String, String> shared,
    Map<String, String> separate,
    List<String> dropped,
    Map<String, Adapter> adapters,
    Commons commons) {

  /** 상태 폴더(프로젝트 기준). Maven 소스 폴더가 아니라 빌드에 들지 않는다. */
  static final String DIR = "sysmri";

  /** 프로젝트 정보 파일(프로젝트 기준). */
  static final String FILE = DIR + "/project.properties";

  /**
   * 옮겨 붙인 운영 어댑터 하나.
   *
   * @param fqcn 어댑터 클래스
   * @param legacy 옮긴 원본 구현 FQCN
   * @param test 어댑터 특성 테스트 FQCN
   * @param cases 원본 구현과 견준 케이스 수
   */
  record Adapter(String fqcn, String legacy, String test, int cases) {}

  /**
   * 거래끼리 합친 공통 타입(D-061).
   *
   * @param types 공통 타입 FQCN → 쓰는 거래
   * @param separate 여러 거래에 같은 이름으로 있지만 합치지 않은 타입(거래 패키지 기준 이름) → 까닭
   */
  record Commons(Map<String, List<String>> types, Map<String, String> separate) {

    static final Commons NONE = new Commons(Map.of(), Map.of());

    Commons {
      Map<String, List<String>> t = new LinkedHashMap<>();
      types.forEach((k, v) -> t.put(k, List.copyOf(v)));
      types = java.util.Collections.unmodifiableMap(t);
      separate = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(separate));
    }

    static Commons of(SharedTypes.Result r) {
      Map<String, List<String>> t = new LinkedHashMap<>();
      r.common().forEach(c -> t.put(c.fqcn(), c.txs()));
      return new Commons(t, r.separate());
    }
  }

  ProjectState {
    modules = List.copyOf(modules);
    shared = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(shared));
    separate = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(separate));
    dropped = List.copyOf(dropped);
    adapters = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(adapters));
    commons = commons == null ? Commons.NONE : commons;
  }

  /** 공통 타입 패키지(D-061). */
  String commonPackage() {
    return base + "." + ProjectAssembly.COMMON_PACKAGE;
  }

  /** 포트 패키지(공통 인터페이스). */
  String portsPackage() {
    return base + "." + ProjectAssembly.PORT_PACKAGE;
  }

  /** 어댑터 패키지 — 거래 패키지 밖이라 거래별 특성 테스트 스캔에 안 걸리고(기록용 포트를 그대로 쓴다) 실행 클래스 스캔에는 걸린다. */
  String adapterPackage() {
    return base + "." + PortAdapters.ADAPTER_PACKAGE;
  }

  /** 원본 포트를 쓰는 거래(모은 순서). */
  List<ProjectManifest> users(String type) {
    return modules.stream()
        .filter(m -> m.ports().stream().anyMatch(p -> p.type().equals(type)))
        .toList();
  }

  /** 원본 포트의 새 인터페이스 FQCN: 합쳤으면 공통 패키지, 아니면 쓰는 거래 하나의 패키지. 여러 거래가 따로 가지면 빈 값. */
  Optional<String> iface(String type) {
    if (shared.containsKey(type)) {
      return Optional.of(shared.get(type));
    }
    List<ProjectManifest> users = users(type);
    if (users.size() != 1) {
      return Optional.empty();
    }
    return Optional.of(users.get(0).pkg() + "." + type.substring(type.lastIndexOf('.') + 1));
  }

  ProjectState withModules(
      List<ProjectManifest> all,
      Map<String, String> shared,
      Map<String, String> separate,
      List<String> dropped,
      Commons commons) {
    return new ProjectState(
        artifact, base, boot, all, shared, separate, dropped, adapters, commons);
  }

  ProjectState withAdapter(String type, Adapter a) {
    Map<String, Adapter> m = new LinkedHashMap<>(adapters);
    m.put(type, a);
    return new ProjectState(artifact, base, boot, modules, shared, separate, dropped, m, commons);
  }

  /** 상태 파일 원문(경로 → 원문): 프로젝트 정보 하나 + 거래 정보 파일 하나씩. */
  Map<String, String> files() {
    Map<String, String> out = new LinkedHashMap<>();
    TreeMap<String, String> p = new TreeMap<>();
    p.put("artifact", artifact);
    p.put("package", base);
    p.put("boot", boot);
    p.put("modules", String.join(",", modules.stream().map(ProjectManifest::tx).toList()));
    shared.forEach((k, v) -> p.put("shared." + k, v));
    commons.types().forEach((k, v) -> p.put("common." + k, String.join(",", v)));
    commons.separate().forEach((k, v) -> p.put("commonSeparate." + k, v));
    separate.forEach((k, v) -> p.put("separate." + k, v));
    for (int i = 0; i < dropped.size(); i++) {
      p.put("dropped." + String.format("%03d", i + 1), dropped.get(i));
    }
    adapters.forEach(
        (k, a) -> {
          p.put("adapter." + k, a.fqcn());
          p.put("adapter." + k + ".legacy", a.legacy());
          p.put("adapter." + k + ".test", a.test());
          p.put("adapter." + k + ".cases", String.valueOf(a.cases()));
        });
    StringBuilder sb =
        new StringBuilder(
            "# SYS-MRI 가 모은 프로젝트의 상태(D-045). sysmri assemble --into · sysmri adapt 가 읽고 고쳐 쓴다 — 손으로 고치지 않는다.\n");
    p.forEach(
        (k, v) ->
            sb.append(ProjectManifest.escape(k, true))
                .append('=')
                .append(ProjectManifest.escape(v, false))
                .append('\n'));
    out.put(FILE, sb.toString());
    for (ProjectManifest m : modules) {
      out.put(moduleFile(m.tx()), m.text());
    }
    return out;
  }

  static String moduleFile(String tx) {
    return DIR + "/modules/" + tx + ".properties";
  }

  void write(Path project) throws IOException {
    for (Map.Entry<String, String> e : files().entrySet()) {
      Path f = project.resolve(e.getKey());
      Files.createDirectories(f.getParent());
      Files.writeString(f, e.getValue(), StandardCharsets.UTF_8);
    }
  }

  /** 모은 프로젝트의 상태. {@code sysmri assemble} 로 만든 프로젝트가 아니면 빈 값. */
  static Optional<ProjectState> read(Path project) throws IOException {
    Path f = project.resolve(FILE);
    if (!Files.isRegularFile(f)) {
      return Optional.empty();
    }
    Properties p = load(Files.readString(f, StandardCharsets.UTF_8));
    List<ProjectManifest> modules = new ArrayList<>();
    for (String tx : p.getProperty("modules", "").split(",")) {
      if (!tx.isBlank()) {
        Path mf = project.resolve(moduleFile(tx));
        if (!Files.isRegularFile(mf)) {
          throw new IllegalArgumentException("모은 프로젝트의 거래 정보 파일이 없다: " + mf);
        }
        modules.add(ProjectManifest.parse(Files.readString(mf, StandardCharsets.UTF_8)));
      }
    }
    return Optional.of(
        new ProjectState(
            p.getProperty("artifact", ""),
            p.getProperty("package", ""),
            p.getProperty("boot", ""),
            modules,
            prefixed(p, "shared."),
            prefixed(p, "separate."),
            List.copyOf(prefixed(p, "dropped.").values()),
            adapters(p),
            commons(p)));
  }

  private static Properties load(String text) {
    Properties p = new Properties();
    try (Reader r = new StringReader(text)) {
      p.load(r);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return p;
  }

  /** 접두어 키(점 없는 꼬리까지 원본 FQCN) → 값, 키 순서. */
  private static Map<String, String> prefixed(Properties p, String prefix) {
    Map<String, String> out = new TreeMap<>();
    for (String k : p.stringPropertyNames()) {
      if (k.startsWith(prefix)) {
        out.put(k.substring(prefix.length()), p.getProperty(k));
      }
    }
    return out;
  }

  private static Commons commons(Properties p) {
    Map<String, List<String>> types = new TreeMap<>();
    prefixed(p, "common.").forEach((k, v) -> types.put(k, List.of(v.split(","))));
    return new Commons(types, prefixed(p, "commonSeparate."));
  }

  private static Map<String, Adapter> adapters(Properties p) {
    Map<String, Adapter> out = new TreeMap<>();
    for (Map.Entry<String, String> e : prefixed(p, "adapter.").entrySet()) {
      String k = e.getKey();
      if (k.endsWith(".legacy") || k.endsWith(".test") || k.endsWith(".cases")) {
        continue;
      }
      out.put(
          k,
          new Adapter(
              e.getValue(),
              p.getProperty("adapter." + k + ".legacy", ""),
              p.getProperty("adapter." + k + ".test", ""),
              Integer.parseInt(p.getProperty("adapter." + k + ".cases", "0"))));
    }
    return out;
  }
}
