package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 옛 채널 호환 입구(D-048). 옛 채널은 원본 거래 게이트웨이 {@code POST /tx.do} 를 부르고 Java 직렬화 응답을 원본 클래스로 읽는다 — 채널을 바꾸지
 * 않고 새 백엔드로 돌리려면 새 앱도 같은 입구·같은 직렬화 모양을 내야 한다.
 *
 * <ul>
 *   <li>거래 하나(통과한 거래코드 경계 거래): {@code src/main/resources/sysmri/compat/<거래코드>.json}(거래 표 한 줄 + 원본
 *       응답 모양 {@link WireShape})과 원본 응답 클래스의 직렬화 쌍둥이 원문을 생성 폴더에 쓴다.
 *   <li>모은 프로젝트: {@code <공통>.compat.LegacyTxGateway} 하나가 그 파일들을 읽어 거래코드로 새 서비스를 부른다. 없는 거래코드는 설정
 *       {@code sysmri.compat.legacy-url} 이 있으면 원본 백엔드로 넘긴다(교살자).
 *   <li>MCI 경계 거래(D-050): {@code sysmri/compat/mci/<인터페이스 ID>.json}(HTTP 는 응답 모양, TCP 는 요청·응답 개별부
 *       레이아웃). 모은 프로젝트에 {@code LegacyMciGateway}({@code /mci.do}, 원본 MCI 어댑터와 같은 rspCode·body 직렬화)와
 *       {@code LegacyMciTcpListener}(원본 TCP 수신부와 같은 고정길이 전문 응답)를 넣는다 — 허브·채널은 주소만 바꾼다.
 * </ul>
 */
final class LegacyCompat {

  /** 거래별 호환 정보 폴더(프로젝트 기준). */
  static final String DIR = "src/main/resources/sysmri/compat/";

  /** MCI 인터페이스별 호환 정보 폴더(D-050). 거래코드 입구는 이 아래를 읽지 않는다. */
  static final String MCI_DIR = DIR + "mci/";

  static final String GATEWAY = "LegacyTxGateway";

  /** 호환 입구 공통 도움 클래스(원본 직렬화 모양·서비스 찾기, D-048·050). */
  static final String WIRE = "LegacyWire";

  /** MCI HTTP 허브 입구 {@code /mci.do}(D-050). */
  static final String MCI_GATEWAY = "LegacyMciGateway";

  /** MCI TCP 고정길이 전문 수신기(D-050). */
  static final String MCI_TCP = "LegacyMciTcpListener";

  /** 넣을 수 있는 호환 입구 클래스 모두. */
  static final List<String> CLASSES = List.of(WIRE, GATEWAY, MCI_GATEWAY, MCI_TCP);

  private LegacyCompat() {}

  /**
   * 거래 하나의 호환 정보·쌍둥이 원문을 쓴다.
   *
   * @return 쓴 파일(프로젝트 기준)
   */
  static List<String> write(Path project, TransactionSlice s, String pkg, WireShape wire)
      throws IOException {
    List<String> files = new ArrayList<>();
    Map<String, Object> doc = new LinkedHashMap<>();
    Boundary b = s.boundary();
    doc.put("tx", s.txCode());
    if (b.mci()) {
      doc.put("protocol", b.kind() == Boundary.Kind.MCI_TCP ? "tcp" : "http");
    }
    doc.put("name", s.name());
    doc.put("legacy", s.serviceClass() + "#" + s.serviceMethod());
    doc.put("package", pkg);
    doc.put("method", s.serviceMethod());
    doc.put("single", s.inputs().isEmpty() ? "" : s.inputs().get(0).name());
    doc.put("inputs", s.inputNames());
    if (b.kind() == Boundary.Kind.MCI_TCP) {
      doc.put("layout", b.telegram().id());
      doc.put("fields", fields(b.telegram()));
      doc.put("rspLayout", b.response() == null ? "" : b.response().id());
      doc.put("rspFields", b.response() == null ? List.of() : fields(b.response()));
    }
    Map<String, Map<String, Object>> twins = wire == null ? Map.of() : wire.twins();
    TwinSources.Result made = twins(s, wire);
    List<String> warnings = new ArrayList<>(wire == null ? List.of() : wire.warnings());
    warnings.addAll(made.warnings());
    doc.put("data", wire == null ? Map.of("kind", "null") : wire.data());
    doc.put("twins", List.copyOf(twins.keySet()));
    doc.put("warnings", warnings);
    files.add(put(project, file(s), AgentJson.write(doc) + "\n"));
    for (Map.Entry<String, String> t : made.sources().entrySet()) {
      files.add(put(project, t.getKey(), t.getValue()));
    }
    return files;
  }

  /** 쌍둥이 원문과 바이트 확인(D-052). 확인용 컴파일은 임시 폴더에서. */
  private static TwinSources.Result twins(TransactionSlice s, WireShape wire) throws IOException {
    if (wire == null || wire.twins().isEmpty()) {
      return new TwinSources.Result(Map.of(), List.of());
    }
    Path work = Files.createTempDirectory("sysmri-twins");
    try {
      return TwinSources.build(
          wire.twins(), wire.samples(), TwinSources.roots(s.legacyModule()), work);
    } finally {
      try (java.util.stream.Stream<Path> w = Files.walk(work)) {
        for (Path p : w.sorted(java.util.Comparator.reverseOrder()).toList()) {
          Files.deleteIfExists(p);
        }
      }
    }
  }

  /** 거래 하나의 호환 정보 파일(프로젝트 기준): 거래코드는 {@code compat/}, MCI 는 {@code compat/mci/}. */
  static String file(TransactionSlice s) {
    return (s.boundary().mci() ? MCI_DIR : DIR) + s.txCode() + ".json";
  }

  /** 거래코드 경계 거래의 호환 정보 파일인가(MCI 폴더 제외). */
  private static boolean txFile(String f) {
    return f.startsWith(DIR) && f.endsWith(".json") && f.indexOf('/', DIR.length()) < 0;
  }

  private static boolean mciFile(String f) {
    return f.startsWith(MCI_DIR) && f.endsWith(".json") && f.indexOf('/', MCI_DIR.length()) < 0;
  }

  private static List<Map<String, Object>> fields(Telegram t) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (Telegram.Field f : t.fields()) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("name", f.name());
      m.put("length", f.length());
      m.put("numeric", f.numeric());
      out.add(m);
    }
    return out;
  }

  /** 모은 프로젝트에 거래코드 호환 정보가 있나. */
  static boolean any(Map<String, String> files) {
    return files.keySet().stream().anyMatch(LegacyCompat::txFile);
  }

  /** 모은 프로젝트에 MCI 호환 정보가 있나. */
  static boolean anyMci(Map<String, String> files) {
    return files.keySet().stream().anyMatch(LegacyCompat::mciFile);
  }

  /** 거래별 호환 정보 파일들의 거래코드. */
  static List<String> codes(java.util.Collection<String> files) {
    return files.stream()
        .filter(LegacyCompat::txFile)
        .map(f -> f.substring(DIR.length(), f.length() - ".json".length()))
        .sorted()
        .toList();
  }

  /** MCI 호환 정보 파일들의 인터페이스 ID. */
  static List<String> mciCodes(java.util.Collection<String> files) {
    return files.stream()
        .filter(LegacyCompat::mciFile)
        .map(f -> f.substring(MCI_DIR.length(), f.length() - ".json".length()))
        .sorted()
        .toList();
  }

  /**
   * 모은 프로젝트에 넣을 호환 입구 원문(경로 → 원문). 이미 있는 파일은 손댔을 수 있어 덮지 않는다 — 부르는 쪽이 거른다.
   *
   * @param all 모은 뒤 프로젝트의 모든 파일 경로
   */
  static Map<String, String> sources(String base, java.util.Collection<String> all) {
    Map<String, String> out = new LinkedHashMap<>();
    boolean tx = all.stream().anyMatch(LegacyCompat::txFile);
    boolean mci = all.stream().anyMatch(LegacyCompat::mciFile);
    if (tx || mci) {
      out.put(classPath(base, WIRE), source(base, WIRE));
    }
    if (tx) {
      out.put(gatewayPath(base), gateway(base));
    }
    if (mci) {
      out.put(classPath(base, MCI_GATEWAY), source(base, MCI_GATEWAY));
      out.put(classPath(base, MCI_TCP), source(base, MCI_TCP));
    }
    return out;
  }

  /** 프로젝트 폴더의 호환 정보 파일(프로젝트 기준 경로, 거래코드·MCI). */
  static List<String> files(Path project) throws IOException {
    Path dir = project.resolve(DIR);
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (java.util.stream.Stream<Path> s = Files.walk(dir)) {
      return s.filter(Files::isRegularFile)
          .map(p -> project.relativize(p).toString().replace('\\', '/'))
          .sorted()
          .toList();
    }
  }

  /** 호환 입구 클래스 경로(프로젝트 기준). */
  static String gatewayPath(String base) {
    return classPath(base, GATEWAY);
  }

  static String classPath(String base, String simple) {
    return "src/main/java/" + base.replace('.', '/') + "/compat/" + simple + ".java";
  }

  /** 호환 입구 원문({@code <base>.compat}). */
  static String gateway(String base) {
    return source(base, GATEWAY);
  }

  /** 호환 입구 클래스 하나의 원문({@code <base>.compat.<simple>}). */
  static String source(String base, String simple) {
    try (InputStream in = LegacyCompat.class.getResourceAsStream(simple + ".java.txt")) {
      if (in == null) {
        throw new IOException("호환 입구 자원이 없다: " + simple);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8)
          .replace("${package}", base + ".compat");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * 거래 하나뿐인 프로젝트에도 옛 채널 호환 입구(D-048·050·052): 호환 정보 파일이 있으면 {@code <pkg>.compat} 에 입구 클래스(실행 클래스의
   * 스캔 범위 안). 이미 있으면 덮지 않는다. 모을 때는 이 클래스들을 빼고 공통 상위에 하나만 둔다({@link ProjectAssembly#singleCompat}).
   *
   * @return 호환 정보 파일(프로젝트 기준). 없으면 빈 목록
   */
  static List<String> single(Path project, String pkg, List<String> files) throws IOException {
    List<String> info = files(project);
    for (Map.Entry<String, String> e : sources(pkg, info).entrySet()) {
      if (!Files.exists(project.resolve(e.getKey()))) {
        files.add(put(project, e.getKey(), e.getValue()));
      }
    }
    return info;
  }

  static String readmeSection(String pkg, List<String> info) {
    if (info.isEmpty()) {
      return "";
    }
    boolean tx = !codes(info).isEmpty();
    StringBuilder sb =
        new StringBuilder("\n## 옛 채널 호환 입구\n\n")
            .append("옛 채널·MCI 허브가 주소만 바꿔 이 앱을 원본처럼 부를 수 있다(`")
            .append(pkg)
            .append(".compat`, 원본 응답 모양 `")
            .append(DIR)
            .append("`):\n\n");
    if (tx) {
      sb.append(
          "- `POST /tx.do`(헤더 `X-TX-CODE`) — 원본 거래 게이트웨이와 같은 Java 직렬화 응답. 안 옮긴 거래코드는 `sysmri.compat.legacy-url` 로 원본에 넘긴다.\n");
    }
    if (!mciCodes(info).isEmpty()) {
      sb.append(
          "- `POST /mci.do` · TCP 전문(`sysmri.compat.mci-tcp-port` 를 줄 때만) — 원본 MCI 수신부와 같은 응답. 모르는 인터페이스는 `sysmri.compat.legacy-url`·`sysmri.compat.legacy-mci-tcp` 로 넘긴다.\n");
    }
    sb.append("- 다른 거래와 `sysmri assemble` 로 모으면 이 입구는 빠지고 모은 프로젝트의 공통 상위에 하나만 들어간다.\n");
    return sb.toString();
  }

  private static String put(Path project, String rel, String text) throws IOException {
    Path p = project.resolve(rel);
    Files.createDirectories(p.getParent());
    Files.writeString(p, text, StandardCharsets.UTF_8);
    return rel;
  }
}
