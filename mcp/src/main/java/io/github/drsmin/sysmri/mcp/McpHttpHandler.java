package io.github.drsmin.sysmri.mcp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Streamable HTTP 한 요청의 처리(FR-46, D-088) — 전송(서버 구현)과 떼어 둔 것(D-089). JDK 서버({@link McpHttpServer})와
 * 웹 서버의 {@code /mcp}(한 프로세스 서버 {@code sysmri server}, FR-73)가 같은 검사·세션·답을 쓴다. 엔드포인트 경로 확인은 부르는 쪽
 * 몫이다.
 */
public final class McpHttpHandler {

  /** 요청 몸통 상한(바이트). */
  static final int MAX_BODY = 4 * 1024 * 1024;

  /** 살아 있는 세션 상한. 넘으면 가장 오래 쓰지 않은 것부터 잊는다. */
  static final int MAX_SESSIONS = 1000;

  static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1");

  /**
   * 답 하나.
   *
   * @param status HTTP 상태
   * @param headers 더 실을 머리(Content-Type 포함)
   * @param body 몸통(null 이면 몸통 없음)
   */
  public record Reply(int status, Map<String, String> headers, String body) {}

  private final McpServer mcp;
  private final McpHttpServer.Options options;
  private final PrintStream log;
  private final Object toolLock = new Object();
  private final SecureRandom random = new SecureRandom();
  private final Map<String, Boolean> sessions =
      new LinkedHashMap<>(16, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
          return size() > MAX_SESSIONS;
        }
      };

  /**
   * @throws IllegalArgumentException 루프백이 아닌 주소에 토큰 없이 묶으려 할 때(get_source 가 원문을 내준다)
   */
  public McpHttpHandler(McpServer mcp, McpHttpServer.Options options, PrintStream log) {
    if (!options.local() && options.token() == null) {
      throw new IllegalArgumentException(
          options.host()
              + " 에 묶으려면 토큰이 필요하다(--token 또는 SYSMRI_MCP_TOKEN) — get_source 가 원문을 내주므로 인증 없이 망에 열지 않는다");
    }
    this.mcp = mcp;
    this.options = options;
    this.log = log;
  }

  /** 설정. */
  public McpHttpServer.Options options() {
    return options;
  }

  /**
   * 요청 하나를 처리한다. 몸통은 끝까지 읽는다.
   *
   * @param method HTTP 메서드
   * @param header 머리 이름(대소문자 무관) → 첫 값, 없으면 null
   * @param body 요청 몸통
   */
  public Reply handle(String method, Function<String, String> header, InputStream body)
      throws IOException {
    String m = method.toUpperCase(Locale.ROOT);
    String origin = header.apply("Origin");
    if (origin != null && !originAllowed(origin)) {
      drain(body);
      return plain(403, "허용하지 않은 Origin: " + origin);
    }
    if (options.token() != null && !authorized(header.apply("Authorization"))) {
      drain(body);
      Reply r = plain(401, "Authorization: Bearer <토큰> 이 필요하다");
      r.headers().put("WWW-Authenticate", "Bearer realm=\"sysmri\"");
      return r;
    }
    String version = header.apply("MCP-Protocol-Version");
    if (version != null && !McpServer.PROTOCOL_VERSIONS.contains(version.trim())) {
      drain(body);
      return plain(
          400,
          "지원하지 않는 MCP-Protocol-Version: " + version + ". 있는 것: " + McpServer.PROTOCOL_VERSIONS);
    }
    return switch (m) {
      case "POST" -> post(header, body);
      case "DELETE" -> delete(header, body);
      default -> {
        drain(body);
        Reply r = plain(405, "이 서버는 POST(메시지)와 DELETE(세션 끝내기)만 받는다 — 서버가 먼저 보내는 SSE 흐름은 없다");
        r.headers().put("Allow", "POST, DELETE");
        yield r;
      }
    };
  }

  /** 몸통 종류·Accept 가 틀리면 그 답, 맞으면 null. */
  private static Reply badMediaType(Function<String, String> header, InputStream in)
      throws IOException {
    String type = header.apply("Content-Type");
    if (type != null && !type.toLowerCase(Locale.ROOT).startsWith("application/json")) {
      drain(in);
      return plain(415, "Content-Type 은 application/json 이어야 한다");
    }
    String accept = header.apply("Accept");
    if (accept != null && !acceptsJson(accept)) {
      drain(in);
      return plain(406, "Accept 에 application/json 이 있어야 한다(이 서버는 JSON 한 덩어리로 답한다)");
    }
    return null;
  }

  /** 세션이 없거나 모르면 그 답, 맞으면 null. */
  private Reply badSession(Function<String, String> header) {
    String session = header.apply(McpHttpServer.SESSION_HEADER);
    if (session == null) {
      return plain(400, McpHttpServer.SESSION_HEADER + " 머리가 필요하다 — initialize 답에서 받은 값을 보낸다");
    }
    if (!known(session)) {
      return plain(404, "모르거나 끝난 세션이다 — initialize 부터 다시 한다");
    }
    return null;
  }

  private Reply post(Function<String, String> header, InputStream in) throws IOException {
    Reply bad = badMediaType(header, in);
    if (bad != null) {
      return bad;
    }
    byte[] body = readLimited(in);
    if (body == null) {
      return plain(413, "요청 몸통이 " + MAX_BODY + " 바이트를 넘는다");
    }
    String text = new String(body, StandardCharsets.UTF_8).strip();
    Object parsed;
    try {
      parsed = Json.parse(text);
    } catch (IllegalArgumentException e) {
      return json(400, mcp.handle(text, log)); // 같은 PARSE_ERROR 답
    }
    boolean initialize =
        parsed instanceof Map<?, ?> p
            && "initialize".equals(p.get("method"))
            && p.get("id") != null;
    Reply noSession = initialize ? null : badSession(header);
    if (noSession != null) {
      return noSession;
    }
    String reply;
    synchronized (toolLock) {
      reply = mcp.handle(text, log);
    }
    if (reply == null) {
      return new Reply(202, new LinkedHashMap<>(), null);
    }
    Reply r = json(200, reply);
    if (initialize && Json.parse(reply) instanceof Map<?, ?> p && p.containsKey("result")) {
      r.headers().put(McpHttpServer.SESSION_HEADER, newSession());
    }
    return r;
  }

  private Reply delete(Function<String, String> header, InputStream in) throws IOException {
    drain(in);
    String session = header.apply(McpHttpServer.SESSION_HEADER);
    if (session == null) {
      return plain(400, McpHttpServer.SESSION_HEADER + " 머리가 필요하다");
    }
    boolean removed;
    synchronized (sessions) {
      removed = sessions.remove(session.trim()) != null;
    }
    if (!removed) {
      return plain(404, "모르거나 이미 끝난 세션이다");
    }
    return new Reply(204, new LinkedHashMap<>(), null);
  }

  private String newSession() {
    byte[] b = new byte[18];
    random.nextBytes(b);
    String id = HexFormat.of().formatHex(b);
    synchronized (sessions) {
      sessions.put(id, Boolean.TRUE);
    }
    return id;
  }

  private boolean known(String session) {
    synchronized (sessions) {
      return sessions.get(session.trim()) != null;
    }
  }

  /** 세션 수(시험용). */
  int sessionCount() {
    synchronized (sessions) {
      return sessions.size();
    }
  }

  private boolean authorized(String header) {
    if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
      return false;
    }
    byte[] given = header.substring(7).trim().getBytes(StandardCharsets.UTF_8);
    return MessageDigest.isEqual(given, options.token().getBytes(StandardCharsets.UTF_8));
  }

  /** localhost 계열(포트 무관)이거나 허용 목록에 그대로 있는 Origin. {@code null} 문자열 Origin(파일 등)은 막는다. */
  boolean originAllowed(String origin) {
    String o = origin.trim().replaceAll("/+$", "").toLowerCase(Locale.ROOT);
    if (options.allowedOrigins().contains(o)) {
      return true;
    }
    try {
      URI u = URI.create(o);
      String host = u.getHost();
      return host != null
          && ("http".equals(u.getScheme()) || "https".equals(u.getScheme()))
          && LOCAL_HOSTS.contains(host);
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static boolean acceptsJson(String accept) {
    String a = accept.toLowerCase(Locale.ROOT);
    return a.contains("application/json") || a.contains("*/*") || a.contains("application/*");
  }

  private static byte[] readLimited(InputStream in) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buf = new byte[8192];
    int n;
    while ((n = in.read(buf)) > 0) {
      if (out.size() + n > MAX_BODY) {
        in.transferTo(OutputStream.nullOutputStream());
        return null;
      }
      out.write(buf, 0, n);
    }
    return out.toByteArray();
  }

  private static void drain(InputStream in) throws IOException {
    in.transferTo(OutputStream.nullOutputStream());
  }

  private static Reply json(int status, String body) {
    Map<String, String> h = new LinkedHashMap<>();
    h.put("Content-Type", "application/json; charset=utf-8");
    return new Reply(status, h, body);
  }

  /** 오류 답({@code {"error": …}}). */
  static Reply plain(int status, String message) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("error", message);
    return json(status, Json.write(m));
  }
}
