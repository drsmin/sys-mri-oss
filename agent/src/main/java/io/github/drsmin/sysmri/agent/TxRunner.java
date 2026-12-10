package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * 거래 하나를 별도 클래스로더에서 돌린다(D-026). 케이스마다 새 H2(Oracle 모드) 메모리 DB 를 만들고 스키마·시드를 넣은 뒤, 실행기(probe)가 그 DB 로
 * 거래를 부른다 — 원본과 새 코드가 같은 시작 상태에서 같은 입력을 받는다. 결과는 {@link Canonical} 모양으로 돌려준다.
 */
final class TxRunner implements AutoCloseable {

  static final String LEGACY_PROBE = "sysmri.probe.LegacyTxProbe";
  static final String TARGET_PROBE = "sysmri.probe.TargetTxProbe";
  private static final AtomicInteger DB_SEQ = new AtomicInteger();

  private final URLClassLoader loader;
  private final String probe;
  private final Map<String, String> config;
  private final List<String> setupSql;
  private final List<String> tables;
  private final String side;
  private MciReply reply;
  private List<ExternalPorts.Port> ports = List.of();
  private WireShape wire;
  private String mode = "Oracle";

  /**
   * @param tables 거래 뒤 상태를 비교할 테이블(대문자 이름). 비면 응답만 비교한다
   */
  TxRunner(
      String side,
      List<Path> classpath,
      String probe,
      Map<String, String> config,
      List<String> setupSql,
      List<String> tables)
      throws MalformedURLException {
    List<URL> urls = new ArrayList<>();
    for (Path p : classpath) {
      urls.add(p.toUri().toURL());
    }
    this.loader =
        new URLClassLoader(
            "sysmri-" + side, urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
    this.side = side;
    this.probe = probe;
    this.config = Map.copyOf(config);
    this.setupSql = List.copyOf(setupSql);
    this.tables = List.copyOf(tables);
  }

  /** MCI 경유 거래면 수신부가 채널로 돌려보낼 응답도 결과의 {@code mci} 키로 싣는다(D-030). null 이면 싣지 않는다. */
  TxRunner reply(MciReply r) {
    this.reply = r;
    return this;
  }

  /** 정상 응답 {@code data} 의 직렬화 모양을 적는다(원본 쪽, 옛 채널 호환 입구용 D-048). null 이면 적지 않는다. */
  TxRunner wire(WireShape w) {
    this.wire = w;
    return this;
  }

  /** 검증 DB 의 H2 호환 모드(기본 Oracle, MyBatis 3·MySQL 앱은 MySQL — D-095). */
  TxRunner mode(String m) {
    this.mode = m;
    return this;
  }

  /** 이 실행기가 기록하는 외부 부작용 포트(원본 쪽, D-034). */
  TxRunner ports(List<ExternalPorts.Port> p) {
    this.ports = List.copyOf(p);
    return this;
  }

  List<ExternalPorts.Port> ports() {
    return ports;
  }

  /** 실행기 설정(경로는 절대 경로) — AS-IS 프로젝트 회귀 테스트(D-098)가 모듈 기준으로 옮겨 싣는다. */
  Map<String, String> config() {
    return config;
  }

  /** 실행기 클래스 이름. */
  String probe() {
    return probe;
  }

  /** 검증 DB H2 호환 모드. */
  String mode() {
    return mode;
  }

  /** 거래 뒤 상태를 보는 테이블. */
  List<String> tables() {
    return tables;
  }

  /**
   * 거래 실행. 결과 = 응답(errCode·errMsg·data) + 테이블을 바꿨으면 {@code db}(거래 전후 행 차이, {@link DbState}) + 외부
   * 부작용 포트를 불렀으면 {@code ext}(실행기가 기록한 호출 순서, D-034). 업무 오류가 아닌 예외는 원본 게이트웨이가 그러듯 종류·메시지를 묻지 않고
   * {@link #SYSTEM_ERROR} 하나로 본다. 실행기를 못 띄우면 {@link ProbeException}.
   */
  Object run(CharacterizationCase c) {
    return run(c, List.of());
  }

  /**
   * @param replay 조회형 외부 연동 포트에 재생할 원본 호출(새 코드 쪽, D-036). 비면 재생하지 않는다
   */
  Object run(CharacterizationCase c, List<Object> replay) {
    Map<String, String> cfg = new HashMap<>(config);
    String url =
        "jdbc:h2:mem:sysmri_"
            + side
            + "_"
            + DB_SEQ.incrementAndGet()
            + ";MODE="
            + mode
            + ";DB_CLOSE_DELAY=-1";
    cfg.put("jdbc.url", url);
    Thread t = Thread.currentThread();
    ClassLoader before = t.getContextClassLoader();
    t.setContextClassLoader(loader);
    try {
      Function<Map<String, Object>, Map<String, Object>> f = start(cfg);
      DbState db = tables.isEmpty() ? null : new DbState(loader, url, tables);
      Map<String, List<Map<String, Object>>> start = db == null ? null : db.rows();
      java.time.Instant from = java.time.Instant.now();
      Map<String, Object> raw;
      try {
        Map<String, Object> in = new LinkedHashMap<>(c.input());
        if (!replay.isEmpty()) {
          in.put(ExternalPorts.REPLAY_KEY, replay);
        }
        raw = f.apply(in);
      } catch (RuntimeException e) {
        raw = new LinkedHashMap<>();
        raw.put("errCode", "HARNESS_ERROR");
        raw.put("errMsg", root(e).toString());
      }
      java.time.Instant to = java.time.Instant.now().plus(DbState.SLACK);
      recordWire(raw);
      @SuppressWarnings("unchecked")
      Map<String, Object> out =
          (Map<String, Object>) Canonical.of(raw, from.minus(DbState.SLACK), to);
      Object code = out.get("errCode");
      if (code instanceof String s && s.startsWith("EXCEPTION:")) {
        out.put("errCode", SYSTEM_ERROR);
        out.remove("errMsg");
      }
      if (reply != null && !"HARNESS_ERROR".equals(code)) {
        // 응답 전문 속 시각(본문·필드)도 같은 창으로 가린다(D-032)
        out.put(
            "mci",
            Canonical.of(
                reply.of("0000".equals(code), raw.get("data"), loader),
                from.minus(DbState.SLACK),
                to));
      }
      if (db != null) {
        Map<String, Object> changes = db.changes(start, db.rows(), from);
        if (!changes.isEmpty()) {
          out.put("db", changes);
        }
      }
      return out;
    } finally {
      t.setContextClassLoader(before);
    }
  }

  /** 정상 응답이면 직렬화 모양을 더한다(D-048). */
  private void recordWire(Map<String, Object> raw) {
    if (wire != null && "0000".equals(raw.get("errCode"))) {
      wire.add(raw.get("data"));
    }
  }

  /** 업무 오류(코드 있는 예외)가 아닌 예외. 원본 게이트웨이는 이것을 다시 던져 채널이 시스템 오류로 받는다. */
  static final String SYSTEM_ERROR = "SYSTEM_ERROR";

  @SuppressWarnings("unchecked")
  private Function<Map<String, Object>, Map<String, Object>> start(Map<String, String> cfg) {
    try {
      Class<?> type = Class.forName(probe, true, loader);
      return (Function<Map<String, Object>, Map<String, Object>>)
          type.getConstructor(Map.class, List.class).newInstance(cfg, setupSql);
    } catch (InvocationTargetException e) {
      throw new ProbeException(side + " 실행기를 띄우지 못했다: " + root(e), e.getTargetException());
    } catch (ReflectiveOperationException | LinkageError e) {
      throw new ProbeException(side + " 실행기를 찾지 못했다: " + e, e);
    }
  }

  static Throwable root(Throwable e) {
    Throwable t = e;
    while (t.getCause() != null && t.getCause() != t) {
      t = t.getCause();
    }
    return t;
  }

  @Override
  public void close() throws IOException {
    loader.close();
  }

  /** 실행기(원본 빈 구성·새 코드 컨텍스트)를 못 띄웠다. */
  static final class ProbeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    ProbeException(String message, Throwable cause) {
      super(message, cause);
    }
  }
}
