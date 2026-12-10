package io.github.drsmin.sysmri.core.vuln;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 은행이 검토 후 받아들인 취약점 목록(예외·허용 목록, D-070). 사람이 쓰고 읽는 탭 구분 텍스트 {@value #FORMAT}: 칸 {@code 공지 대상 만료일
 * 승인자 사유}. 공지 = CVE·GHSA 번호(별칭 어느 것이든), 대상 = {@code *} · {@code Maven:group:artifact} · {@code
 * npm:이름} 뒤에 {@code @버전} 을 붙이면 그 버전만, 맨 뒤에 {@code [모듈,모듈]} 을 붙이면 그 모듈(경로 앞부분) 근거만(D-080). 만료일이 지나면
 * 예외가 풀려 다시 보이고 "예외 만료"로 표시된다. 다섯 칸은 모두 필수다 (감사 때 누가 왜 언제까지 받아들였는지가 남아야 한다).
 */
public final class VulnExceptions {

  /** 형식 머리말 값. */
  public static final String FORMAT = "sysmri-vuln-exceptions/1";

  /** 만료 임박으로 보이는 남은 날수 기본값(결과서 기준 파일 {@code vuln.expiring.days} 로 바꾼다, D-080). */
  public static final int SOON_DAYS = 30;

  /** 루트 모듈(폴더 없는 파일)을 가리키는 이름. */
  public static final Set<String> ROOT_MODULES = Set.of(".", "(루트)");

  /**
   * 예외 한 줄.
   *
   * @param id 공지 번호(CVE·GHSA)
   * @param target 대상({@code *}·좌표·좌표@버전, 뒤에 {@code [모듈,…]} 이면 그 모듈만) — 파일에 적힌 그대로
   * @param expires 만료일(그날까지 유효)
   * @param approver 승인자
   * @param reason 사유
   * @param location 이 줄의 파일:줄
   */
  public record Entry(
      String id,
      String target,
      LocalDate expires,
      String approver,
      String reason,
      String location) {

    boolean matches(VulnMatch m, String location) {
      Advisory a = m.advisory();
      boolean idHit =
          a.id().equalsIgnoreCase(id) || a.aliases().stream().anyMatch(x -> x.equalsIgnoreCase(id));
      return idHit && targetMatches(m.coord(), m.version()) && inModules(location);
    }

    private boolean targetMatches(String coord, String version) {
      String t = coordTarget();
      if (t.equals("*")) {
        return true;
      }
      int at = t.lastIndexOf('@');
      String c = at > 0 ? t.substring(0, at) : t;
      String v = at > 0 ? t.substring(at + 1) : "*";
      if (!v.equals("*") && !v.equals(version)) {
        return false;
      }
      return sameCoord(c, coord);
    }

    /** 모듈 범위가 없으면 어디서나, 있으면 근거 파일이 그 모듈(경로 앞부분) 안일 때만. 위치를 모르면 범위 있는 줄은 맞지 않는다. */
    private boolean inModules(String location) {
      List<String> ms = modules();
      if (ms.isEmpty()) {
        return true;
      }
      if (location == null || location.isBlank()) {
        return false;
      }
      String file = location.strip().replaceFirst(":\\d+$", "");
      return ms.stream().anyMatch(mod -> inModule(file, mod));
    }

    /** 좌표 부분({@code *}·좌표·좌표@버전, 모듈 범위를 뺀 것). */
    public String coordTarget() {
      int b = target.indexOf('[');
      return b < 0 ? target : target.substring(0, b).strip();
    }

    /** 모듈 범위(없으면 빈 목록 = 모든 모듈). */
    public List<String> modules() {
      return scope(target);
    }

    /** 이 줄이 얼마나 좁은가(좁은 것을 먼저 고른다). */
    int specificity() {
      String t = coordTarget();
      int base = t.equals("*") ? 0 : t.lastIndexOf('@') > 0 ? 2 : 1;
      // 모듈을 좁힌 줄은 좌표가 넓어도 먼저 — 그 자리를 따로 검토했다는 뜻이다
      return modules().isEmpty() ? base : base + 3;
    }
  }

  /** 예외 상태. */
  public enum State {
    /** 유효 — 가린다. */
    ACTIVE,
    /** 만료 — 다시 보인다. */
    EXPIRED
  }

  /**
   * 근거 하나에 붙은 예외.
   *
   * @param entry 예외 줄
   * @param state 유효·만료
   * @param daysLeft 만료까지 남은 날(만료면 음수)
   * @param soonDays 만료 임박으로 보는 남은 날수
   */
  public record Applied(Entry entry, State state, long daysLeft, int soonDays) {

    /** 지금 가리는가. */
    public boolean active() {
      return state == State.ACTIVE;
    }

    /** 유효하지만 {@code soonDays}일 안에 만료(기본 {@value #SOON_DAYS}). */
    public boolean expiresSoon() {
      return active() && daysLeft <= soonDays;
    }
  }

  private final List<Entry> entries;
  private final LocalDate today;
  private final int soonDays;

  private VulnExceptions(List<Entry> entries, LocalDate today, int soonDays) {
    this.entries = List.copyOf(entries);
    this.today = today;
    this.soonDays = soonDays;
  }

  private VulnExceptions(List<Entry> entries, LocalDate today) {
    this(entries, today, SOON_DAYS);
  }

  /** 만료 임박으로 볼 남은 날수를 바꾼 같은 목록(D-080). */
  public VulnExceptions withSoonDays(int days) {
    if (days < 0) {
      throw new IllegalArgumentException("만료 임박 날수는 0 이상: " + days);
    }
    return days == soonDays ? this : new VulnExceptions(entries, today, days);
  }

  /** 만료 임박으로 보는 남은 날수. */
  public int soonDays() {
    return soonDays;
  }

  /** 빈 목록. */
  public static VulnExceptions empty() {
    return new VulnExceptions(List.of(), LocalDate.now());
  }

  /** 파일들(만료 판정 기준일 {@code today}). */
  public static VulnExceptions load(List<Path> files, LocalDate today) throws IOException {
    List<Entry> all = new ArrayList<>();
    for (Path p : files) {
      all.addAll(parse(Files.readString(p, StandardCharsets.UTF_8), p.toString(), today).entries);
    }
    return new VulnExceptions(all, today);
  }

  /** 문자열 하나. */
  public static VulnExceptions parse(String text, String source, LocalDate today) {
    List<Entry> out = new ArrayList<>();
    int no = 0;
    for (String line : text.split("\r?\n", -1)) {
      no++;
      String t = line.strip();
      if (t.isEmpty()) {
        continue;
      }
      if (t.startsWith("#")) {
        String c = t.substring(1).strip();
        if (c.startsWith("format") && c.contains("=")) {
          String f = c.substring(c.indexOf('=') + 1).strip();
          if (!f.equals(FORMAT)) {
            throw new IllegalArgumentException(
                source + ":" + no + " 모르는 형식 " + f + "(" + FORMAT + " 이어야)");
          }
        }
        continue;
      }
      String where = source + ":" + no;
      String[] f = line.split("\t", 5);
      if (f.length < 5 || List.of(f).stream().anyMatch(String::isBlank)) {
        throw new IllegalArgumentException(where + " 다섯 칸(공지 대상 만료일 승인자 사유)이 모두 있어야 한다 — 탭으로 나눈다");
      }
      LocalDate expires;
      try {
        expires = LocalDate.parse(f[2].strip());
      } catch (DateTimeParseException e) {
        throw new IllegalArgumentException(where + " 만료일은 yyyy-MM-dd: " + f[2].strip(), e);
      }
      String target = f[1].strip();
      try {
        checkTarget(target);
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException(where + " " + e.getMessage(), e);
      }
      out.add(
          new Entry(
              f[0].strip(),
              target,
              expires,
              f[3].strip(),
              f[4].strip().replaceAll("\\s+", " "),
              where));
    }
    return new VulnExceptions(out, today);
  }

  /** 위치를 모를 때(모듈 범위가 있는 줄은 맞지 않는다). */
  public Optional<Applied> find(VulnMatch m) {
    return find(m, null);
  }

  /** 근거 위치({@code 파일:줄})에서 맞은 공지에 붙는 예외. 유효한 것을 먼저, 그 안에서 좁은 대상(모듈 범위가 가장 좁다)·늦은 만료일 순. 없으면 빈 값. */
  public Optional<Applied> find(VulnMatch m, String location) {
    return entries.stream()
        .filter(e -> e.matches(m, location))
        .map(this::applied)
        .min(
            Comparator.comparing((Applied a) -> a.state() == State.ACTIVE ? 0 : 1)
                .thenComparing(a -> -a.entry().specificity())
                .thenComparing(a -> a.entry().expires(), Comparator.reverseOrder()));
  }

  private Applied applied(Entry e) {
    long left = ChronoUnit.DAYS.between(today, e.expires());
    return new Applied(e, left >= 0 ? State.ACTIVE : State.EXPIRED, left, soonDays);
  }

  /** 줄 전부(파일 순). */
  public List<Entry> entries() {
    return entries;
  }

  /** 만료 판정 기준일. */
  public LocalDate today() {
    return today;
  }

  /** 비었나. */
  public boolean isEmpty() {
    return entries.isEmpty();
  }

  /** 줄 하나가 그 위치에서 맞은 공지에 맞나. */
  public boolean matches(Entry e, VulnMatch m, String location) {
    return e.matches(m, location);
  }

  /**
   * 대상 칸 검사(파일 읽기·웹 쓰기 공용): {@code *} 또는 좌표, 뒤에 {@code @버전}, 맨 뒤에 {@code [모듈,…]}. 모듈 이름에는 빈칸·쉼표·괄호가
   * 없어야 한다.
   *
   * @throws IllegalArgumentException 무엇이 틀렸는지
   */
  public static void checkTarget(String target) {
    String t = target.strip();
    int b = t.indexOf('[');
    String c = b < 0 ? t : t.substring(0, b).strip();
    if (b >= 0) {
      if (!t.endsWith("]") || t.indexOf('[', b + 1) >= 0) {
        throw new IllegalArgumentException("모듈 범위는 대상 맨 뒤에 [모듈,모듈] 하나로 적는다: " + t);
      }
      String inner = t.substring(b + 1, t.length() - 1);
      List<String> ms = scope(t);
      if (ms.isEmpty() || ms.size() != inner.split(",", -1).length) {
        throw new IllegalArgumentException("모듈 범위에 빈 이름이 있다: " + t);
      }
      for (String m : ms) {
        if (m.chars().anyMatch(ch -> Character.isWhitespace(ch) || "[]".indexOf(ch) >= 0)) {
          throw new IllegalArgumentException("모듈 이름에 빈칸·괄호를 넣을 수 없다: " + m);
        }
      }
    }
    if (!c.equals("*") && !c.contains(":")) {
      throw new IllegalArgumentException(
          "대상은 * 또는 좌표(Maven:group:artifact·npm:이름[@버전]), 뒤에 [모듈] 이면 그 모듈만: " + t);
    }
  }

  /** 대상 칸의 모듈 범위. 없으면 빈 목록. 끝 {@code /} 는 뗀다. */
  static List<String> scope(String target) {
    int b = target.indexOf('[');
    int e = target.lastIndexOf(']');
    if (b < 0 || e < b) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for (String m : target.substring(b + 1, e).split(",")) {
      String x = m.strip();
      while (x.length() > 1 && x.endsWith("/")) {
        x = x.substring(0, x.length() - 1);
      }
      if (!x.isEmpty()) {
        out.add(x);
      }
    }
    return List.copyOf(out);
  }

  /**
   * 파일이 모듈 안인가: 루트({@code .}·{@code (루트)})는 폴더 없는 파일, 그 밖은 경로 앞부분이 모듈 폴더. 모듈 이름의 {@code *} 는 폴더 이름
   * 한 칸 안의 아무 글자({@code bank-*}·{@code apps/*}/web), {@code **} 는 폴더 여러 칸이다.
   */
  static boolean inModule(String file, String module) {
    if (ROOT_MODULES.contains(module)) {
      return file.indexOf('/') < 0;
    }
    if (module.indexOf('*') < 0) {
      return file.equals(module) || file.startsWith(module + "/");
    }
    return Pattern.compile(globRegex(module) + "(/.*)?").matcher(file).matches();
  }

  /** 모듈 글로브 → 정규식({@code **} = 폴더 여러 칸, {@code *} = 한 칸 안). */
  private static String globRegex(String module) {
    StringBuilder re = new StringBuilder();
    int i = 0;
    while (i < module.length()) {
      if (module.startsWith("**", i)) {
        re.append(".*");
        i += 2;
      } else if (module.charAt(i) == '*') {
        re.append("[^/]*");
        i++;
      } else {
        int j = i;
        while (j < module.length() && module.charAt(j) != '*') {
          j++;
        }
        re.append(Pattern.quote(module.substring(i, j)));
        i = j;
      }
    }
    return re.toString();
  }

  /** 줄 하나의 지금 상태. */
  public Applied state(Entry e) {
    return applied(e);
  }

  /** 좌표 둘이 같은가. group 이 빈 쪽({@code Maven::artifact}, 이름만 보이는 jar)은 artifactId 만 견준다. 대소문자 무시. */
  static boolean sameCoord(String a, String b) {
    String x = a.toLowerCase(Locale.ROOT);
    String y = b.toLowerCase(Locale.ROOT);
    if (x.equals(y)) {
      return true;
    }
    if (x.startsWith("maven:") && y.startsWith("maven:")) {
      String[] p = x.split(":", -1);
      String[] q = y.split(":", -1);
      if (p.length == 3 && q.length == 3 && (p[1].isEmpty() || q[1].isEmpty())) {
        return p[2].equals(q[2]);
      }
    }
    return false;
  }
}
