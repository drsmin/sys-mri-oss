package io.github.drsmin.sysmri.core.contrib;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 같은 사람 묶기(D-127). git 이 이미 {@code .mailmap} 을 적용한 이름·메일을 받아, 같은 메일(대소문자 무시)이나 같은 이름(공백·점 무시)이면 한
 * 사람으로 잇는다. 사람이 쓴 별칭 표({@code --authors}, {@code sysmri-authors/1}: {@code 별칭(메일·이름) = 대표 이름})가 그
 * 위에 얹힌다. 흔한 공용 이름(root·admin…)은 이름으로 잇지 않는다.
 */
public final class ContribAuthors {

  public static final String FORMAT = "sysmri-authors/1";

  private static final java.util.Set<String> COMMON =
      java.util.Set.of(
          "root",
          "admin",
          "administrator",
          "user",
          "unknown",
          "dev",
          "developer",
          "test",
          "jenkins");

  private final Map<String, String> alias;
  private final Map<String, String> parent = new HashMap<>();

  private ContribAuthors(Map<String, String> alias) {
    this.alias = alias;
  }

  /** 별칭 표 없이. */
  public static ContribAuthors none() {
    return new ContribAuthors(Map.of());
  }

  /** 두 별칭 표를 합친 새 표(묶음 상태는 새로 시작). 같은 별칭이면 {@code more} 가 이긴다. */
  public ContribAuthors plus(ContribAuthors more) {
    Map<String, String> m = new TreeMap<>(alias);
    m.putAll(more.alias);
    return new ContribAuthors(m);
  }

  /** 헤더 없이 '별칭 = 대표 이름' 줄만 받은 글(웹 입력). 비면 빈 표. */
  public static ContribAuthors lines(String text) {
    if (text == null || text.isBlank()) {
      return none();
    }
    return read("# " + FORMAT + "\n" + text, "별칭 입력");
  }

  public boolean hasAliases() {
    return !alias.isEmpty();
  }

  /** 별칭 표 읽기. 머리·{@code =} 없는 줄·빈 값은 파일:줄 과 함께 거절한다. */
  public static ContribAuthors read(String text, String where) {
    Map<String, String> m = new TreeMap<>();
    String[] lines = text.split("\r?\n");
    if (lines.length == 0 || !lines[0].strip().equals("# " + FORMAT)) {
      throw new IllegalArgumentException(where + ":1 별칭 표 머리가 '# " + FORMAT + "' 가 아니다");
    }
    for (int i = 1; i < lines.length; i++) {
      String l = lines[i].strip();
      if (l.isEmpty() || l.startsWith("#")) {
        continue;
      }
      int eq = l.indexOf('=');
      String k = eq < 0 ? "" : l.substring(0, eq).strip();
      String v = eq < 0 ? "" : l.substring(eq + 1).strip();
      if (k.isEmpty() || v.isEmpty()) {
        throw new IllegalArgumentException(where + ":" + (i + 1) + " '별칭 = 대표 이름' 꼴이 아니다: " + l);
      }
      m.put(key(k), v);
    }
    return new ContribAuthors(m);
  }

  public static ContribAuthors load(List<Path> files) throws IOException {
    Map<String, String> m = new TreeMap<>();
    for (Path f : files) {
      m.putAll(read(Files.readString(f, StandardCharsets.UTF_8), f.getFileName().toString()).alias);
    }
    return new ContribAuthors(m);
  }

  /** 별칭 표 키: 메일이면 소문자 메일, 아니면 이름 정규형. */
  private static String key(String s) {
    return s.contains("@") ? "e:" + s.toLowerCase(Locale.ROOT) : "n:" + norm(s);
  }

  static String norm(String name) {
    return name.toLowerCase(Locale.ROOT).replaceAll("[\\s._-]+", "");
  }

  private String find(String k) {
    parent.putIfAbsent(k, k);
    String p = parent.get(k);
    if (!p.equals(k)) {
      p = find(p);
      parent.put(k, p);
    }
    return p;
  }

  private void union(String a, String b) {
    String ra = find(a);
    String rb = find(b);
    if (!ra.equals(rb)) {
      // 정렬 순 앞이 뿌리 — 같은 입력이면 같은 묶음
      if (ra.compareTo(rb) < 0) {
        parent.put(rb, ra);
      } else {
        parent.put(ra, rb);
      }
    }
  }

  /** (이름, 메일) 하나를 본다. 다 본 뒤 {@link #id} 로 묶음을 묻는다. */
  void see(String name, String email) {
    String e = "e:" + email.toLowerCase(Locale.ROOT);
    String n = "n:" + norm(name);
    find(e);
    boolean common = COMMON.contains(norm(name)) || norm(name).isEmpty();
    if (!common) {
      union(e, n);
    }
    String a = alias.get(e);
    if (a == null && !common) {
      a = alias.get(n);
    }
    if (a != null) {
      union(e, "a:" + norm(a));
      if (!COMMON.contains(norm(a)) && !norm(a).isEmpty()) {
        union("a:" + norm(a), "n:" + norm(a)); // 대표 이름이 이미 있는 사람의 git 이름이면 그 사람에 합친다(D-138)
      }
    }
  }

  /** 묶음 id(같은 사람이면 같은 값). */
  String id(String name, String email) {
    return find("e:" + email.toLowerCase(Locale.ROOT));
  }

  /** 별칭 표가 정한 대표 이름(없으면 null). */
  String aliasName(String name, String email) {
    String a = alias.get("e:" + email.toLowerCase(Locale.ROOT));
    return a != null ? a : alias.get("n:" + norm(name));
  }
}
