package io.github.drsmin.sysmri.core.batch;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 배치 실행 이력(D-121): 스케줄러·Spring Batch 메타 테이블({@code BATCH_JOB_EXECUTION} + {@code
 * JOB_NAME})·Control-M 이력에서 내보낸 CSV. 머리 줄의 열 이름으로 작업·시작·끝(또는 소요)·상태를 찾는다. 작업 이름은 대소문자·기호를 뺀 모양으로
 * 맞춘다.
 *
 * @param jobs 맞춘 이름 → 실행들(시작 순)
 * @param source 읽은 파일 이름들
 */
public record BatchHistory(Map<String, List<Run>> jobs, List<String> source) {

  /**
   * 실행 한 번.
   *
   * @param name 이력의 작업 이름(원래 모양)
   * @param start 시작(유닉스 초, 시각대 없이 적힌 그대로)
   * @param end 끝(유닉스 초, 모르면 start + 소요)
   * @param failed 실패인가
   */
  public record Run(String name, long start, long end, boolean failed) {
    public double minutes() {
      return Math.max(0, end - start) / 60.0;
    }

    /** 하루 중 시작 분. */
    public int startMinute() {
      return (int) (Math.floorMod(start, 86400L) / 60);
    }

    public int endMinute() {
      return (int) (Math.floorMod(end, 86400L) / 60);
    }
  }

  /**
   * 작업 하나의 실측 요약.
   *
   * @param runs 실행 수
   * @param failed 실패 수
   * @param p50 소요 중앙값(분)
   * @param p95 소요 상위 95%(분)
   * @param max 최대(분)
   * @param latestEnd 끝난 시각 중 가장 늦은 하루 중 분(자정 넘김은 다음 날 분 + 1440)
   */
  public record Stats(int runs, int failed, double p50, double p95, double max, int latestEnd) {}

  private static final DateTimeFormatter TIME =
      new DateTimeFormatterBuilder()
          .appendPattern("yyyy[-][/][.]MM[-][/][.]dd")
          .optionalStart()
          .appendLiteral('T')
          .optionalEnd()
          .optionalStart()
          .appendLiteral(' ')
          .optionalEnd()
          .appendPattern("HH[:]mm[[:]ss]")
          .optionalStart()
          .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
          .optionalEnd()
          .toFormatter(Locale.ROOT);

  public BatchHistory {
    jobs = Map.copyOf(new TreeMap<>(jobs));
    source = List.copyOf(source);
  }

  public static BatchHistory none() {
    return new BatchHistory(Map.of(), List.of());
  }

  public boolean empty() {
    return jobs.isEmpty();
  }

  public int runs() {
    return jobs.values().stream().mapToInt(List::size).sum();
  }

  /** 대소문자·기호를 뺀 이름. */
  public static String key(String name) {
    return name == null ? "" : name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
  }

  public static BatchHistory load(Collection<Path> files) throws IOException {
    Map<String, List<Run>> m = new TreeMap<>();
    List<String> src = new ArrayList<>();
    for (Path f : files) {
      parse(Files.readString(f, StandardCharsets.UTF_8), f.getFileName().toString(), m);
      src.add(f.getFileName().toString());
    }
    m.values().forEach(l -> l.sort(java.util.Comparator.comparingLong(Run::start)));
    return new BatchHistory(m, src);
  }

  public static BatchHistory parse(String csv, String name) {
    Map<String, List<Run>> m = new TreeMap<>();
    parse(csv, name, m);
    m.values().forEach(l -> l.sort(java.util.Comparator.comparingLong(Run::start)));
    return new BatchHistory(m, List.of(name));
  }

  private static void parse(String csv, String file, Map<String, List<Run>> out) {
    String[] lines = csv.replace("\ufeff", "").replace("\r", "").split("\n");
    if (lines.length == 0) {
      return;
    }
    String sep = sep(lines[0]);
    List<String> head = split(lines[0], sep).stream().map(h -> key(h)).toList();
    int[] cols = {
      col(head, "jobname", "job", "name", "작업", "작업명", "배치", "배치명", "jobid"),
      col(head, "starttime", "start", "started", "startdt", "startdate", "시작", "시작시각", "시작일시"),
      col(head, "endtime", "end", "ended", "enddt", "enddate", "finished", "종료", "종료시각", "종료일시"),
      col(head, "duration", "elapsed", "durationsec", "elapsedsec", "seconds", "소요", "소요초"),
      col(head, "status", "result", "exitcode", "exitstatus", "상태", "결과")
    };
    if (cols[0] < 0 || cols[1] < 0 || (cols[2] < 0 && cols[3] < 0)) {
      throw new IllegalArgumentException(
          file
              + ": 실행 이력 CSV 머리 줄에 작업(job_name)·시작(start_time)·끝(end_time) 또는 소요(duration 초) 열이 있어야 한다: "
              + lines[0]);
    }
    for (int i = 1; i < lines.length; i++) {
      Run r = lines[i].isBlank() ? null : row(split(lines[i], sep), cols);
      if (r != null) {
        out.computeIfAbsent(key(r.name()), k -> new ArrayList<>()).add(r);
      }
    }
  }

  private static String sep(String head) {
    if (head.contains("\t")) {
      return "\t";
    }
    return head.contains(";") && !head.contains(",") ? ";" : ",";
  }

  /** 한 줄 → 실행 한 번. 이름·시작·끝(또는 소요)이 없으면 null. cols = 작업·시작·끝·소요·상태. */
  private static Run row(List<String> c, int[] cols) {
    String n = get(c, cols[0]);
    long s = time(get(c, cols[1]));
    if (n.isEmpty() || s == Long.MIN_VALUE) {
      return null;
    }
    long e = cols[2] >= 0 ? time(get(c, cols[2])) : Long.MIN_VALUE;
    if (e == Long.MIN_VALUE) {
      String d = get(c, cols[3]);
      if (d.isEmpty()) {
        return null;
      }
      e = s + (long) Double.parseDouble(d);
    }
    return new Run(n, s, e, failed(get(c, cols[4]).toUpperCase(Locale.ROOT)));
  }

  private static final List<String> FAIL_WORDS =
      List.of("FAIL", "ERROR", "ABORT", "ABEND", "실패", "오류");

  private static boolean failed(String st) {
    return FAIL_WORDS.stream().anyMatch(st::contains)
        || st.equals("ENDED NOTOK")
        || st.equals("NOTOK")
        || (st.matches("-?\\d+") && !st.equals("0"));
  }

  private static int col(List<String> head, String... names) {
    for (String n : names) {
      int i = head.indexOf(key(n));
      if (i >= 0) {
        return i;
      }
    }
    return -1;
  }

  private static String get(List<String> c, int i) {
    return i < 0 || i >= c.size() ? "" : c.get(i).trim();
  }

  private static List<String> split(String line, String sep) {
    List<String> out = new ArrayList<>();
    StringBuilder b = new StringBuilder();
    boolean q = false;
    for (int i = 0; i < line.length(); i++) {
      char ch = line.charAt(i);
      if (ch == '"') {
        if (q && i + 1 < line.length() && line.charAt(i + 1) == '"') {
          b.append('"');
          i++;
        } else {
          q = !q;
        }
      } else if (!q && line.startsWith(sep, i)) {
        out.add(b.toString());
        b.setLength(0);
      } else {
        b.append(ch);
      }
    }
    out.add(b.toString());
    return out;
  }

  /** 시각 → 유닉스 초(시각대 없이). 숫자면 유닉스 초·밀리초. 못 읽으면 MIN_VALUE. */
  static long time(String s) {
    if (s == null || s.isBlank()) {
      return Long.MIN_VALUE;
    }
    String t = s.trim();
    if (t.matches("\\d{10}")) {
      return Long.parseLong(t);
    }
    if (t.matches("\\d{13}")) {
      return Long.parseLong(t) / 1000;
    }
    try {
      String norm = t.replaceAll("(Z|[+-]\\d{2}:?\\d{2})$", "");
      return LocalDateTime.parse(norm, TIME).toEpochSecond(ZoneOffset.UTC);
    } catch (RuntimeException e) {
      return Long.MIN_VALUE;
    }
  }

  /** 이 이름들 중 하나로 맞는 실행들(없으면 빈 목록). */
  public List<Run> find(Collection<String> names) {
    for (String n : names) {
      List<Run> r = jobs.get(key(n));
      if (r != null && !key(n).isEmpty()) {
        return r;
      }
    }
    return List.of();
  }

  public static Stats stats(List<Run> runs) {
    if (runs.isEmpty()) {
      return null;
    }
    List<Double> d = runs.stream().map(Run::minutes).sorted().toList();
    int late = 0;
    for (Run r : runs) {
      int e = r.endMinute();
      int st = r.startMinute();
      late = Math.max(late, e < st || r.end() - r.start() >= 86400 ? e + Cron.DAY : e);
    }
    return new Stats(
        runs.size(),
        (int) runs.stream().filter(Run::failed).count(),
        pct(d, 0.5),
        pct(d, 0.95),
        d.get(d.size() - 1),
        late);
  }

  private static double pct(List<Double> sorted, double p) {
    int i = (int) Math.ceil(p * sorted.size()) - 1;
    return sorted.get(Math.max(0, Math.min(sorted.size() - 1, i)));
  }
}
