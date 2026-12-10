package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** 운영 어댑터 시도 루프(D-044): 생성 → 규칙·컴파일 → 원본 구현과 케이스 비교 → 피드백. 통과하면 프로젝트에 넣는다. */
final class AdapterTrial {

  private static final String SPRING_CTX =
      "org.springframework.context.annotation.AnnotationConfigApplicationContext";
  private static final String PLACEHOLDERS =
      "org.springframework.context.support.PropertySourcesPlaceholderConfigurer";

  private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);

  private AdapterTrial() {}

  /**
   * 시도 하나의 결과.
   *
   * @param n 시도 번호
   * @param compiled 규칙을 지키고 컴파일됐다
   * @param matched 원본과 같은 케이스 수
   * @param total 케이스 수
   * @param feedback 다음 시도에 줄 피드백(통과면 빈 문자열)
   */
  record Attempt(int n, boolean compiled, int matched, int total, String feedback) {

    boolean passed() {
      return compiled && matched == total && feedback.isEmpty();
    }
  }

  /** 시도마다 같은 것: 옵션·브리프 재료·케이스·원본 결과. */
  private record Ctx(
      PortAdapters.Options o,
      AdapterBrief.Input in,
      List<AdapterCases.Case> cases,
      Map<String, AdapterCases.Outcome> golden) {}

  /** 컴파일된 시도 하나. */
  private record Try(int n, Map<String, String> files, Path classes) {}

  /** 통과한 시도에서 프로젝트에 넣을 것. */
  private record Pass(
      Map<String, String> files, String adapter, Map<String, Method> methods, Path classes) {}

  static PortAdapters.Report loop(
      PortAdapters.Options o, ProjectState st, AdapterBrief.Input in, CodeGenerator g)
      throws IOException {
    List<AdapterCases.Case> cases = AdapterCases.collect(o.project(), in.legacy().port());
    Map<String, AdapterCases.Outcome> golden = legacyOutcomes(in.legacy(), cases);
    Ctx ctx = new Ctx(o, in, cases, golden);
    String brief = AdapterBrief.text(in, cases, golden);
    Files.writeString(o.out().resolve("brief.md"), brief, StandardCharsets.UTF_8);
    List<Attempt> attempts = new ArrayList<>();
    String feedback = "";
    Pass pass = null;
    for (int n = 1; n <= Math.max(1, o.maxAttempts()) && pass == null; n++) {
      Optional<GeneratedCode> code = g.generate(new GenerationRequest(n, brief, feedback));
      if (code.isEmpty()) {
        break;
      }
      Pass[] got = new Pass[1];
      Attempt a = attempt(ctx, n, code.get().files(), got);
      attempts.add(a);
      Files.writeString(
          o.out().resolve("attempt-" + n + "/feedback.md"),
          a.passed() ? "통과\n" : a.feedback(),
          StandardCharsets.UTF_8);
      feedback = a.feedback();
      pass = got[0];
    }
    CharacterizationTests.Result junit = null;
    String adapter = "";
    if (pass != null) {
      adapter = pass.adapter();
      junit = install(ctx, st, pass);
    }
    PortAdapters.Report r =
        new PortAdapters.Report(
            pass != null,
            in.type(),
            in.iface(),
            in.legacy().impl().getName(),
            adapter,
            cases.size(),
            attempts,
            junit,
            o.out());
    Files.writeString(o.out().resolve("report.md"), report(r, g), StandardCharsets.UTF_8);
    return r;
  }

  /** 원본 구현을 인자 없는 생성자로 만들어 케이스마다 부른다. */
  private static Map<String, AdapterCases.Outcome> legacyOutcomes(
      PortAdapters.LegacySide l, List<AdapterCases.Case> cases) {
    Object impl;
    try {
      var c = l.impl().getDeclaredConstructor();
      c.setAccessible(true);
      impl = c.newInstance();
    } catch (NoSuchMethodException e) {
      throw new UnsupportedTransactionException(
          "원본 구현 " + l.impl().getName() + " 에 인자 없는 생성자가 없다 — 이번 판은 인자 없이 만드는 원본 어댑터만 옮긴다");
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException("원본 구현을 만들지 못했다: " + l.impl().getName(), e);
    }
    Map<String, AdapterCases.Outcome> out = new LinkedHashMap<>();
    for (AdapterCases.Case c : cases) {
      out.put(c.id(), AdapterCases.invoke(impl, AdapterCases.method(l.port(), c), c));
    }
    return out;
  }

  private static Attempt attempt(Ctx ctx, int n, Map<String, String> files, Pass[] got)
      throws IOException {
    PortAdapters.Options o = ctx.o();
    AdapterBrief.Input in = ctx.in();
    List<AdapterCases.Case> cases = ctx.cases();
    Path dir = o.out().resolve("attempt-" + n);
    Path gen = dir.resolve("generated");
    for (Map.Entry<String, String> f : files.entrySet()) {
      Path p = gen.resolve(f.getKey());
      Files.createDirectories(p.getParent());
      Files.writeString(p, f.getValue(), StandardCharsets.UTF_8);
    }
    List<String> problems = rules(in, files);
    if (!problems.isEmpty()) {
      return new Attempt(n, false, 0, cases.size(), "## 규칙 위반\n\n" + bullets(problems));
    }
    List<Path> sources = new ArrayList<>(projectSources(o.project(), files));
    files.keySet().forEach(k -> sources.add(gen.resolve(k)));
    Path classes = dir.resolve("classes");
    JavaBuild.Result r =
        JavaBuild.compile(sources, o.targetClasspath(), classes, TargetAttempts.RELEASE);
    if (!r.ok()) {
      return new Attempt(n, false, 0, cases.size(), "## 컴파일 오류\n\n```\n" + r.log() + "```\n");
    }
    return run(ctx, new Try(n, files, classes), got);
  }

  /** 규칙: 어댑터 패키지 폴더 안 Java 파일만 · 원본 패키지 참조 없음. */
  private static List<String> rules(AdapterBrief.Input in, Map<String, String> files) {
    String dir = "src/main/java/" + in.pkg().replace('.', '/') + "/";
    List<String> out = new ArrayList<>();
    for (Map.Entry<String, String> f : files.entrySet()) {
      if (!f.getKey().startsWith(dir) || !f.getKey().endsWith(".java")) {
        out.add("`" + f.getKey() + "` — 어댑터 파일은 `" + dir + "` 아래 Java 파일만 낸다");
        continue;
      }
      // 주석 속 원본 이름(어디서 옮겼나)은 괜찮다
      String code = COMMENTS.matcher(f.getValue()).replaceAll(" ");
      for (String pkg : in.legacy().packages()) {
        if (Pattern.compile("\\b" + Pattern.quote(pkg) + "\\.[A-Z*]").matcher(code).find()) {
          out.add(
              "`" + f.getKey() + "` 가 원본 패키지 `" + pkg + "` 를 참조한다 — 원본 라이브러리 없이 돌아야 한다(하던 일을 옮긴다)");
        }
      }
    }
    if (files.isEmpty()) {
      out.add("파일이 없다");
    }
    return out;
  }

  /** 프로젝트 main 원문(생성 파일과 같은 경로는 생성 쪽을 쓴다). */
  private static List<Path> projectSources(Path project, Map<String, String> files)
      throws IOException {
    List<Path> out = new ArrayList<>();
    for (Path p : JavaBuild.javaFiles(project.resolve("src/main/java"))) {
      String rel = project.relativize(p).toString().replace('\\', '/');
      if (!files.containsKey(rel)) {
        out.add(p);
      }
    }
    return out;
  }

  private static Attempt run(Ctx ctx, Try t, Pass[] got) throws IOException {
    AdapterBrief.Input in = ctx.in();
    int n = t.n();
    int total = ctx.cases().size();
    List<URL> urls = new ArrayList<>(List.of(t.classes().toUri().toURL()));
    for (Path p : ctx.o().targetClasspath()) {
      urls.add(p.toUri().toURL());
    }
    ClassLoader before = Thread.currentThread().getContextClassLoader();
    try (URLClassLoader cl =
        new URLClassLoader(
            "sysmri-adapter-" + n,
            urls.toArray(URL[]::new),
            ClassLoader.getPlatformClassLoader())) {
      Thread.currentThread().setContextClassLoader(cl);
      Class<?> port = cl.loadClass(in.iface());
      List<Class<?>> impls = adapters(cl, in.pkg(), t.files(), port);
      if (impls.size() != 1) {
        return new Attempt(
            n,
            true,
            0,
            total,
            "## 규칙 위반\n\n- `" + in.iface() + "` 를 구현한 구체 클래스가 하나여야 한다: " + impls + "\n");
      }
      Class<?> adapter = impls.get(0);
      if (!component(cl, adapter)) {
        return new Attempt(
            n,
            true,
            0,
            total,
            "## 규칙 위반\n\n- `" + adapter.getName() + "` 에 `@Component` 가 없다 — 실행 클래스가 빈으로 줍지 못한다\n");
      }
      return compare(ctx, t, cl, port, adapter, got);
    } catch (ReflectiveOperationException | LinkageError e) {
      return new Attempt(n, true, 0, total, "## 실행 오류\n\n```\n" + e + "\n```\n");
    } finally {
      Thread.currentThread().setContextClassLoader(before);
    }
  }

  private static Attempt compare(
      Ctx x, Try t, ClassLoader cl, Class<?> port, Class<?> adapter, Pass[] got)
      throws ReflectiveOperationException {
    int n = t.n();
    List<AdapterCases.Case> cases = x.cases();
    Map<String, AdapterCases.Outcome> golden = x.golden();
    Class<?> ctxType = cl.loadClass(SPRING_CTX);
    Object ctx = ctxType.getConstructor().newInstance();
    try {
      ctxType
          .getMethod("register", Class[].class)
          .invoke(ctx, (Object) new Class<?>[] {cl.loadClass(PLACEHOLDERS), adapter});
      ctxType.getMethod("refresh").invoke(ctx);
      Object bean = ctxType.getMethod("getBean", Class.class).invoke(ctx, port);
      List<String> diffs = new ArrayList<>();
      Map<String, Method> methods = new LinkedHashMap<>();
      int same = 0;
      for (AdapterCases.Case c : cases) {
        Method m = AdapterCases.method(port, c);
        methods.put(c.id(), m);
        AdapterCases.Outcome now = AdapterCases.invoke(bean, m, c);
        AdapterCases.Outcome want = golden.get(c.id());
        if (want.same(now)) {
          same++;
        } else {
          diffs.add(
              c.id()
                  + " "
                  + c.label()
                  + " `"
                  + c.call()
                  + "`: 원본 = "
                  + want.text()
                  + ", 새 = "
                  + now.text());
        }
      }
      if (diffs.isEmpty()) {
        got[0] = new Pass(t.files(), adapter.getName(), methods, t.classes());
        return new Attempt(n, true, same, cases.size(), "");
      }
      return new Attempt(n, true, same, cases.size(), "## 원본 구현과 다른 케이스\n\n" + bullets(diffs));
    } catch (java.lang.reflect.InvocationTargetException e) {
      return new Attempt(
          n, true, 0, cases.size(), "## 빈을 만들지 못했다\n\n```\n" + e.getCause() + "\n```\n");
    } finally {
      ctxType.getMethod("close").invoke(ctx);
    }
  }

  private static List<Class<?>> adapters(
      ClassLoader cl, String pkg, Map<String, String> files, Class<?> port) {
    List<Class<?>> out = new ArrayList<>();
    for (String f : files.keySet()) {
      String name = f.substring(f.lastIndexOf('/') + 1, f.length() - ".java".length());
      try {
        Class<?> c = cl.loadClass(pkg + "." + name);
        if (!c.isInterface()
            && !Modifier.isAbstract(c.getModifiers())
            && port.isAssignableFrom(c)) {
          out.add(c);
        }
      } catch (ClassNotFoundException e) {
        // 파일 이름과 다른 최상위 타입은 어댑터 후보가 아니다
      }
    }
    return out;
  }

  /** {@code @Component}(메타 애너테이션 포함 — @Service 등)가 달렸나. */
  private static boolean component(ClassLoader cl, Class<?> c) throws ReflectiveOperationException {
    Class<?> utils = cl.loadClass("org.springframework.core.annotation.AnnotatedElementUtils");
    Class<?> comp = cl.loadClass("org.springframework.stereotype.Component");
    return (Boolean)
        utils.getMethod("hasAnnotation", AnnotatedElement.class, Class.class).invoke(null, c, comp);
  }

  /** 통과한 어댑터·테스트를 프로젝트에 넣고 상태·README 를 고친다. JUnit 이 있으면 어댑터 테스트를 돌린다. */
  private static CharacterizationTests.Result install(Ctx ctx, ProjectState st, Pass pass)
      throws IOException {
    PortAdapters.Options o = ctx.o();
    AdapterBrief.Input in = ctx.in();
    List<AdapterCases.Case> cases = ctx.cases();
    Map<String, String> files = new LinkedHashMap<>(pass.files());
    String simple = pass.adapter().substring(pass.adapter().lastIndexOf('.') + 1);
    String test = pass.adapter() + "Test";
    String testPath = "src/test/java/" + test.replace('.', '/') + ".java";
    files.put(
        testPath,
        AdapterBrief.test(in.pkg(), simple, in.iface(), cases, ctx.golden(), pass.methods()));
    for (Map.Entry<String, String> f : files.entrySet()) {
      Path p = o.project().resolve(f.getKey());
      if (Files.exists(p) && !Files.readString(p, StandardCharsets.UTF_8).equals(f.getValue())) {
        throw new IllegalArgumentException("프로젝트에 이미 다른 파일이 있다(덮어쓰지 않는다): " + p);
      }
    }
    for (Map.Entry<String, String> f : files.entrySet()) {
      Path p = o.project().resolve(f.getKey());
      Files.createDirectories(p.getParent());
      Files.writeString(p, f.getValue(), StandardCharsets.UTF_8);
    }
    ProjectState next =
        st.withAdapter(
            in.type(),
            new ProjectState.Adapter(
                pass.adapter(), in.legacy().impl().getName(), test, cases.size()));
    next.write(o.project());
    Files.writeString(
        o.project().resolve("README.md"),
        AssemblyReadme.text(next, LegacyCompat.files(o.project())),
        StandardCharsets.UTF_8);
    if (o.junitClasspath().isEmpty()) {
      return null;
    }
    return CharacterizationTests.run(
        new CharacterizationTests.Written(o.project(), test, List.of(testPath), cases.size()),
        pass.classes(),
        o.targetClasspath(),
        o.junitClasspath(),
        o.out().resolve("junit"));
  }

  private static String bullets(List<String> lines) {
    StringBuilder sb = new StringBuilder();
    lines.forEach(l -> sb.append("- ").append(l).append('\n'));
    return sb.toString();
  }

  private static String report(PortAdapters.Report r, CodeGenerator g) {
    StringBuilder sb = new StringBuilder("# 운영 어댑터 옮기기 — ");
    sb.append(r.type().substring(r.type().lastIndexOf('.') + 1))
        .append("\n\n- 결과: ")
        .append(r.passed() ? "**통과**" : "**실패**")
        .append("\n- 원본 구현: `")
        .append(r.legacy())
        .append("` → 포트 `")
        .append(r.iface())
        .append("`\n- 어댑터: ")
        .append(r.adapter().isEmpty() ? "-" : "`" + r.adapter() + "`")
        .append("\n- 케이스: ")
        .append(r.cases())
        .append("개(원본 구현을 실제로 부른 결과 `brief.md`) · 생성기 `")
        .append(g.name())
        .append("`\n");
    if (r.junit() != null) {
      sb.append("- 어댑터 JUnit: ")
          .append(r.junit().succeeded())
          .append(" 성공 / ")
          .append(r.junit().failed())
          .append(" 실패\n");
    }
    sb.append("\n| 시도 | 컴파일 | 같은 케이스 |\n| --- | --- | --- |\n");
    for (Attempt a : r.attempts()) {
      sb.append("| ")
          .append(a.n())
          .append(" | ")
          .append(a.compiled() ? "예" : "아니오")
          .append(" | ")
          .append(a.matched())
          .append("/")
          .append(a.total())
          .append(" |\n");
    }
    return sb.toString();
  }
}
