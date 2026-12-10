package io.github.drsmin.sysmri.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 내장 계정 파일(FR-76, D-090). 한 줄에 {@code 아이디 역할 해시}(공백·탭으로 나눔), {@code #} 은 주석, 첫 주석 줄에 {@code #
 * format = sysmri-users/1}. 넷째 칸은 볼 수 있는 시스템 쉼표 목록(D-091, 없거나 {@code *} 면 모두). 해시 칸이 {@code -} 면
 * 비밀번호 로그인은 막고 SSO(신뢰 프록시 머리)로만 들어온 사람의 역할만 정한다. 서버는 파일이 바뀌면 다음 로그인 때 다시 읽는다(재시작 없이 사람을 더하고 뺀다). 틀린
 * 줄이 있으면 파일:줄로 알리고 앞서 읽은 목록을 쓴다.
 */
public final class UserFile {

  /** 형식 이름. */
  public static final String FORMAT = "sysmri-users/1";

  private static final Pattern ID = Pattern.compile("[A-Za-z0-9._@-]{1,64}");

  private static final Pattern SYSTEM = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");

  /** 한 사람. hash 가 null 이면 비밀번호 로그인 없음. systems 는 볼 수 있는 시스템(D-091), null 이면 모두. */
  public record User(String id, WebAuth.Role role, String hash, Set<String> systems) {
    public User {
      systems = systems == null ? null : Set.copyOf(systems);
    }

    /** 모든 시스템을 보는 사람. */
    public User(String id, WebAuth.Role role, String hash) {
      this(id, role, hash, null);
    }

    /** 그 시스템을 볼 수 있나. */
    public boolean sees(String system) {
      return systems == null || systems.contains(system);
    }
  }

  private final Path file;
  private Map<String, User> users = Map.of();
  private FileTime stamp;
  private long size = -1;
  private String error;

  /** 읽는다. 처음부터 틀리면 IllegalArgumentException(서버를 띄우지 않는다). */
  public UserFile(Path file) throws IOException {
    this.file = file;
    if (!Files.isRegularFile(file)) {
      throw new IllegalArgumentException(
          "계정 파일이 없다: "
              + file
              + " — sysmri users add --users "
              + file
              + " --id <아이디> --role editor 로 만든다");
    }
    refresh();
    if (error != null) {
      throw new IllegalArgumentException(error);
    }
  }

  /** 파일이 바뀌었으면 다시 읽는다. */
  public synchronized void refresh() throws IOException {
    FileTime t = Files.getLastModifiedTime(file);
    long s = Files.size(file);
    if (t.equals(stamp) && s == size) {
      return;
    }
    stamp = t;
    size = s;
    try {
      users = parse(file, Files.readAllLines(file, StandardCharsets.UTF_8));
      error = null;
    } catch (IllegalArgumentException e) {
      error = e.getMessage();
    }
  }

  /** 아이디(대소문자 그대로)로 찾는다. */
  public synchronized User find(String id) {
    return id == null ? null : users.get(id);
  }

  /** 마지막으로 다시 읽을 때 난 오류(없으면 null). */
  public synchronized String error() {
    return error;
  }

  /** 사람 수. */
  public synchronized int size() {
    return users.size();
  }

  public Path path() {
    return file;
  }

  static Map<String, User> parse(Path file, List<String> lines) {
    Map<String, User> m = new LinkedHashMap<>();
    for (int i = 0; i < lines.size(); i++) {
      String l = lines.get(i).strip();
      if (l.isEmpty() || l.startsWith("#")) {
        continue;
      }
      User u = line(file + ":" + (i + 1), l);
      if (m.putIfAbsent(u.id(), u) != null) {
        throw new IllegalArgumentException(file + ":" + (i + 1) + ": 아이디가 두 번 나온다: " + u.id());
      }
    }
    return Map.copyOf(m);
  }

  private static User line(String where, String l) {
    String[] p = l.split("\\s+");
    if (p.length != 3 && p.length != 4) {
      throw new IllegalArgumentException(
          where + ": 아이디 역할 해시 [시스템,…] 세·네 칸이다(칸 " + p.length + "개)");
    }
    Set<String> systems;
    try {
      systems = p.length == 4 ? systems(p[3]) : null;
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
    }
    if (!ID.matcher(p[0]).matches()) {
      throw new IllegalArgumentException(where + ": 아이디는 영문·숫자·._@- 64자까지: " + p[0]);
    }
    WebAuth.Role role;
    try {
      role = WebAuth.Role.of(p[1]);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
    }
    if ("-".equals(p[2])) {
      return new User(p[0], role, null, systems);
    }
    String bad = Passwords.malformed(p[2]);
    if (bad != null) {
      throw new IllegalArgumentException(where + ": " + bad);
    }
    return new User(p[0], role, p[2], systems);
  }

  /** 시스템 칸({@code a,b} 또는 {@code *}). {@code *} 면 null(모두). */
  public static Set<String> systems(String cell) {
    if (cell == null || cell.isBlank() || "*".equals(cell.strip())) {
      return null;
    }
    Set<String> s = new LinkedHashSet<>();
    for (String x : cell.split(",")) {
      String id = x.strip();
      if (id.isEmpty()) {
        continue;
      }
      if (!SYSTEM.matcher(id).matches()) {
        throw new IllegalArgumentException("시스템 id 는 영숫자로 시작하고 영숫자·._- 만 쓴다: " + id);
      }
      s.add(id);
    }
    if (s.isEmpty()) {
      throw new IllegalArgumentException("시스템 칸이 비었다(모두면 *)");
    }
    return s;
  }

  /** 아이디가 쓸 수 있는 모양인가. */
  public static boolean validId(String id) {
    return id != null && ID.matcher(id).matches();
  }

  /**
   * 사람 하나를 더하거나 바꾼다(같은 아이디 줄을 갈아 끼우고 나머지 줄·주석은 그대로). 파일이 없으면 형식 줄과 함께 만든다. 임시 파일에 쓰고 옮긴다 — 새 파일은
   * 주인만 읽고 쓰게(POSIX).
   *
   * @return true 면 새로 더함, false 면 바꿈
   */
  public static boolean upsert(Path file, User user) throws IOException {
    List<String> lines =
        Files.exists(file)
            ? new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8))
            : new ArrayList<>(
                List.of(
                    "# format = " + FORMAT,
                    "# 아이디 역할(viewer|editor) 해시(- 면 SSO 전용) [볼 시스템 쉼표 목록, 없으면 모두]"));
    parse(file, lines);
    String row =
        user.id()
            + "\t"
            + user.role().key()
            + "\t"
            + (user.hash() == null ? "-" : user.hash())
            + (user.systems() == null ? "" : "\t" + String.join(",", sorted(user.systems())));
    int at = indexOf(lines, user.id());
    if (at >= 0) {
      lines.set(at, row);
    } else {
      lines.add(row);
    }
    write(file, lines);
    return at < 0;
  }

  /** 사람 하나를 뺀다. 없으면 false. */
  public static boolean remove(Path file, String id) throws IOException {
    List<String> lines = new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8));
    int at = indexOf(lines, id);
    if (at < 0) {
      return false;
    }
    lines.remove(at);
    write(file, lines);
    return true;
  }

  private static List<String> sorted(Set<String> s) {
    return s.stream().sorted().toList();
  }

  private static int indexOf(List<String> lines, String id) {
    for (int i = 0; i < lines.size(); i++) {
      String l = lines.get(i).strip();
      if (!l.startsWith("#") && l.split("\\s+")[0].equals(id)) {
        return i;
      }
    }
    return -1;
  }

  private static void write(Path file, List<String> lines) throws IOException {
    Path dir = file.toAbsolutePath().getParent();
    Path tmp = Files.createTempFile(dir, ".sysmri-users-", ".tmp");
    try {
      try {
        Files.setPosixFilePermissions(
            tmp,
            Files.exists(file)
                ? Files.getPosixFilePermissions(file)
                : PosixFilePermissions.fromString("rw-------"));
      } catch (UnsupportedOperationException e) {
        // POSIX 가 아닌 파일 시스템(Windows)은 폴더 권한을 따른다
      }
      Files.writeString(tmp, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
      Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } finally {
      Files.deleteIfExists(tmp);
    }
  }
}
