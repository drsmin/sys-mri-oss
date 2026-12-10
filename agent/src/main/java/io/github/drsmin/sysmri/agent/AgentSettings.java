package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * 시스템 하나에 한 번 적는 에이전트 설정 파일(D-041). 거래마다 같은 실행 옵션을 다시 적지 않게 한다.
 *
 * <pre>
 * # 포트 판정 덮어쓰기(D-039 의 --ext-port 와 같은 뜻): port | logic
 * port.FeePolicy = logic
 * port.com.bank.ext.KftcClient = port
 * # 원본 빈 구성의 자리표시자 값(--legacy-prop 과 같은 뜻)
 * legacy.notice.sender = smsNoticeSender
 * # 앱 모듈 밖 WAS 설정(D-072): 파일·폴더 여럿을 쉼표로. 상대 경로는 이 파일 폴더 기준(--was-config 와 같은 뜻)
 * was.config = ../was/jeus/domain.xml, ../was/weblogic/config, ../tomcat/conf
 * </pre>
 *
 * <p>명령행 값이 파일보다 앞선다. 파일의 포트 이름은 시스템 전체 거래에 걸치므로, 이번 거래의 백엔드 필드에 없는 이름은 오타로 보지 않고 넘어간다(명령행 {@code
 * --ext-port} 는 그대로 거절한다). 파일을 주지 않으면 테이블 선언 스크립트 옆 {@value #FILE_NAME} 을 쓴다(있을 때만).
 *
 * @param file 읽은 파일. 없으면 null
 * @param ports 포트 판정(이름 → true 면 포트)
 * @param legacy 원본 자리표시자 값
 * @param was 앱 모듈 밖 WAS 설정 파일·폴더(D-072: JEUS domain.xml·JEUSMain.xml, WebLogic config.xml·JDBC 모듈,
 *     Tomcat server.xml·context.xml, jeus-web-dd.xml·weblogic.xml). 명령행 {@code --was-config} 가 있으면
 *     그것이 이 목록을 대신한다
 */
public record AgentSettings(
    Path file, Map<String, Boolean> ports, Map<String, String> legacy, List<Path> was) {

  /** 스키마 옆에서 찾는 이름. */
  public static final String FILE_NAME = "agent.properties";

  /** 설정 없음. */
  public static final AgentSettings NONE = new AgentSettings(null, Map.of(), Map.of(), List.of());

  /** 앱 모듈 밖 WAS 설정 경로 키(D-072). */
  public static final String WAS_CONFIG = "was.config";

  private static final String PORT = "port.";
  private static final String LEGACY = "legacy.";

  public AgentSettings {
    ports = Map.copyOf(ports);
    legacy = Map.copyOf(legacy);
    was = was == null ? List.of() : List.copyOf(was);
  }

  public AgentSettings(Path file, Map<String, Boolean> ports, Map<String, String> legacy) {
    this(file, ports, legacy, List.of());
  }

  /**
   * 명령행 {@code --was-config} 로 준 WAS 설정 경로만 담은 설정(파일 없음). {@link #resolve} 가 스키마 옆 파일 위에 겹친다.
   *
   * @throws IllegalArgumentException 없는 경로
   */
  public static AgentSettings wasOnly(List<Path> paths) {
    return new AgentSettings(null, Map.of(), Map.of(), existing(paths, "--was-config"));
  }

  /** 이 설정 위에 명령행 WAS 경로를 겹친다(주었으면 파일 값을 대신한다). */
  public AgentSettings withWas(List<Path> cli) {
    return cli == null || cli.isEmpty() ? this : new AgentSettings(file, ports, legacy, cli);
  }

  /** 쉼표로 나눈 경로 목록. 상대 경로는 base 기준(null 이면 그대로). */
  public static List<Path> paths(String value, Path base) {
    List<Path> out = new ArrayList<>();
    for (String v : value.split(",")) {
      String t = v.strip();
      if (!t.isEmpty()) {
        Path p = Path.of(t);
        out.add(p.isAbsolute() || base == null ? p : base.resolve(p).normalize());
      }
    }
    return out;
  }

  private static List<Path> existing(List<Path> paths, String where) {
    for (Path p : paths) {
      if (!Files.exists(p)) {
        throw new IllegalArgumentException(where + ": WAS 설정 경로가 없다: " + p);
      }
    }
    return paths;
  }

  /** 파일을 읽는다. 모르는 키·잘못된 판정 값은 거절한다(조용히 무시하면 설정이 안 먹은 줄 모른다). */
  public static AgentSettings load(Path file) throws IOException {
    if (!Files.isRegularFile(file)) {
      throw new IllegalArgumentException("에이전트 설정 파일이 없다: " + file);
    }
    Properties p = new Properties();
    try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
      p.load(r);
    }
    Map<String, Boolean> ports = new TreeMap<>();
    Map<String, String> legacy = new TreeMap<>();
    List<Path> was = List.of();
    for (String k : new TreeMap<>(p).keySet().stream().map(String::valueOf).toList()) {
      String v = p.getProperty(k).strip();
      if (k.startsWith(PORT) && k.length() > PORT.length()) {
        if (!v.equals("port") && !v.equals("logic")) {
          throw new IllegalArgumentException(file + ": " + k + " 는 port 또는 logic: " + v);
        }
        ports.put(k.substring(PORT.length()), v.equals("port"));
      } else if (k.equals(WAS_CONFIG)) {
        was = existing(paths(v, file.toAbsolutePath().getParent()), file + ": " + WAS_CONFIG);
      } else if (k.startsWith(LEGACY) && k.length() > LEGACY.length()) {
        legacy.put(k.substring(LEGACY.length()), v);
      } else {
        throw new IllegalArgumentException(
            file + ": 모르는 키(port.<이름>·legacy.<이름>·was.config): " + k);
      }
    }
    return new AgentSettings(file, ports, legacy, was);
  }

  /** 준 설정이 있으면 그것, 없으면 스키마 옆 {@value #FILE_NAME}(있을 때만). */
  static AgentSettings resolve(AgentSettings given, Path schema) throws IOException {
    if (given != null && given.file() != null) {
      return given;
    }
    Path near = schema.resolveSibling(FILE_NAME);
    AgentSettings base = Files.isRegularFile(near) ? load(near) : NONE;
    return given == null ? base : base.withWas(given.was());
  }

  /** 명령행 값이 파일 값을 덮은 자리표시자 값. */
  Map<String, String> legacyWith(Map<String, String> cli) {
    Map<String, String> out = new LinkedHashMap<>(legacy);
    out.putAll(cli);
    return out;
  }

  boolean isEmpty() {
    return ports.isEmpty() && legacy.isEmpty() && was.isEmpty();
  }
}
