package io.github.drsmin.sysmri.core.mri;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * 업무명 대응표(D-101): 업무 묶음(D-100)의 폴더 이름을 사람이 정한 업무명으로 바꿔 끼운다({@code dep = 수신}). 추정이 아니라 그대로 바꾸기다 — 표에
 * 없는 묶음은 폴더 이름 그대로. 형식은 결과서 기준 파일(D-076)과 같은 줄 단위 {@code 키 = 값}.
 *
 * <ul>
 *   <li>머리 키: {@code format = sysmri-group-names/1}(필수) · {@code version}(판 이름) · {@code status =
 *       초안|확정}. {@code group-names-draft} 가 만든 초안은 {@code status = 초안} — 그대로 써도 되지만 결과서 부록에 "확인 전
 *       초안" 이라 밝힌다.
 *   <li>나머지 줄은 {@code <폴더> = <업무명>}. 폴더는 묶음 이름({@code set}, 모듈이 여럿이면 {@code 모듈/set}) 또는 대표 폴더 경로
 *       ({@code kr/sample/web/controller/set}, 끝부분만 적어도 된다 — {@code controller/set}).
 *   <li>여러 폴더가 같은 업무명이면 한 묶음으로 합친다({@code dpst = 수신}·{@code dep = 수신}).
 *   <li>같은 파일에 같은 키 두 번·빈 값·모르는 머리 키·{@code format} 없음은 파일:줄 과 함께 거절한다. 여러 파일은 뒤가 이긴다.
 * </ul>
 *
 * 결과서 기준 해시에는 넣지 않는다 — 이름만 바꾸고 소견·등급·요지는 그대로라, 대응표를 고쳐도 지난 요지와 "규칙 판 차이" 로 잡히지 않는다.
 */
public final class MriGroupNames {

  /** 형식 이름. */
  public static final String FORMAT = "sysmri-group-names/1";

  /** 초안 표시 값. */
  public static final String DRAFT = "초안";

  private static final Set<String> HEAD = Set.of("format", "version", "status");
  private static final MriGroupNames NONE =
      new MriGroupNames(Map.of(), List.of(), "", "", Map.of());

  private final Map<String, String> names;
  private final List<String> sources;
  private final String version;
  private final String status;
  private final Map<String, String> origin;

  private MriGroupNames(
      Map<String, String> names,
      List<String> sources,
      String version,
      String status,
      Map<String, String> origin) {
    this.names = Collections.unmodifiableMap(new LinkedHashMap<>(names));
    this.sources = List.copyOf(sources);
    this.version = version;
    this.status = status;
    this.origin = Collections.unmodifiableMap(new LinkedHashMap<>(origin));
  }

  /** 대응표 없음 — 폴더 이름 그대로. */
  public static MriGroupNames none() {
    return NONE;
  }

  /**
   * 파일들을 순서대로 겹친다(같은 키는 뒤가 이긴다).
   *
   * @throws IllegalArgumentException 형식 오류(파일:줄)
   * @throws UncheckedIOException 읽기 실패
   */
  public static MriGroupNames load(List<Path> files) {
    Map<String, String> names = new LinkedHashMap<>();
    Map<String, String> origin = new LinkedHashMap<>();
    List<String> sources = new ArrayList<>();
    String[] head = {"", ""};
    for (Path p : files) {
      String text;
      try {
        text = Files.readString(p, StandardCharsets.UTF_8);
      } catch (IOException e) {
        throw new UncheckedIOException("업무명 대응표를 못 읽었다: " + p, e);
      }
      parseInto(text, p.toString(), names, origin, head);
      sources.add(p.toString());
    }
    return files.isEmpty() ? NONE : new MriGroupNames(names, sources, head[0], head[1], origin);
  }

  /** 문자열 하나(테스트용). */
  public static MriGroupNames parse(String text, String source) {
    Map<String, String> names = new LinkedHashMap<>();
    Map<String, String> origin = new LinkedHashMap<>();
    String[] head = {"", ""};
    parseInto(text, source, names, origin, head);
    return new MriGroupNames(names, List.of(source), head[0], head[1], origin);
  }

  private static void parseInto(
      String text,
      String source,
      Map<String, String> names,
      Map<String, String> origin,
      String[] head) {
    Set<String> seen = new java.util.HashSet<>();
    String[] file = {null, ""}; // format, version
    String[] lines = text.split("\r?\n", -1);
    for (int i = 0; i < lines.length; i++) {
      String line = strip(lines[i]);
      if (line.isEmpty()) {
        continue;
      }
      String at = source + ":" + (i + 1);
      int eq = line.indexOf('=');
      if (eq <= 0) {
        throw new IllegalArgumentException(at + ": `폴더 = 업무명` 꼴이 아니다: " + line);
      }
      String key = normalize(line.substring(0, eq).trim());
      String value = line.substring(eq + 1).trim();
      check(at, key, value, seen);
      if (HEAD.contains(key)) {
        head(at, key, value, file, head);
        continue;
      }
      names.put(key, value);
      origin.put(key, Path.of(source).getFileName() + ":" + (i + 1));
    }
    if (file[0] == null) {
      throw new IllegalArgumentException(source + ": `format = " + FORMAT + "` 줄이 없다");
    }
    String name = Path.of(source).getFileName().toString();
    head[0] = !file[1].isEmpty() ? file[1] : head[0].isEmpty() ? name : head[0] + "+" + name;
  }

  private static void check(String at, String key, String value, Set<String> seen) {
    if (value.isEmpty()) {
      throw new IllegalArgumentException(at + ": 값이 비었다: " + key);
    }
    if (!seen.add(key)) {
      throw new IllegalArgumentException(at + ": 같은 키가 두 번: " + key);
    }
    if (key.isEmpty() || key.contains(" ")) {
      throw new IllegalArgumentException(at + ": 폴더 키에 빈칸을 쓸 수 없다: " + key);
    }
  }

  /** 머리 키: file = {format, version}, head = {판, 상태}. */
  private static void head(String at, String key, String value, String[] file, String[] head) {
    switch (key) {
      case "format" -> {
        if (!value.equals(FORMAT)) {
          throw new IllegalArgumentException(at + ": format 은 " + FORMAT + " 이어야 한다: " + value);
        }
        file[0] = value;
      }
      case "version" -> file[1] = value;
      default -> {
        // 영어 판 초안(D-151)은 draft·confirmed
        boolean draft = value.equals(DRAFT) || value.equalsIgnoreCase("draft");
        if (!draft && !value.equals("확정") && !value.equalsIgnoreCase("confirmed")) {
          throw new IllegalArgumentException(at + ": status 는 초안·확정(draft·confirmed): " + value);
        }
        head[1] = draft ? DRAFT : "";
      }
    }
  }

  private static String normalize(String key) {
    String k = key.replace('\\', '/').replace('.', '/');
    while (k.endsWith("/")) {
      k = k.substring(0, k.length() - 1);
    }
    while (k.startsWith("/")) {
      k = k.substring(1);
    }
    return k;
  }

  private static String strip(String line) {
    String s = line.strip();
    if (s.startsWith("#")) {
      return "";
    }
    int c = s.indexOf(" #");
    return (c >= 0 ? s.substring(0, c) : s).strip();
  }

  /** 대응표가 비었나(없으면 true). */
  public boolean isEmpty() {
    return names.isEmpty();
  }

  /** 초안(확인 전)인가. */
  public boolean draft() {
    return DRAFT.equals(status);
  }

  /** 판 이름(마지막 파일의 version, 없으면 파일 이름). */
  public String version() {
    return version;
  }

  /** 읽은 파일들. */
  public List<String> sources() {
    return sources;
  }

  /** 폴더 키 → 업무명(파일 순서). */
  public Map<String, String> names() {
    return names;
  }

  /** 키가 적힌 곳(파일:줄). */
  public String origin(String key) {
    return origin.getOrDefault(key, "");
  }

  /** 겹친 값의 해시(SHA-256 앞 12자리, 키 순 {@code 키=값}). */
  public String hash() {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      for (Map.Entry<String, String> e : new TreeMap<>(names).entrySet()) {
        md.update((e.getKey() + "=" + e.getValue() + "\n").getBytes(StandardCharsets.UTF_8));
      }
      return HexFormat.of().formatHex(md.digest()).substring(0, 12);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * 묶음의 업무명. 묶음 이름이 키와 같으면 그것, 아니면 대표 폴더가 키와 같거나 {@code /키} 로 끝나는 가장 긴 키.
   *
   * @return 맞는 키(없으면 빈 값)
   */
  public Optional<String> keyFor(String group, String folder) {
    if (names.containsKey(group)) {
      return Optional.of(group);
    }
    String f = normalize(folder == null ? "" : folder);
    String best = null;
    for (String k : names.keySet()) {
      if (f.equals(k) || f.endsWith("/" + k)) {
        if (best == null || k.length() > best.length()) {
          best = k;
        }
      }
    }
    return Optional.ofNullable(best);
  }

  /** 키의 업무명. */
  public String name(String key) {
    return names.get(key);
  }

  /**
   * 대응표를 붙이기 전 폴더 묶음(D-100)과 그 파일들 — {@code group-names-draft} 가 초안 근거를 모을 때 쓴다.
   *
   * @param name 묶음 이름(폴더)
   * @param folder 대표 폴더
   * @param transactions 거래 수
   * @param files 묶음에 든 진입점 파일(분석 루트 기준)
   */
  public record Folder(String name, String folder, int transactions, List<String> files) {}

  /** 분석 결과의 폴더 묶음(거래 많은 순 → 이름 순). */
  public static List<Folder> folders(MriInput in) {
    MriGroups g = MriGroups.of(in.withCriteria(in.criteria().withGroupNames(none())));
    Map<String, List<String>> files = new TreeMap<>();
    for (String f : g.files()) {
      files.computeIfAbsent(g.of(f), k -> new ArrayList<>()).add(f);
    }
    Map<String, Integer> tx = new TreeMap<>();
    for (var t : in.difficulty().transactions()) {
      tx.merge(g.of(t.location()), 1, Integer::sum);
    }
    for (var t : in.patterns().transactions()) {
      tx.putIfAbsent(g.of(t.location()), 0);
    }
    Map<String, Integer> ptx = new TreeMap<>();
    in.patterns().transactions().forEach(t -> ptx.merge(g.of(t.location()), 1, Integer::sum));
    ptx.forEach((k, v) -> tx.merge(k, v, Math::max));
    List<Folder> out = new ArrayList<>();
    files.forEach(
        (name, fs) -> out.add(new Folder(name, g.where(name), tx.getOrDefault(name, 0), fs)));
    out.sort(
        java.util.Comparator.comparingInt((Folder f) -> -f.transactions())
            .thenComparing(Folder::name));
    return out;
  }
}
