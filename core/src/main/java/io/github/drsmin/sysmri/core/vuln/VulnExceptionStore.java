package io.github.drsmin.sysmri.core.vuln;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 예외 목록 파일들을 원본으로 들고 있는 곳(D-078). 읽을 때마다 파일이 바뀌었는지 보고 다시 읽으며(손으로 고쳐도 웹에 바로 보인다), 쓰기를 켠 경우에만 줄 하나를
 * 더하기·바꾸기·지우기 한다. 쓰기는 판(내용 해시)이 화면이 본 것과 같을 때만 하고, 같은 폴더 임시 파일에 쓴 뒤 바꿔 끼운다. 바꿀 때마다 옆 파일 {@code
 * <이름>.history} 에 누가·언제·무엇을(이전 줄·이후 줄) 한 줄씩 남긴다.
 */
public final class VulnExceptionStore {

  /** 변경 이력 형식 머리말 값. */
  public static final String HISTORY_FORMAT = "sysmri-vuln-exceptions-history/1";

  /** 동작. */
  public enum Action {
    /** 새 줄. */
    ADD,
    /** 만료일만 늦춘다(승인자·사유도 다시 받는다). */
    EXTEND,
    /** 칸을 고친다. */
    EDIT,
    /** 줄을 지운다. */
    DELETE
  }

  /**
   * 바꿔 달라는 것.
   *
   * @param action 동작
   * @param file 파일(불러온 것 중 하나, 경로 그대로)
   * @param line 바꿀 줄(ADD 면 무시)
   * @param version 화면이 본 그 파일의 판
   * @param fields 새 칸(DELETE 면 null)
   * @param by 바꾼 사람(이력에 남는다, 필수)
   */
  public record Change(
      Action action,
      String file,
      int line,
      String version,
      VulnExceptionEdit.Fields fields,
      String by) {}

  /**
   * 바꾼 결과.
   *
   * @param version 새 판
   * @param location 바뀐(더한) 줄의 파일:줄. 지웠으면 지운 자리
   * @param exceptions 다시 읽은 전체 목록
   */
  public record Result(String version, String location, VulnExceptions exceptions) {}

  /** 다른 사람이 그사이 파일을 고쳤다. */
  public static final class Conflict extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** 지금 파일 판. */
    private final String current;

    Conflict(String message, String current) {
      super(message);
      this.current = current;
    }

    /** 지금 파일 판. */
    public String current() {
      return current;
    }
  }

  /**
   * 불러온 파일 하나의 지금 상태.
   *
   * @param path 경로(불러온 그대로)
   * @param version 판
   * @param error 읽기 오류(손으로 고치다 틀린 경우, 파일:줄). 없으면 null — 있으면 마지막으로 바르게 읽은 목록을 계속 쓴다
   * @param history 변경 이력 파일
   */
  public record FileState(String path, String version, String error, String history) {}

  /**
   * 이력 한 줄.
   *
   * @param at 시각
   * @param by 바꾼 사람
   * @param from 요청한 곳(주소)
   * @param action 동작
   * @param location 파일:줄
   * @param before 이전 줄(없으면 빈 값)
   * @param after 이후 줄(없으면 빈 값)
   */
  public record HistoryEntry(
      String at,
      String by,
      String from,
      String action,
      String location,
      String before,
      String after) {}

  private final List<Path> files;
  private final LocalDate today;
  private final boolean writable;
  private final Clock clock;
  private final String[] versions;
  private final String[] errors;
  private VulnExceptions current;
  private int soonDays = VulnExceptions.SOON_DAYS;

  /**
   * @param files 예외 목록 파일(하나 이상)
   * @param today 만료 판정 기준일
   * @param writable 쓰기 허용(기본 꺼짐)
   */
  public VulnExceptionStore(List<Path> files, LocalDate today, boolean writable, Clock clock)
      throws IOException {
    if (files.isEmpty()) {
      throw new IllegalArgumentException("예외 목록 파일이 하나는 있어야 한다");
    }
    this.files = List.copyOf(files);
    this.today = Objects.requireNonNull(today, "today");
    this.writable = writable;
    this.clock = Objects.requireNonNull(clock, "clock");
    this.versions = new String[files.size()];
    this.errors = new String[files.size()];
    this.current = VulnExceptions.load(this.files, today);
    for (int i = 0; i < files.size(); i++) {
      versions[i] = VulnExceptionEdit.version(read(this.files.get(i)));
    }
  }

  /** 쓰기 허용인가. */
  public boolean writable() {
    return writable;
  }

  /** 만료 판정 기준일. */
  public LocalDate today() {
    return today;
  }

  /**
   * 파일이 바뀌었으면 다시 읽는다. 바뀐 것이 있으면 true(부른 쪽이 판정을 새로 한다). 읽다 틀리면 그 파일 오류로 남기고 앞서 바르게 읽은 목록을 그대로 쓴다.
   */
  public synchronized boolean refresh() throws IOException {
    boolean changed = false;
    for (int i = 0; i < files.size(); i++) {
      String v = VulnExceptionEdit.version(read(files.get(i)));
      if (!v.equals(versions[i])) {
        versions[i] = v;
        changed = true;
      }
    }
    if (!changed) {
      return false;
    }
    boolean anyError = false;
    for (int i = 0; i < files.size(); i++) {
      try {
        VulnExceptions.parse(read(files.get(i)), files.get(i).toString(), today);
        errors[i] = null;
      } catch (IllegalArgumentException e) {
        errors[i] = e.getMessage();
        anyError = true;
      }
    }
    if (anyError) {
      return false;
    }
    current = VulnExceptions.load(files, today);
    return true;
  }

  /** 지금 목록(마지막으로 바르게 읽은 것). 만료 임박 날수는 {@link #soonDays(int)} 로 정한 값. */
  public synchronized VulnExceptions exceptions() {
    return current.withSoonDays(soonDays);
  }

  /** 만료 임박으로 볼 남은 날수(결과서 기준 {@code vuln.expiring.days}, D-080). 이 저장소를 돌려준다. */
  public synchronized VulnExceptionStore soonDays(int days) {
    current.withSoonDays(days);
    this.soonDays = days;
    return this;
  }

  /** 파일마다 지금 상태. */
  public synchronized List<FileState> files() {
    List<FileState> out = new ArrayList<>();
    for (int i = 0; i < files.size(); i++) {
      out.add(
          new FileState(
              files.get(i).toString(), versions[i], errors[i], historyOf(files.get(i)).toString()));
    }
    return out;
  }

  /**
   * 줄 하나를 바꾼다.
   *
   * @param from 요청한 곳(이력용, 예: 원격 주소)
   * @throws IllegalStateException 쓰기가 꺼져 있다
   * @throws Conflict 판이 다르다
   * @throws IllegalArgumentException 칸·줄이 틀렸다(파일:줄)
   */
  public synchronized Result apply(Change c, String from) throws IOException {
    ready(c);
    int i = indexOf(c.file());
    Path p = files.get(i);
    String text = read(p);
    String v = VulnExceptionEdit.version(text);
    if (!v.equals(c.version())) {
      throw new Conflict(
          p + " 이 그사이 바뀌었다(본 판 " + c.version() + ", 지금 판 " + v + ") — 새로 불러와 다시 한다", v);
    }
    String before = c.action() == Action.ADD ? "" : VulnExceptionEdit.lineAt(text, c.line());
    Edited e = edited(text, c, p, before);
    // 손으로 쓴 파일과 같은 규칙으로 전체를 다시 읽는다 — 틀리면 쓰지 않는다
    VulnExceptions.parse(e.text(), p.toString(), today);
    write(p, e.text());
    versions[i] = VulnExceptionEdit.version(e.text());
    errors[i] = null;
    String after = c.action() == Action.DELETE ? "" : c.fields().line();
    history(p, c, from, p + ":" + e.line(), before, after);
    current = VulnExceptions.load(files, today);
    return new Result(versions[i], p + ":" + e.line(), current.withSoonDays(soonDays));
  }

  /** 쓰기 켜짐·변경자·손으로 고친 파일 오류 없음. */
  private void ready(Change c) throws IOException {
    if (!writable) {
      throw new IllegalStateException(
          "예외 목록은 읽기 전용이다 — 쓰려면 serve 를 --vuln-exceptions-writable 로 띄운다");
    }
    if (c.by() == null || c.by().isBlank() || c.by().contains("\t") || c.by().contains("\n")) {
      throw new IllegalArgumentException("바꾼 사람(변경자)을 적는다 — 변경 이력에 남는다");
    }
    refresh();
    for (String e : errors) {
      if (e != null) {
        throw new IllegalArgumentException("손으로 고친 예외 목록에 오류가 있다 — 먼저 고친다: " + e);
      }
    }
  }

  private record Edited(String text, int line) {}

  private Edited edited(String text, Change c, Path p, String before) {
    return switch (c.action()) {
      case ADD -> {
        VulnExceptionEdit.check(c.fields(), today);
        duplicate(text, p, c.fields());
        String next = VulnExceptionEdit.add(text, c.fields());
        yield new Edited(next, lineCount(next));
      }
      case EXTEND, EDIT -> {
        VulnExceptionEdit.check(c.fields(), today);
        if (c.action() == Action.EXTEND) {
          sameTarget(before, c.fields(), p, c.line());
        }
        yield new Edited(VulnExceptionEdit.replace(text, c.line(), c.fields()), c.line());
      }
      case DELETE -> new Edited(VulnExceptionEdit.delete(text, c.line()), c.line());
    };
  }

  /** 최근 이력(새것 먼저, 파일 모두). */
  public synchronized List<HistoryEntry> history(int limit) throws IOException {
    List<HistoryEntry> out = new ArrayList<>();
    for (Path f : files) {
      Path h = historyOf(f);
      if (!Files.isRegularFile(h)) {
        continue;
      }
      for (String l : Files.readAllLines(h, StandardCharsets.UTF_8)) {
        if (l.isBlank() || l.startsWith("#")) {
          continue;
        }
        String[] x = l.split("\t", -1);
        if (x.length >= 7) {
          out.add(new HistoryEntry(x[0], x[1], x[2], x[3], x[4], unescape(x[5]), unescape(x[6])));
        }
      }
    }
    // 같은 초에 여러 줄이면 나중에 쓴 줄이 먼저 — 뒤집은 다음 안정 정렬
    java.util.Collections.reverse(out);
    out.sort((a, b) -> b.at().compareTo(a.at()));
    return out.size() > limit ? out.subList(0, limit) : out;
  }

  /** 이력 파일 자리: 같은 폴더 {@code <이름>.history}. */
  public static Path historyOf(Path file) {
    return file.resolveSibling(file.getFileName() + ".history");
  }

  private int indexOf(String file) {
    for (int i = 0; i < files.size(); i++) {
      if (files.get(i).toString().equals(file)) {
        return i;
      }
    }
    if (file == null || file.isBlank()) {
      return 0;
    }
    throw new IllegalArgumentException("불러온 예외 목록 파일이 아니다: " + file);
  }

  private void duplicate(String text, Path p, VulnExceptionEdit.Fields f) {
    VulnExceptions now = VulnExceptions.parse(text, p.toString(), today);
    for (VulnExceptions.Entry e : now.entries()) {
      if (e.id().equalsIgnoreCase(f.id().strip())
          && e.target().equalsIgnoreCase(f.target().strip())
          && !e.expires().isBefore(today)) {
        throw new IllegalArgumentException(e.location() + " 에 같은 공지·대상의 유효한 예외가 이미 있다 — 그 줄을 연장한다");
      }
    }
  }

  private static void sameTarget(String before, VulnExceptionEdit.Fields f, Path p, int line) {
    String[] x = before.split("\t", 5);
    if (x.length < 2
        || !x[0].strip().equalsIgnoreCase(f.id().strip())
        || !x[1].strip().equals(f.target().strip())) {
      throw new IllegalArgumentException(
          p + ":" + line + " 연장은 만료일·승인자·사유만 바꾼다(공지·대상은 그대로) — 다르게 하려면 수정을 쓴다");
    }
  }

  private static int lineCount(String text) {
    int n = 0;
    for (int i = 0; i < text.length(); i++) {
      if (text.charAt(i) == '\n') {
        n++;
      }
    }
    return text.endsWith("\n") ? n : n + 1;
  }

  private void history(Path p, Change c, String from, String where, String before, String after)
      throws IOException {
    Path h = historyOf(p);
    StringBuilder b = new StringBuilder();
    if (!Files.exists(h)) {
      b.append("# format = ").append(HISTORY_FORMAT).append('\n');
      b.append("# 예외 목록 변경 이력(sysmri serve 가 남긴다). 칸: 시각 변경자 요청한곳 동작 파일:줄 이전줄 이후줄 — 줄 안의 탭은 \\t\n");
    }
    b.append(OffsetDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS))
        .append('\t')
        .append(c.by().strip())
        .append('\t')
        .append(from == null || from.isBlank() ? "-" : from.strip())
        .append('\t')
        .append(c.action().name().toLowerCase(Locale.ROOT))
        .append('\t')
        .append(where)
        .append('\t')
        .append(escape(before))
        .append('\t')
        .append(escape(after))
        .append('\n');
    Files.writeString(
        h, b, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
  }

  private static String escape(String s) {
    return s.replace("\\", "\\\\").replace("\t", "\\t");
  }

  private static String unescape(String s) {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      if (ch == '\\' && i + 1 < s.length()) {
        char n = s.charAt(++i);
        b.append(n == 't' ? '\t' : n);
      } else {
        b.append(ch);
      }
    }
    return b.toString();
  }

  private static String read(Path p) throws IOException {
    return Files.readString(p, StandardCharsets.UTF_8);
  }

  private static void write(Path p, String text) throws IOException {
    Path dir = p.toAbsolutePath().getParent();
    Path tmp = Files.createTempFile(dir, "." + p.getFileName(), ".tmp");
    try {
      Files.writeString(tmp, text, StandardCharsets.UTF_8);
      try {
        Files.setPosixFilePermissions(tmp, Files.getPosixFilePermissions(p));
      } catch (UnsupportedOperationException e) {
        // POSIX 가 아닌 파일 시스템(Windows)은 권한을 옮기지 않는다
      }
      try {
        Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(tmp);
    }
  }
}
