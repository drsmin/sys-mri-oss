package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 외부 연동 포트의 운영 어댑터를 원본에서 따로 옮긴다(D-044, {@code sysmri adapt}). 거래를 옮길 때는 포트를 기록용 구현으로 바꿔
 * 끼웠으므로(D-034·036) 모은 프로젝트(D-043)는 포트마다 운영 구현이 비어 있다. 이 단위는 거래가 아니라 원본 구현 클래스 하나(SMS 발송·대외계 실명확인)다.
 *
 * <p>검증 = 같은 인자로 원본 구현과 새 어댑터를 불러 받은 값·오류 여부가 같은가. 인자는 모은 거래들이 원본에서 실제로 부른 것(기대값의 {@code ext})과 문자열
 * 경계값. 통과하면 어댑터·JUnit 특성 테스트를 프로젝트에 넣고 상태·README 에 적는다.
 */
public final class PortAdapters {

  /** 공통 상위 패키지 아래 어댑터 패키지 이름. */
  static final String ADAPTER_PACKAGE = "adapter";

  private static final Pattern IMPORT = Pattern.compile("(?m)^import\\s+([\\w.]+)\\s*;");
  private static final Pattern WORD = Pattern.compile("\\b[A-Z]\\w*\\b");
  private static final Pattern PACKAGE = Pattern.compile("(?m)^package\\s+([\\w.]+)\\s*;");

  private PortAdapters() {}

  /**
   * @param project 모은 프로젝트
   * @param port 원본 포트(단순 이름 또는 FQCN)
   * @param src 분석 루트(원본 모듈을 찾는다)
   * @param out 산출물 폴더(브리프·시도·보고서)
   * @param legacyClasspath 원본 라이브러리
   * @param targetClasspath 새 코드 라이브러리
   * @param junitClasspath JUnit 콘솔 런처(비면 어댑터 테스트를 돌리지 않는다)
   * @param impl 원본 구현이 여럿일 때 고를 것(단순 이름 또는 FQCN), 없으면 null
   * @param maxAttempts 시도 상한
   */
  public record Options(
      Path project,
      String port,
      Path src,
      Path out,
      List<Path> legacyClasspath,
      List<Path> targetClasspath,
      List<Path> junitClasspath,
      String impl,
      int maxAttempts) {

    public Options {
      legacyClasspath = List.copyOf(legacyClasspath);
      targetClasspath = List.copyOf(targetClasspath);
      junitClasspath = List.copyOf(junitClasspath);
    }
  }

  /**
   * 결과.
   *
   * @param passed 원본 구현과 모든 케이스가 같다
   * @param type 원본 포트
   * @param iface 새 포트 인터페이스
   * @param legacy 옮긴 원본 구현
   * @param adapter 통과한 어댑터 FQCN(실패면 빈 문자열)
   * @param cases 케이스 수
   * @param attempts 시도마다 결과
   * @param junit 어댑터 JUnit 실행(안 돌렸으면 null)
   * @param out 산출물 폴더
   */
  public record Report(
      boolean passed,
      String type,
      String iface,
      String legacy,
      String adapter,
      int cases,
      List<AdapterTrial.Attempt> attempts,
      CharacterizationTests.Result junit,
      Path out) {

    public Report {
      attempts = List.copyOf(attempts);
    }

    public boolean junitPassed() {
      return junit == null || junit.passed();
    }

    public int junitSucceeded() {
      return junit == null ? 0 : junit.succeeded();
    }
  }

  /**
   * 원본 쪽: 컴파일한 원본 모듈에서 포트·구현을 읽은 것.
   *
   * @param port 원본 포트 인터페이스
   * @param impl 옮길 원본 구현
   * @param portSource 원본 포트 원문
   * @param implSource 원본 구현 원문
   * @param helpers 원본 구현이 쓰는 원본 모듈 타입 FQCN → 원문
   * @param packages 원본 모듈 패키지(새 어댑터가 참조하면 안 된다)
   */
  record LegacySide(
      Class<?> port,
      Class<?> impl,
      String portSource,
      String implSource,
      Map<String, String> helpers,
      Set<String> packages) {}

  public static Report run(Options o, CodeGenerator g) throws IOException {
    ProjectState st =
        ProjectState.read(o.project())
            .orElseThrow(
                () ->
                    new IllegalArgumentException(
                        "sysmri assemble 로 모은 프로젝트가 아니다("
                            + ProjectState.FILE
                            + " 없음): "
                            + o.project()));
    String type = type(st, o.port());
    if (st.adapters().containsKey(type)) {
      throw new IllegalArgumentException(
          "포트 " + type + " 에는 이미 어댑터가 있다: " + st.adapters().get(type).fqcn());
    }
    String iface =
        st.iface(type)
            .orElseThrow(
                () ->
                    new IllegalArgumentException(
                        "포트 "
                            + type
                            + " 를 거래마다 따로 가진다(합치지 않음: "
                            + st.separate().getOrDefault(type, "?")
                            + ") — 어댑터 하나로 구현할 인터페이스가 없다"));
    Path ifacePath = o.project().resolve(ProjectExtension.javaPath(iface));
    String ifaceSrc =
        Files.isRegularFile(ifacePath) ? Files.readString(ifacePath, StandardCharsets.UTF_8) : "";
    if (!ifaceSrc.contains("public interface")) {
      throw new IllegalArgumentException(
          "포트 인터페이스 " + iface + " 가 없거나 public 이 아니다 — 거래 패키지 밖 어댑터가 구현할 수 없다");
    }
    Files.createDirectories(o.out());
    try (URLClassLoader cl = legacyLoader(o, type)) {
      LegacySide legacy = legacy(o, type, cl);
      AdapterBrief.Input in =
          new AdapterBrief.Input(type, iface, ifaceSrc, st.adapterPackage(), st.boot(), legacy);
      return AdapterTrial.loop(o, st, in, g);
    }
  }

  /** 상태의 포트 중 이름이 맞는 것(단순 이름이 겹치면 FQCN 으로). */
  static String type(ProjectState st, String name) {
    Set<String> all = new TreeSet<>();
    st.modules().forEach(m -> m.ports().forEach(p -> all.add(p.type())));
    List<String> hit = all.stream().filter(t -> t.equals(name) || t.endsWith("." + name)).toList();
    if (hit.size() != 1) {
      throw new IllegalArgumentException(
          (hit.isEmpty() ? "모은 거래가 쓰는 포트가 아니다: " : "이름이 겹친다(FQCN 으로): ") + name + " — 포트: " + all);
    }
    return hit.get(0);
  }

  /** 원본 포트가 선언된 모듈을 원본 라이브러리로 컴파일하고(--release 8) 그 클래스로더. */
  private static URLClassLoader legacyLoader(Options o, String type) throws IOException {
    Path java = moduleJava(o.src(), type);
    Path classes = o.out().resolve("legacy/classes");
    JavaBuild.Result r =
        JavaBuild.compile(
            JavaBuild.javaFiles(java), o.legacyClasspath(), classes, LegacyHarness.RELEASE);
    if (!r.ok()) {
      throw new IllegalStateException("원본이 컴파일되지 않는다(원본 라이브러리 확인):\n" + r.log());
    }
    List<URL> urls = new ArrayList<>(List.of(classes.toUri().toURL()));
    for (Path p : o.legacyClasspath()) {
      urls.add(p.toUri().toURL());
    }
    return new URLClassLoader(
        "sysmri-legacy-adapter", urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
  }

  /** 분석 루트에서 원본 포트 원문이 있는 모듈의 {@code src/main/java}. */
  static Path moduleJava(Path src, String type) throws IOException {
    String rel = "src/main/java/" + type.replace('.', '/') + ".java";
    try (Stream<Path> s = Files.walk(src)) {
      List<Path> hit =
          s.filter(p -> p.toString().replace('\\', '/').endsWith("/" + rel))
              .filter(p -> !p.toString().replace('\\', '/').contains("/build/"))
              .sorted()
              .toList();
      if (hit.isEmpty()) {
        throw new IllegalArgumentException("원본 포트 원문이 분석 루트에 없다: " + rel + " (" + src + ")");
      }
      Path f = hit.get(0);
      Path java = f;
      for (int i = 0; i < type.split("\\.").length; i++) {
        java = java.getParent();
      }
      return java;
    }
  }

  private static LegacySide legacy(Options o, String type, ClassLoader cl) throws IOException {
    Path java = moduleJava(o.src(), type);
    Path classes = o.out().resolve("legacy/classes");
    Class<?> port;
    try {
      port = Class.forName(type, false, cl);
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException("원본 포트를 못 읽는다: " + type, e);
    }
    List<Class<?>> impls = ExternalPorts.implementations(port, classes, cl);
    Class<?> impl = choose(impls, o.impl(), type);
    Set<String> packages = packages(java);
    String implSrc = source(java, impl.getName());
    return new LegacySide(
        port,
        impl,
        source(java, type),
        implSrc,
        helpers(java, impl, implSrc, packages, type),
        packages);
  }

  private static Class<?> choose(List<Class<?>> impls, String want, String type) {
    List<String> names = impls.stream().map(Class::getName).toList();
    if (want != null) {
      return impls.stream()
          .filter(c -> c.getName().equals(want) || c.getSimpleName().equals(want))
          .findFirst()
          .orElseThrow(
              () ->
                  new IllegalArgumentException(
                      "--impl " + want + " 은 " + type + " 의 원본 구현이 아니다: " + names));
    }
    if (impls.size() != 1) {
      throw new IllegalArgumentException(
          (impls.isEmpty() ? "원본 구현이 없다: " : "원본 구현이 여럿이다 — --impl 로 고른다: ") + type + " " + names);
    }
    return impls.get(0);
  }

  private static Set<String> packages(Path java) throws IOException {
    Set<String> out = new TreeSet<>();
    for (Path f : JavaBuild.javaFiles(java)) {
      Matcher m = PACKAGE.matcher(Files.readString(f, StandardCharsets.UTF_8));
      if (m.find()) {
        out.add(m.group(1));
      }
    }
    return out;
  }

  private static String source(Path java, String fqcn) throws IOException {
    Path f = java.resolve(fqcn.replace('.', '/') + ".java");
    return Files.isRegularFile(f) ? Files.readString(f, StandardCharsets.UTF_8) : "";
  }

  /** 원본 구현이 import 하거나 같은 패키지에서 쓰는 원본 모듈 타입의 원문(포트·구현 자신은 뺀다). */
  private static Map<String, String> helpers(
      Path java, Class<?> impl, String implSrc, Set<String> packages, String type)
      throws IOException {
    Set<String> want = new TreeSet<>();
    Matcher im = IMPORT.matcher(implSrc);
    while (im.find()) {
      String n = im.group(1);
      if (n.contains(".") && packages.contains(n.substring(0, n.lastIndexOf('.')))) {
        want.add(n);
      }
    }
    String pkg = impl.getPackageName();
    Matcher w = WORD.matcher(implSrc);
    while (w.find()) {
      if (Files.isRegularFile(java.resolve(pkg.replace('.', '/') + "/" + w.group() + ".java"))) {
        want.add(pkg + "." + w.group());
      }
    }
    want.remove(impl.getName());
    want.remove(type);
    Map<String, String> out = new LinkedHashMap<>();
    for (String n : want) {
      out.put(n, source(java, n));
    }
    return out;
  }
}
