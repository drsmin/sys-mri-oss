package io.github.drsmin.sysmri.agent;

import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/** 프로세스 안 Java 컴파일({@code javax.tools}). JRE 만 있으면 컴파일러가 없어 이유를 말하고 멈춘다. */
final class JavaBuild {

  /** 컴파일 오류 보고 상한(생성기 피드백이 너무 길어지지 않게). */
  static final int MAX_ERRORS = 30;

  /**
   * @param ok 성공
   * @param log 오류(파일:줄 메시지), 성공이면 빈 문자열
   */
  record Result(boolean ok, String log) {}

  private JavaBuild() {}

  static List<Path> javaFiles(Path dir) throws IOException {
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (Stream<Path> s = Files.walk(dir)) {
      return s.filter(p -> p.toString().endsWith(".java")).sorted().toList();
    }
  }

  static Result compile(List<Path> sources, List<Path> classpath, Path out, int release)
      throws IOException {
    return compile(sources, classpath, out, release, false);
  }

  /**
   * @param processors 클래스패스의 주석 처리기(lombok 등)를 돌리나 — Boot 원본(D-095)은 lombok 을 흔히 쓴다. 기본은 끈다
   */
  static Result compile(
      List<Path> sources, List<Path> classpath, Path out, int release, boolean processors)
      throws IOException {
    JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
    if (javac == null) {
      throw new IllegalStateException("Java 컴파일러가 없다 — JRE 가 아니라 JDK 로 실행한다");
    }
    Files.createDirectories(out);
    List<String> options = new ArrayList<>();
    options.addAll(List.of("-d", out.toString(), "--release", String.valueOf(release)));
    options.addAll(List.of("-encoding", "UTF-8", "-nowarn", "-Xlint:none"));
    if (!processors) {
      options.add("-proc:none");
    } else {
      // JDK 21 은 처리기를 클래스패스에서 찾을 때 경고만 하지만 23+ 는 꺼 둔다 — 명시해 같은 동작으로
      options.add("-proc:full");
    }
    options.addAll(List.of("-parameters", "-implicit:class"));
    if (!classpath.isEmpty()) {
      options.addAll(
          List.of(
              "-cp",
              classpath.stream()
                  .map(Path::toString)
                  .collect(Collectors.joining(File.pathSeparator))));
    }
    DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
    try (StandardJavaFileManager fm =
        javac.getStandardFileManager(diags, Locale.ROOT, StandardCharsets.UTF_8)) {
      Iterable<? extends JavaFileObject> units = fm.getJavaFileObjectsFromPaths(sources);
      StringWriter extra = new StringWriter();
      boolean ok = javac.getTask(extra, fm, diags, options, null, units).call();
      return new Result(ok, ok ? "" : errors(diags) + extra);
    }
  }

  private static String errors(DiagnosticCollector<JavaFileObject> diags) {
    StringBuilder sb = new StringBuilder();
    int n = 0;
    for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
      if (d.getKind() != Diagnostic.Kind.ERROR) {
        continue;
      }
      if (++n > MAX_ERRORS) {
        sb.append("… 오류 더 있음\n");
        break;
      }
      String file =
          d.getSource() == null ? "?" : Path.of(d.getSource().toUri()).getFileName().toString();
      sb.append(file)
          .append(':')
          .append(d.getLineNumber())
          .append(": ")
          .append(d.getMessage(Locale.ROOT))
          .append('\n');
    }
    return sb.toString();
  }
}
