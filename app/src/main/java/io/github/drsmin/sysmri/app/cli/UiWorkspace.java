package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.mcp.Json;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 실행 화면(D-139)의 작업 폴더: 시스템마다 하위 폴더 하나({@code <작업 폴더>/<시스템>/}) — 스냅샷 {@code <시스템>.db}·마지막 실행 {@code
 * run.json}·결과 {@code results/<스냅샷>/}(파일 이름은 영문 — 리눅스 C 로캘에서도 열린다). 작업 폴더 바로 밑 {@code
 * launcher.json} 에 최근 소스 경로와 지난 선택(LLM 키는 빼고)을 둔다. 화면 상태는 모두 이 폴더에서 다시 읽으므로 프로그램을 다시 띄워도 이어진다.
 */
final class UiWorkspace {

  static final String RUN_FILE = "run.json";
  static final String SETTINGS_FILE = "launcher.json";
  static final String RESULTS_DIR = "results";
  private static final int RECENT = 10;
  private static final int MAX_LIST = 500;

  private final Path root;

  UiWorkspace(Path root) throws IOException {
    this.root = root.toAbsolutePath().normalize();
    Files.createDirectories(this.root);
  }

  Path root() {
    return root;
  }

  /** 시스템 폴더(없으면 만들지 않는다). */
  Path systemDir(String id) {
    return root.resolve(id);
  }

  Path db(String id) {
    return systemDir(id).resolve(id + ".db");
  }

  Path resultsDir(String id, String snapshot) {
    return systemDir(id).resolve(RESULTS_DIR).resolve(snapshot);
  }

  /** 저장해 둔 실행 기록들(마친 시각 순 — 마지막이 가장 최근). 깨진 파일은 건너뛴다. */
  List<Map<String, Object>> runs() throws IOException {
    List<Map<String, Object>> l = new ArrayList<>();
    try (DirectoryStream<Path> ds = Files.newDirectoryStream(root)) {
      for (Path d : ds) {
        Map<String, Object> r = readJson(d.resolve(RUN_FILE));
        if (r != null && r.get("id") instanceof String) {
          l.add(r);
        }
      }
    }
    l.sort(Comparator.comparing(r -> String.valueOf(r.getOrDefault("finished", ""))));
    return l;
  }

  Map<String, Object> run(String id) throws IOException {
    return readJson(systemDir(id).resolve(RUN_FILE));
  }

  void saveRun(String id, Map<String, Object> run) throws IOException {
    Files.createDirectories(systemDir(id));
    writeJson(systemDir(id).resolve(RUN_FILE), run);
  }

  /** 최근 소스 경로·지난 선택. */
  Map<String, Object> settings() throws IOException {
    Map<String, Object> s = readJson(root.resolve(SETTINGS_FILE));
    return s == null ? new LinkedHashMap<>() : s;
  }

  /** 소스 경로를 최근 목록 맨 앞에 올리고 지난 선택을 적는다. */
  synchronized void remember(String src, Map<String, Object> choice) throws IOException {
    Map<String, Object> s = settings();
    List<Object> recent = new ArrayList<>();
    recent.add(src);
    if (s.get("recent") instanceof List<?> old) {
      for (Object o : old) {
        if (!src.equals(o) && recent.size() < RECENT) {
          recent.add(o);
        }
      }
    }
    s.put("recent", recent);
    s.put("last", choice);
    writeJson(root.resolve(SETTINGS_FILE), s);
  }

  /** 시스템 결과 폴더의 파일들(최근 스냅샷 것). */
  static List<Map<String, Object>> files(Path dir) throws IOException {
    List<Map<String, Object>> l = new ArrayList<>();
    if (!Files.isDirectory(dir)) {
      return l;
    }
    try (Stream<Path> s = Files.list(dir)) {
      for (Path f : s.filter(Files::isRegularFile).sorted().toList()) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", f.getFileName().toString());
        m.put("size", Files.size(f));
        l.add(m);
      }
    }
    return l;
  }

  /** 폴더 하나의 하위 폴더·파일(숨김 빼고). path 가 비면 드라이브·홈·작업 폴더. */
  Map<String, Object> browse(String path, List<String> extra) throws IOException {
    Map<String, Object> m = new LinkedHashMap<>();
    if (path == null || path.isBlank()) {
      List<Map<String, Object>> places = new ArrayList<>();
      for (File r : File.listRoots()) {
        places.add(entry(r.toPath(), r.getPath(), "drive"));
      }
      places.add(entry(Path.of(System.getProperty("user.home")), null, "home"));
      for (String e : extra) {
        if (e != null && Files.isDirectory(Path.of(e))) {
          places.add(entry(Path.of(e), null, "place"));
        }
      }
      m.put("path", "");
      m.put("entries", places);
      return m;
    }
    Path dir = Path.of(path.strip()).toAbsolutePath().normalize();
    if (!Files.isDirectory(dir)) {
      throw new IllegalArgumentException("폴더가 아니다: " + dir);
    }
    m.put("path", dir.toString());
    m.put("parent", dir.getParent() == null ? "" : dir.getParent().toString());
    m.put("git", Files.exists(dir.resolve(".git")));
    m.put("entries", list(dir, m));
    return m;
  }

  private static List<Map<String, Object>> list(Path dir, Map<String, Object> out)
      throws IOException {
    List<Path> dirs = new ArrayList<>();
    List<Path> files = new ArrayList<>();
    try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
      for (Path p : ds) {
        String n = p.getFileName().toString();
        if (n.startsWith(".") || n.startsWith("$")) {
          continue;
        }
        (Files.isDirectory(p) ? dirs : files).add(p);
      }
    } catch (java.nio.file.AccessDeniedException e) {
      out.put("denied", true);
    }
    Comparator<Path> byName =
        Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT));
    dirs.sort(byName);
    files.sort(byName);
    List<Map<String, Object>> l = new ArrayList<>();
    for (Path d : dirs) {
      l.add(entry(d, null, Files.exists(d.resolve(".git")) ? "git" : "dir"));
    }
    for (Path f : files) {
      l.add(entry(f, null, "file"));
    }
    if (l.size() > MAX_LIST) {
      out.put("truncated", true);
      return l.subList(0, MAX_LIST);
    }
    return l;
  }

  private static Map<String, Object> entry(Path p, String label, String kind) {
    Map<String, Object> m = new LinkedHashMap<>();
    Path name = p.getFileName();
    m.put("name", label != null ? label : name == null ? p.toString() : name.toString());
    m.put("path", p.toString());
    m.put("kind", kind);
    return m;
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> readJson(Path f) throws IOException {
    if (!Files.isRegularFile(f)) {
      return null;
    }
    try {
      Object o = Json.parse(Files.readString(f, StandardCharsets.UTF_8));
      return o instanceof Map<?, ?> ? (Map<String, Object>) o : null;
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  static void writeJson(Path f, Map<String, Object> m) throws IOException {
    Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
    Files.writeString(tmp, Json.write(m), StandardCharsets.UTF_8);
    Files.move(
        tmp,
        f,
        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
  }
}
