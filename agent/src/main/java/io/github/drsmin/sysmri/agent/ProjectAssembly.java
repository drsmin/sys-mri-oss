package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 차등 검증을 통과한 거래 여럿을 한 Maven 프로젝트로 모은다(D-043). 거래 코드는 각자 base 패키지에 그대로 두고(거래별 특성 테스트도 그대로 돈다), 거래마다
 * 하나씩 있던 것만 하나로 줄인다: 빌드 파일·실행 클래스(공통 상위 패키지, 빈 이름은 FQCN)·운영 datasource 설정, 원본이 같은 외부 연동 포트({@link
 * SharedPorts}), 거래마다 똑같이 생성된 DAO·VO({@link SharedTypes}, D-061), 거래 테스트마다 실린 지원 파일({@link
 * SharedKit}, D-064).
 *
 * <p>모으면 깨지는 것은 쓰기 전에 거절한다: 같은 경로 다른 원문, 같은 HTTP 메서드·경로, Spring Boot 버전이 다른 거래, 한 거래 패키지가 다른 거래 패키지
 * 안에 든 경우(특성 테스트의 패키지 스캔이 남의 빈까지 줍는다).
 */
public final class ProjectAssembly {

  /** 공통 상위 패키지 아래 포트 패키지 이름. */
  static final String PORT_PACKAGE = "port";

  /** 공통 상위 패키지 아래 거래끼리 합친 공통 타입(DAO·VO) 패키지(D-061). */
  static final String COMMON_PACKAGE = "common";

  private static final Set<String> REGENERATED =
      Set.of(
          "pom.xml",
          "README.md",
          ProjectManifest.FILE_NAME,
          ProjectBuild.PROD_CONFIG,
          "build.gradle",
          "build.gradle.kts",
          "settings.gradle",
          "settings.gradle.kts");

  private static final Pattern BOOT_APP = Pattern.compile("(?m)^\\s*@SpringBootApplication\\b");
  private static final Pattern ATTEMPT = Pattern.compile("attempt-(\\d+)");

  private ProjectAssembly() {}

  /**
   * 모은 결과.
   *
   * @param out 프로젝트 폴더
   * @param basePackage 실행 클래스 패키지(모든 거래 패키지의 공통 상위)
   * @param boot Spring Boot 버전
   * @param modules 거래별 정보(받은 순서)
   * @param shared 하나로 합친 포트
   * @param separate 여러 거래가 쓰지만 합치지 못한 포트 → 까닭
   * @param dropped 거래 폴더에서 빼고 하나로 다시 쓴 실행 클래스 등(거래 → 경로)
   * @param files 쓴 파일 수
   * @param common 거래끼리 합친 공통 타입("FQCN ← 거래, …", D-061)
   * @param commonSeparate 같은 이름이지만 합치지 않은 타입 → 까닭
   * @param kit 공통 테스트 지원 파일을 쓰는 거래(D-064, 없으면 빈 목록)
   * @param kitSeparate 테스트 지원 파일을 거래 안에 둔 거래 → 까닭
   */
  public record Result(
      Path out,
      String basePackage,
      String boot,
      List<String> modules,
      List<String> shared,
      Map<String, String> separate,
      List<String> dropped,
      int files,
      List<String> common,
      Map<String, String> commonSeparate,
      List<String> kit,
      Map<String, String> kitSeparate) {

    public Result {
      modules = List.copyOf(modules);
      shared = List.copyOf(shared);
      separate = Map.copyOf(separate);
      dropped = List.copyOf(dropped);
      common = List.copyOf(common);
      commonSeparate = java.util.Collections.unmodifiableMap(new TreeMap<>(commonSeparate));
      kit = List.copyOf(kit);
      kitSeparate = java.util.Collections.unmodifiableMap(new TreeMap<>(kitSeparate));
    }

    /** 공통 테스트 지원 패키지(실행 클래스 패키지 아래). */
    public String kitPackage() {
      return basePackage + "." + SharedKit.PACKAGE;
    }

    /** 상태의 공통 타입을 보이는 줄로. */
    static List<String> commonLines(ProjectState.Commons c) {
      return c.types().entrySet().stream()
          .map(e -> e.getKey() + " ← " + String.join(", ", e.getValue()))
          .toList();
    }
  }

  /**
   * @param from 거래마다 {@code sysmri modernize --out} 폴더(통과한 시도를 찾는다) 또는 그 {@code
   *     attempt-n/generated}
   * @param out 새 프로젝트 폴더(없거나 비어 있어야 한다)
   * @param artifact Maven artifactId(실행 클래스 이름도 여기서)
   * @param basePackage 실행 클래스 패키지. null 이면 거래 패키지들의 공통 상위
   */
  public static Result assemble(List<Path> from, Path out, String artifact, String basePackage)
      throws IOException {
    List<SharedPorts.Module> modules = new ArrayList<>();
    List<String> dropped = new ArrayList<>();
    for (Path f : from) {
      modules.add(load(f, dropped));
    }
    String base = check(modules, basePackage);
    String portsPkg = base + "." + PORT_PACKAGE;
    String boot = modules.get(0).manifest().boot();
    String commonPkg = base + "." + COMMON_PACKAGE;
    // 공통 타입을 먼저 — 포트가 쓰던 거래 VO 가 공통으로 가면 그 포트도 합칠 수 있다
    SharedTypes.Result types = SharedTypes.merge(modules, commonPkg);
    SharedPorts.Result ports = SharedPorts.merge(modules, portsPkg);
    Map<String, String> shared = sharedFiles(modules, ports, portsPkg, types, commonPkg);
    // 테스트 지원 파일은 마지막 — 위 둘이 거래 테스트의 import 를 고친 뒤
    SharedKit.Result kit = SharedKit.share(modules, base + "." + SharedKit.PACKAGE, Map.of());
    shared.putAll(kit.files());
    Map<String, String> files = combine(modules, shared);
    HttpRoutes.check(modules);
    if (Files.isDirectory(out)) {
      try (Stream<Path> s = Files.list(out)) {
        if (s.findAny().isPresent()) {
          throw new IllegalArgumentException("모을 폴더가 비어 있지 않다(덮어쓰지 않는다): " + out);
        }
      }
    }
    files.put(appPath(base, artifact), application(base, artifact, txs(modules)));
    String appFqcn = base + "." + className(artifact) + "Application";
    files.put(ProjectBuild.servletInitPath(appFqcn), ProjectBuild.servletInitializer(appFqcn));
    files.put("pom.xml", pom(base, artifact, boot, txs(modules)));
    files.put(ProjectBuild.PROD_CONFIG, prodConfig(from, modules));
    String ctx = contextXml(from, files.get(ProjectBuild.PROD_CONFIG));
    if (ctx != null) {
      files.put(LegacyJndi.CONTEXT_XML, ctx);
    }
    files.putAll(LegacyCompat.sources(base, List.copyOf(files.keySet())));
    ProjectState st =
        new ProjectState(
            artifact,
            base,
            boot,
            modules.stream().map(SharedPorts.Module::manifest).toList(),
            sharedMap(ports),
            ports.separate(),
            dropped,
            Map.of(),
            ProjectState.Commons.of(types));
    files.put("README.md", AssemblyReadme.text(st, files.keySet()));
    files.putAll(st.files());
    for (Map.Entry<String, String> e : files.entrySet()) {
      Path p = out.resolve(e.getKey());
      Files.createDirectories(p.getParent());
      Files.writeString(p, e.getValue(), StandardCharsets.UTF_8);
    }
    return new Result(
        out,
        base,
        boot,
        txs(modules),
        ports.shared().stream().map(s -> s.type() + " → " + s.fqcn()).toList(),
        ports.separate(),
        dropped,
        files.size(),
        Result.commonLines(st.commons()),
        types.separate(),
        kit.users(),
        kit.separate());
  }

  static Map<String, String> sharedMap(SharedPorts.Result ports) {
    Map<String, String> m = new LinkedHashMap<>();
    ports.shared().forEach(x -> m.put(x.type(), x.fqcn()));
    return m;
  }

  /** 통과한 시도의 생성 폴더(정보 파일이 있는 곳). */
  static Path generated(Path from) throws IOException {
    if (Files.isRegularFile(from.resolve(ProjectManifest.FILE_NAME))) {
      return from;
    }
    Optional<Path> found = Optional.empty();
    if (Files.isDirectory(from)) {
      try (Stream<Path> s = Files.list(from)) {
        found =
            s.filter(p -> ATTEMPT.matcher(p.getFileName().toString()).matches())
                .map(p -> p.resolve("generated"))
                .filter(p -> Files.isRegularFile(p.resolve(ProjectManifest.FILE_NAME)))
                .max(Comparator.comparingInt(ProjectAssembly::attemptNumber));
      }
    }
    return found.orElseThrow(
        () ->
            new IllegalArgumentException(
                "통과한 거래의 생성 폴더가 아니다(" + ProjectManifest.FILE_NAME + " 없음): " + from));
  }

  /**
   * 모은 프로젝트의 운영 datasource 틀: 거래마다 SYS-MRI 가 쓴 것(원본 풀 값을 옮긴 것, D-065)이 모두 같으면 그것, 다르면 기본값과 검토, 하나도
   * 없으면(생성기가 쓴 것뿐) 기본값.
   */
  static String prodConfig(List<Path> from, List<SharedPorts.Module> modules) throws IOException {
    Map<String, List<String>> byText = new LinkedHashMap<>();
    for (int i = 0; i < from.size(); i++) {
      Path f = generated(from.get(i)).resolve(ProjectBuild.PROD_CONFIG);
      if (Files.isRegularFile(f)) {
        String t = Files.readString(f, StandardCharsets.UTF_8);
        if (ProjectBuild.writtenBySysmri(t)) {
          byText.computeIfAbsent(t, k -> new ArrayList<>()).add(modules.get(i).manifest().tx());
        }
      }
    }
    if (byText.size() == 1) {
      return byText.keySet().iterator().next();
    }
    return byText.isEmpty()
        ? ProjectBuild.prodConfig()
        : ProjectBuild.prodConfig(
            LegacyPool.conflict(byText.values().stream().map(v -> String.join("·", v)).toList()));
  }

  /**
   * 모은 프로젝트의 외부 WAS JNDI 자원 틀(D-067): 운영 설정이 JNDI 를 켰고 거래마다 SYS-MRI 가 쓴 context.xml 이 모두 같으면 그것.
   * 다르거나 없으면 null(운영 설정이 다르면 이미 기본값+검토다).
   */
  static String contextXml(List<Path> from, String prod) throws IOException {
    if (!prod.contains("\nspring.datasource.jndi-name=")) {
      return null;
    }
    java.util.Set<String> texts = new java.util.LinkedHashSet<>();
    for (Path p : from) {
      Path f = generated(p).resolve(LegacyJndi.CONTEXT_XML);
      texts.add(Files.isRegularFile(f) ? Files.readString(f, StandardCharsets.UTF_8) : "");
    }
    return texts.size() == 1 && !texts.contains("") ? texts.iterator().next() : null;
  }

  private static int attemptNumber(Path generated) {
    Matcher m = ATTEMPT.matcher(generated.getParent().getFileName().toString());
    return m.matches() ? Integer.parseInt(m.group(1)) : 0;
  }

  static SharedPorts.Module load(Path from, List<String> dropped) throws IOException {
    Path dir = generated(from);
    ProjectManifest mf = ProjectManifest.read(dir).orElseThrow();
    Map<String, String> files = new TreeMap<>();
    try (Stream<Path> s = Files.walk(dir)) {
      for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
        String rel = dir.relativize(p).toString().replace('\\', '/');
        if (REGENERATED.contains(rel) || rel.startsWith("target/")) {
          continue;
        }
        String text = Files.readString(p, StandardCharsets.UTF_8);
        if (singleCompat(rel, text, mf.pkg())) {
          // 거래 하나뿐인 프로젝트의 호환 입구 — 모은 프로젝트엔 공통 상위에 하나만 둔다
          dropped.add(mf.tx() + ": " + rel + " (단일 거래 호환 입구)");
          continue;
        }
        if (rel.startsWith("src/main/java/")
            && rel.endsWith("/ServletInitializer.java")
            && text.contains("extends SpringBootServletInitializer")) {
          // 외부 WAS 진입(D-056)도 실행 클래스를 따라 공통 상위에 하나만
          dropped.add(mf.tx() + ": " + rel + " (외부 WAS 진입)");
          continue;
        }
        if (rel.startsWith("src/main/java/") && BOOT_APP.matcher(text).find()) {
          // 실행 클래스는 공통 상위 패키지에 하나만 둔다
          dropped.add(mf.tx() + ": " + rel + (rel.equals(mf.application()) ? "" : " (생성 코드가 쓴 것)"));
          continue;
        }
        files.put(rel, text);
      }
    }
    return new SharedPorts.Module(mf, files);
  }

  /**
   * 거래 하나뿐인 프로젝트에 에이전트가 넣은 호환 입구 클래스({@code <거래 패키지>.compat}, D-052)인가. 사람이 고쳤으면(원문이 다르면) 모으기를 거절한다
   * — 그대로 두면 {@code /tx.do} 가 둘이 된다.
   */
  static boolean singleCompat(String rel, String text, String pkg) {
    for (String simple : LegacyCompat.CLASSES) {
      if (rel.equals(LegacyCompat.classPath(pkg, simple))) {
        if (!text.equals(LegacyCompat.source(pkg, simple))) {
          throw new IllegalArgumentException(
              "거래 하나뿐인 프로젝트의 호환 입구를 고쳤다 — 모으면 입구가 둘이 된다. 고친 것을 옮기고 지운 뒤 모은다: " + rel);
        }
        return true;
      }
    }
    return false;
  }

  /** 모을 수 있는지 보고 실행 클래스 패키지를 정한다. */
  static String check(List<SharedPorts.Module> modules, String basePackage) {
    if (modules.size() < 2) {
      throw new IllegalArgumentException("모을 거래가 둘 이상이어야 한다: " + modules.size());
    }
    Map<String, String> seen = new LinkedHashMap<>();
    for (SharedPorts.Module m : modules) {
      ProjectManifest mf = m.manifest();
      if (seen.put(mf.tx(), mf.pkg()) != null) {
        throw new IllegalArgumentException("같은 거래를 두 번 모은다: " + mf.tx());
      }
      sameBoot(modules.get(0).manifest(), mf);
    }
    noOverlap(List.copyOf(seen.values()));
    String base = basePackage != null ? basePackage : commonPrefix(seen.values());
    if (base.isEmpty()) {
      throw new IllegalArgumentException("거래 패키지들에 공통 상위가 없다 — --package 로 실행 클래스 패키지를 준다");
    }
    for (String p : seen.values()) {
      if (!p.startsWith(base + ".")) {
        throw new IllegalArgumentException("실행 클래스 패키지 " + base + " 가 거래 패키지 " + p + " 의 상위가 아니다");
      }
      reserved(p, base + "." + PORT_PACKAGE, "공통 포트");
      reserved(p, base + "." + COMMON_PACKAGE, "공통 타입");
      reserved(p, base + "." + SharedKit.PACKAGE, "공통 테스트 지원");
      reserved(p, base + ".compat", "호환 입구");
    }
    return base;
  }

  /** 에이전트가 쓰는 공통 상위 아래 패키지와 거래 패키지가 겹치면 거절. */
  private static void reserved(String pkg, String own, String what) {
    if (pkg.equals(own) || pkg.startsWith(own + ".")) {
      throw new IllegalArgumentException("거래 패키지가 " + what + " 패키지와 겹친다: " + pkg);
    }
  }

  private static void sameBoot(ProjectManifest first, ProjectManifest mf) {
    if (!mf.boot().equals(first.boot())) {
      throw new IllegalArgumentException(
          "검증에 쓴 Spring Boot 버전이 다르다 — 같은 --target-cp 로 다시 돌린다: "
              + first.tx()
              + "="
              + first.boot()
              + ", "
              + mf.tx()
              + "="
              + mf.boot());
    }
  }

  /** 한 거래 패키지가 다른 거래 패키지 안에 들면 특성 테스트 스캔이 남의 빈까지 줍는다. */
  private static void noOverlap(List<String> pkgs) {
    for (int i = 0; i < pkgs.size(); i++) {
      for (int j = 0; j < pkgs.size(); j++) {
        String a = pkgs.get(i);
        String b = pkgs.get(j);
        if (i != j && (a.equals(b) || b.startsWith(a + "."))) {
          throw new IllegalArgumentException("거래 패키지가 겹친다(--package 로 거래마다 따로): " + a + ", " + b);
        }
      }
    }
  }

  static String commonPrefix(java.util.Collection<String> pkgs) {
    String[] first = pkgs.iterator().next().split("\\.");
    int n = first.length;
    for (String p : pkgs) {
      String[] parts = p.split("\\.");
      int i = 0;
      while (i < Math.min(n, parts.length) && parts[i].equals(first[i])) {
        i++;
      }
      n = i;
    }
    return String.join(".", java.util.Arrays.copyOf(first, n));
  }

  /** 거래 파일을 한 지도로. 같은 경로에 다른 원문이면 거절한다. */
  static Map<String, String> combine(List<SharedPorts.Module> modules, Map<String, String> shared) {
    Map<String, String> out = new TreeMap<>(shared);
    Map<String, String> owner = new LinkedHashMap<>();
    List<String> conflicts = new ArrayList<>();
    for (SharedPorts.Module m : modules) {
      for (Map.Entry<String, String> f : m.files().entrySet()) {
        String prev = out.putIfAbsent(f.getKey(), f.getValue());
        if (prev != null && !prev.equals(f.getValue())) {
          conflicts.add(
              f.getKey() + " (" + owner.get(f.getKey()) + " · " + m.manifest().tx() + ")");
        }
        owner.putIfAbsent(f.getKey(), m.manifest().tx());
      }
    }
    if (!conflicts.isEmpty()) {
      throw new IllegalArgumentException("같은 경로에 원문이 다른 파일이 있다: " + conflicts);
    }
    return out;
  }

  /** 합친 포트·공통 타입을 쓰게 된 거래의 기대값에 그 패키지를 적고, 공통 패키지에 새로 쓸 파일을 모은다. */
  static Map<String, String> sharedFiles(
      List<SharedPorts.Module> modules,
      SharedPorts.Result ports,
      String portsPkg,
      SharedTypes.Result types,
      String commonPkg) {
    for (SharedPorts.Module m : modules) {
      if (ports.moved().contains(m.manifest().tx())) {
        portsPackageInSpec(m, portsPkg);
      }
      if (types.moved().contains(m.manifest().tx())) {
        commonPackageInSpec(m, commonPkg);
      }
    }
    Map<String, String> merged = new TreeMap<>(ports.files());
    merged.putAll(types.files());
    return merged;
  }

  /** 특성 테스트 기대값 파일에 공통 포트 패키지를 적는다 — 실행기가 그 패키지의 인터페이스도 포트로 본다. */
  static void portsPackageInSpec(SharedPorts.Module m, String portsPkg) {
    specKey(m, "portsPackage", portsPkg, "package");
  }

  /** 특성 테스트 기대값 파일에 공통 타입 패키지를 적는다(D-061) — 실행기가 그 패키지의 빈도 띄운다. */
  static void commonPackageInSpec(SharedPorts.Module m, String commonPkg) {
    specKey(m, "commonPackage", commonPkg, "portsPackage", "package");
  }

  /** 기대값 파일에 키 하나를 {@code after} 중 처음 있는 키 다음 줄에 넣는다(넣는 순서가 달라도 같은 원문이 되게). */
  private static void specKey(SharedPorts.Module m, String key, String value, String... after) {
    for (Map.Entry<String, String> f : m.files().entrySet()) {
      if (!f.getKey().startsWith("src/test/resources/sysmri/")
          || !f.getKey().endsWith("/characterization.json")
          || f.getValue().contains("\"" + key + "\"")) {
        continue;
      }
      for (String a : after) {
        Matcher line =
            Pattern.compile("(?m)^  \"" + Pattern.quote(a) + "\": \"[^\"]*\",\\n")
                .matcher(f.getValue());
        if (line.find()) {
          String s = f.getValue();
          f.setValue(
              s.substring(0, line.end())
                  + "  \""
                  + key
                  + "\": "
                  + AgentJson.write(value)
                  + ",\n"
                  + s.substring(line.end()));
          break;
        }
      }
    }
  }

  static List<String> txs(List<SharedPorts.Module> modules) {
    return modules.stream().map(m -> m.manifest().tx()).toList();
  }

  static String className(String artifact) {
    StringBuilder sb = new StringBuilder();
    for (String part : artifact.split("[^A-Za-z0-9]+")) {
      if (!part.isEmpty()) {
        sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
      }
    }
    String s = sb.toString();
    return s.isEmpty() || !Character.isJavaIdentifierStart(s.charAt(0)) ? "Modern" + s : s;
  }

  /** 실행 클래스 경로(프로젝트 기준). */
  static String appPath(String base, String artifact) {
    return "src/main/java/"
        + base.replace('.', '/')
        + "/"
        + className(artifact)
        + "Application.java";
  }

  static String pom(String base, String artifact, String boot, List<String> txs) {
    return ProjectBuild.pom(
        base,
        artifact,
        boot,
        "거래 " + txs.size() + "개를 모은 프로젝트(D-043): " + String.join(", ", txs),
        "현대화 거래 " + String.join(", ", txs));
  }

  static String application(String base, String artifact, List<String> txs) {
    String cls = className(artifact) + "Application";
    return """
        package %1$s;

        import org.springframework.boot.SpringApplication;
        import org.springframework.boot.autoconfigure.SpringBootApplication;
        import org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator;
        %4$s
        /**
         * 현대화 거래 %3$s 를 한 앱으로 띄우는 실행 클래스 — SYS-MRI 현대화 에이전트가 넣었다(D-043). 거래마다 같은 단순 이름의 빈(Repository 등)이
         * 있어도 부딪치지 않게 빈 이름은 FQCN 이다. 거래별 특성 테스트는 이 클래스를 빼고 거래 패키지만 스캔한다.
         */
        @SpringBootApplication(nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
        public class %2$s {

          public static void main(String[] args) {
            SpringApplication.run(%2$s.class, args);
          }
        %5$s}
        """
        .formatted(
            base,
            cls,
            String.join("·", txs),
            ProjectBuild.ERROR_IMPORTS,
            ProjectBuild.ERROR_ADVICE);
  }
}
