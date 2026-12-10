package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;

/**
 * 통과한 거래 하나의 생성 프로젝트 정보(D-043). 에이전트가 통과한 시도의 {@code generated/} 에 쓰고, 여러 거래를 한 프로젝트로 모을 때({@link
 * ProjectAssembly}) 읽는다. 이 파일이 있다 = 차등 검증을 통과했다.
 *
 * @param tx 거래코드(없으면 서비스 메서드)
 * @param name 거래 이름
 * @param legacy 원본 서비스 클래스#메서드
 * @param pkg 새 코드 base 패키지
 * @param boot 검증에 쓴 Spring Boot 버전
 * @param testClass JUnit 특성 테스트 FQCN(없으면 빈 문자열)
 * @param application 에이전트가 넣은 실행 클래스 경로(프로젝트 기준, 없으면 빈 문자열)
 * @param ports 원본이 부른 외부 연동 포트
 */
record ProjectManifest(
    String tx,
    String name,
    String legacy,
    String pkg,
    String boot,
    String testClass,
    String application,
    List<ExternalPorts.Port> ports) {

  /** 생성 프로젝트 최상위의 파일 이름. */
  static final String FILE_NAME = "sysmri-module.properties";

  private static final String SEP = " | ";

  public ProjectManifest {
    ports = List.copyOf(ports);
  }

  static ProjectManifest of(
      TransactionSlice s,
      String pkg,
      String boot,
      List<ExternalPorts.Port> ports,
      Optional<String> testClass,
      String application) {
    return new ProjectManifest(
        s.txCode().isEmpty() ? s.serviceMethod() : s.txCode(),
        s.name(),
        s.serviceClass() + "#" + s.serviceMethod(),
        pkg,
        boot,
        testClass.orElse(""),
        application,
        ports);
  }

  /** 키 순서가 고정된 properties 원문. */
  String text() {
    TreeMap<String, String> m = new TreeMap<>();
    m.put("tx", tx);
    m.put("name", name);
    m.put("legacy", legacy);
    m.put("package", pkg);
    m.put("boot", boot);
    m.put("test", testClass);
    m.put("application", application);
    m.put("ports", String.join(",", ports.stream().map(ExternalPorts.Port::type).toList()));
    for (ExternalPorts.Port p : ports) {
      m.put("port." + p.type() + ".query", String.valueOf(p.query()));
      m.put("port." + p.type() + ".methods", String.join(SEP, p.methods()));
    }
    StringBuilder sb =
        new StringBuilder(
            "# SYS-MRI 현대화 에이전트가 쓴 거래 정보(D-043). 여러 거래를 모을 때(sysmri assemble) 읽는다.\n");
    m.forEach(
        (k, v) -> sb.append(escape(k, true)).append('=').append(escape(v, false)).append('\n'));
    return sb.toString();
  }

  /** {@code generated/} 폴더의 정보 파일을 읽는다. 없으면 빈 값. */
  static Optional<ProjectManifest> read(Path project) throws IOException {
    Path f = project.resolve(FILE_NAME);
    if (!Files.isRegularFile(f)) {
      return Optional.empty();
    }
    return Optional.of(parse(Files.readString(f, StandardCharsets.UTF_8)));
  }

  static ProjectManifest parse(String text) {
    Properties p = new Properties();
    try (Reader r = new StringReader(text)) {
      p.load(r);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    List<ExternalPorts.Port> ports = new ArrayList<>();
    for (String t : p.getProperty("ports", "").split(",")) {
      if (!t.isBlank()) {
        String methods = p.getProperty("port." + t + ".methods", "");
        ports.add(
            new ExternalPorts.Port(
                t,
                methods.isEmpty() ? List.of() : Arrays.asList(methods.split(" \\| ")),
                Boolean.parseBoolean(p.getProperty("port." + t + ".query"))));
      }
    }
    return new ProjectManifest(
        p.getProperty("tx", ""),
        p.getProperty("name", ""),
        p.getProperty("legacy", ""),
        p.getProperty("package", ""),
        p.getProperty("boot", ""),
        p.getProperty("test", ""),
        p.getProperty("application", ""),
        ports);
  }

  /** properties 이스케이프(한글은 그대로 — UTF-8 로 읽고 쓴다). 키는 구분 문자·공백도 막는다. */
  static String escape(String s, boolean key) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      String esc =
          switch (c) {
            case '\\' -> "\\\\";
            case '\n' -> "\\n";
            case '\r' -> "\\r";
            case '\t' -> "\\t";
            default -> null;
          };
      if (esc != null) {
        sb.append(esc);
        continue;
      }
      if (key ? "=:#! ".indexOf(c) >= 0 : c == ' ' && i == 0) {
        sb.append('\\');
      }
      sb.append(c);
    }
    return sb.toString();
  }
}
