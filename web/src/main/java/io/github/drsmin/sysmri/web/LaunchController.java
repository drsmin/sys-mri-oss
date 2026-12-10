package io.github.drsmin.sysmri.web;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 실행 화면(D-139): 폴더 고르기·분석 맡기기·진행·결과 파일. {@code sysmri ui} 로 띄웠을 때만 켜진다. 이 컴퓨터의 폴더를 보여 주고 프로그램을 돌리는
 * 화면이라 루프백 주소로 온 요청만 받는다(Host 머리도 루프백이어야 — DNS 리바인딩 막기). 쓰기는 같은 출처 화면({@code X-Sysmri-Write})만.
 */
@RestController
@RequestMapping("/api/launch")
class LaunchController {

  /** 켜졌으면 실행기, 꺼졌으면 null(빈은 null 일 수 없다). */
  record Access(Launcher launcher) {}

  private static final Set<String> LOOPBACK_HOSTS = Set.of("127.0.0.1", "localhost", "[::1]");

  private final Access access;

  LaunchController(Access access) {
    this.access = access;
  }

  @GetMapping("/state")
  ResponseEntity<Map<String, Object>> state(HttpServletRequest req) {
    if (access.launcher() == null) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("enabled", false);
      m.put("hint", "실행 화면은 sysmri ui(반입본은 start.cmd 를 인자 없이)로 띄웠을 때만 쓴다");
      return ResponseEntity.ok(m);
    }
    String refused = local(req);
    if (refused != null) {
      return error(HttpStatus.FORBIDDEN, refused);
    }
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("enabled", true);
    m.putAll(access.launcher().state());
    return ResponseEntity.ok(m);
  }

  @GetMapping("/browse")
  ResponseEntity<Map<String, Object>> browse(
      @RequestParam(required = false) String path, HttpServletRequest req) {
    return call(req, false, () -> access.launcher().browse(path));
  }

  @PostMapping("/runs")
  ResponseEntity<Map<String, Object>> submit(
      @RequestBody(required = false) Map<String, Object> body, HttpServletRequest req) {
    ResponseEntity<Map<String, Object>> r =
        call(req, true, () -> access.launcher().submit(body == null ? Map.of() : body));
    return r.getStatusCode().value() < 300
        ? ResponseEntity.status(HttpStatus.ACCEPTED).body(r.getBody())
        : r;
  }

  @GetMapping("/runs/{id}")
  ResponseEntity<Map<String, Object>> job(@PathVariable String id, HttpServletRequest req) {
    return call(req, false, () -> found(access.launcher().job(id), id));
  }

  @PostMapping("/runs/{id}/cancel")
  ResponseEntity<Map<String, Object>> cancel(@PathVariable String id, HttpServletRequest req) {
    return call(req, true, () -> found(access.launcher().cancel(id), id));
  }

  @PostMapping("/open-folder")
  ResponseEntity<Map<String, Object>> openFolder(
      @RequestBody(required = false) Map<String, Object> body, HttpServletRequest req) {
    return call(
        req,
        true,
        () -> {
          access.launcher().openFolder(body == null ? null : (String) body.get("system"));
          return Map.of("ok", true);
        });
  }

  /** 결과 파일 내려받기. */
  @GetMapping("/file")
  ResponseEntity<byte[]> file(
      @RequestParam String system, @RequestParam String name, HttpServletRequest req)
      throws IOException {
    if (access.launcher() == null || local(req) != null) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }
    Path f = access.launcher().file(system, name);
    if (f == null || !Files.isRegularFile(f)) {
      return ResponseEntity.notFound().build();
    }
    String fn = f.getFileName().toString();
    return ResponseEntity.ok()
        .contentType(type(fn))
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            "attachment; filename*=UTF-8''"
                + URLEncoder.encode(fn, StandardCharsets.UTF_8).replace("+", "%20"))
        .header(HttpHeaders.CACHE_CONTROL, "no-store")
        .body(Files.readAllBytes(f));
  }

  private static MediaType type(String fn) {
    String n = fn.toLowerCase(java.util.Locale.ROOT);
    if (n.endsWith(".pdf")) {
      return MediaType.APPLICATION_PDF;
    }
    if (n.endsWith(".html")) {
      return MediaType.TEXT_HTML;
    }
    if (n.endsWith(".md") || n.endsWith(".txt")) {
      return new MediaType("text", "plain", StandardCharsets.UTF_8);
    }
    return MediaType.APPLICATION_OCTET_STREAM;
  }

  @FunctionalInterface
  private interface Call {
    Map<String, Object> run() throws IOException;
  }

  private ResponseEntity<Map<String, Object>> call(HttpServletRequest req, boolean write, Call c) {
    if (access.launcher() == null) {
      return error(HttpStatus.FORBIDDEN, "실행 화면이 꺼져 있다 — sysmri ui 로 띄운다");
    }
    String refused = local(req);
    if (refused == null && write) {
      refused = ExceptionController.sameOrigin(req);
    }
    if (refused != null) {
      return error(HttpStatus.FORBIDDEN, refused);
    }
    try {
      return ResponseEntity.ok(c.run());
    } catch (NotFound e) {
      return error(HttpStatus.NOT_FOUND, e.getMessage());
    } catch (IllegalArgumentException e) {
      return error(HttpStatus.BAD_REQUEST, e.getMessage());
    } catch (IllegalStateException e) {
      return error(HttpStatus.CONFLICT, e.getMessage());
    } catch (IOException e) {
      return error(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
    }
  }

  private static final class NotFound extends RuntimeException {
    private static final long serialVersionUID = 1L;

    NotFound(String m) {
      super(m);
    }
  }

  private static Map<String, Object> found(Map<String, Object> m, String id) {
    if (m == null) {
      throw new NotFound("그런 작업이 없다: " + id);
    }
    return m;
  }

  /** 이 컴퓨터에서 온 요청인가. 아니면 거절 이유. */
  static String local(HttpServletRequest req) {
    String remote = req.getRemoteAddr();
    boolean loop =
        remote != null
            && (remote.startsWith("127.")
                || remote.equals("::1")
                || remote.equals("0:0:0:0:0:0:0:1"));
    if (!loop) {
      return "실행 화면은 이 컴퓨터(127.0.0.1)에서만 쓴다";
    }
    String host = req.getHeader("Host");
    if (host != null) {
      String h =
          host.startsWith("[") ? host.substring(0, host.indexOf(']') + 1) : host.split(":")[0];
      if (!LOOPBACK_HOSTS.contains(h.toLowerCase(java.util.Locale.ROOT))) {
        return "실행 화면은 http://127.0.0.1:<포트>/ 주소로 연다(Host " + host + ")";
      }
    }
    return null;
  }

  private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("error", message);
    return ResponseEntity.status(status).body(m);
  }
}
