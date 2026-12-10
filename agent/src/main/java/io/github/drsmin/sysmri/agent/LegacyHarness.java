package io.github.drsmin.sysmri.agent;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 원본을 그대로 빌드해 돌릴 준비(D-026): 모듈의 {@code src/main/java} 전부를 원본 라이브러리로 컴파일하고(--release 8), Spring XML
 * 빈 정의는 손대지 않고 읽으며(데이터소스 빈만 검증 DB 로), iBATIS 설정에만 검증 DB 트랜잭션 관리자를 끼운 사본을 쓴다 — 실행기가 그것을 원본 트랜잭션 선언에
 * 묶는다(D-028). 이번 판의 원본 관행 = Maven 폴더 배치 · Spring XML 빈 · iBATIS 2 SqlMapClient · 거래코드 게이트웨이
 * 메서드(Map).
 */
final class LegacyHarness {

  static final int RELEASE = 8;
  private static final String TX_MANAGER =
      "<transactionManager type=\"JDBC\"><dataSource type=\"SIMPLE\">"
          + "<property name=\"JDBC.Driver\" value=\"org.h2.Driver\"/>"
          + "<property name=\"JDBC.ConnectionURL\" value=\"${sysmri.jdbc.url}\"/>"
          + "<property name=\"JDBC.Username\" value=\"sa\"/>"
          + "<property name=\"JDBC.Password\" value=\"\"/>"
          + "<property name=\"JDBC.DefaultAutoCommit\" value=\"true\"/>"
          + "</dataSource></transactionManager>\n    ";

  private LegacyHarness() {}

  /**
   * @param o 원본 라이브러리·빈 구성의 자리표시자 값(실행 환경 설정, 예 {@code notice.sender})·포트 판정 덮어쓰기(D-039)
   * @param tables 거래 뒤 상태를 비교할 테이블(읽기 거래는 빈 목록)
   */
  static TxRunner prepare(
      TransactionSlice s, AgentOptions o, List<String> setupSql, List<String> tables, Path out)
      throws IOException {
    List<Path> libs = o.legacyClasspath();
    Map<String, String> props = o.legacyProperties();
    Path java = s.legacyModule().resolve("src/main/java");
    Path res = s.legacyModule().resolve("src/main/resources");
    List<Path> sources = new ArrayList<>(JavaBuild.javaFiles(java));
    sources.add(Probes.write("LegacyTxProbe", out.resolve("probe")));
    Path classes = out.resolve("classes");
    JavaBuild.Result r = JavaBuild.compile(sources, libs, classes, RELEASE);
    Files.writeString(out.resolve("compile.log"), r.log(), StandardCharsets.UTF_8);
    if (!r.ok()) {
      throw new IllegalStateException("원본이 컴파일되지 않는다(원본 라이브러리 확인):\n" + r.log());
    }
    Path sqlMap = out.resolve("sql-map-config.xml");
    Files.writeString(sqlMap, sqlMapConfig(find(res, "<sqlMapConfig")), StandardCharsets.UTF_8);
    List<Path> springXml = springXml(res);
    if (springXml.isEmpty()) {
      throw new UnsupportedTransactionException("Spring XML 빈 정의가 없다: " + res);
    }
    List<Path> cp = new ArrayList<>(List.of(classes, res));
    cp.addAll(libs);
    // 외부 부작용 포트(알림 등)는 기록용 구현으로 바꿔 끼워 호출을 비교한다 — 진짜 어댑터는 부르지 않는다(D-034)
    List<ExternalPorts.Port> ports =
        ExternalPorts.detect(
            classes, libs, s.serviceClass(), o.portRules(), o.settingsOrNone().ports());
    Map<String, String> config =
        Map.of(
            "external.ports",
                ports.stream().map(ExternalPorts.Port::type).collect(Collectors.joining("\n")),
            "sqlmap.config", sqlMap.toString(),
            "spring.xml",
                springXml.stream()
                    .map(Path::toString)
                    .collect(Collectors.joining(File.pathSeparator)),
            "service.class", s.serviceClass(),
            "service.method", s.serviceMethod(),
            "legacy.props",
                props.entrySet().stream()
                    .map(e -> e.getKey() + "=" + e.getValue())
                    .collect(Collectors.joining("\n")));
    return new TxRunner("legacy", cp, TxRunner.LEGACY_PROBE, config, setupSql, tables).ports(ports);
  }

  /** 원본 iBATIS 설정의 트랜잭션 관리자를 검증 DB 로 바꾼다(DOCTYPE·sqlMap 목록은 그대로). */
  static String sqlMapConfig(String original) {
    String s = original.replaceAll("(?s)<transactionManager.*?</transactionManager>\\s*", "");
    int at = s.indexOf("<sqlMap ");
    if (at < 0) {
      throw new UnsupportedTransactionException("iBATIS 설정에 sqlMap 목록이 없다");
    }
    return s.substring(0, at) + TX_MANAGER + s.substring(at);
  }

  private static String find(Path dir, String marker) throws IOException {
    for (Path p : xml(dir)) {
      String t = Files.readString(p, StandardCharsets.UTF_8);
      if (t.contains(marker)) {
        return t;
      }
    }
    throw new UnsupportedTransactionException(
        "iBATIS 설정(" + marker + ")이 없다 — 이번 판은 iBATIS 2 원본만 돌린다: " + dir);
  }

  private static List<Path> springXml(Path dir) throws IOException {
    List<Path> out = new ArrayList<>();
    for (Path p : xml(dir)) {
      String t = Files.readString(p, StandardCharsets.UTF_8);
      if (t.contains("<beans") && t.contains("springframework.org/schema/beans")) {
        out.add(p);
      }
    }
    return out;
  }

  private static List<Path> xml(Path dir) throws IOException {
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (Stream<Path> s = Files.walk(dir)) {
      return s.filter(p -> p.toString().endsWith(".xml")).sorted().toList();
    }
  }
}
