package io.github.drsmin.sysmri.core.fix;

import io.github.drsmin.sysmri.core.mri.MriInput;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 코드 에이전트용 작업 지시서(D-125): 분석 세트 소견 전부를 작업 하나씩으로, 고칠 순서(중요도 → 확인 수준 → 분야 → 파일·줄)로 늘어놓는다. 지난 판({@link
 * #compare})이 있으면 작업마다 {@code open}·{@code changed}·{@code new} 를 달고 사라진 것은 {@link #resolved()} 로.
 *
 * @param meta 시스템·분석 대상·작성일·도구 판·원문 인자({@code src})
 * @param filter 거른 조건(분야·중요도) — 지난 판과 다르면 비교가 어긋난다
 * @param changedFrom 근거만 바뀐 작업: 이번 ID → 지난 ID
 * @param decisions 판단이 붙은 작업: 이번 ID → "오탐 — 이유" 등
 */
public record FixPlan(
    Map<String, String> meta,
    Map<String, String> filter,
    List<FixTask> tasks,
    String previousFile,
    List<FixTask> resolved,
    Map<String, String> changedFrom,
    Map<String, String> decisions) {

  /** 형식 이름. 바꾸면 {@code sysmri-fix-plan/2}. */
  public static final String FORMAT = "sysmri-fix-plan/1";

  public static final List<String> LEVELS = List.of("높음", "중간", "참고");

  private static final List<String> CERTAINTIES = List.of("확정(실측)", "확정(문장)", "추정");

  /** 고칠 순서. */
  public static final Comparator<FixTask> ORDER =
      Comparator.comparingInt((FixTask t) -> rank(LEVELS, t.level()))
          .thenComparingInt(t -> rank(CERTAINTIES, t.certainty()))
          .thenComparing(FixTask::area)
          .thenComparing(FixTask::path)
          .thenComparingInt(FixTask::line)
          .thenComparing(FixTask::id);

  public FixPlan {
    meta = Collections.unmodifiableMap(new LinkedHashMap<>(meta));
    filter = Collections.unmodifiableMap(new LinkedHashMap<>(filter));
    tasks = List.copyOf(tasks);
    previousFile = previousFile == null ? "" : previousFile;
    resolved = List.copyOf(resolved);
    changedFrom = Collections.unmodifiableMap(new LinkedHashMap<>(changedFrom));
    decisions = Collections.unmodifiableMap(new LinkedHashMap<>(decisions));
  }

  /** 결과서와 같은 입력(같은 기준·실측)으로 전부 모은다. */
  public static FixPlan of(MriInput in, Map<String, String> meta) {
    Map<String, String> m = new LinkedHashMap<>(meta);
    String stack = stack(in);
    if (!stack.isEmpty()) {
      m.putIfAbsent("stack", stack);
    }
    return of(FixCollect.all(in), m);
  }

  /** 언어·프레임워크 판(고칠 때 쓸 수 있는 API 의 기준). 문법 추정 항목은 뺀다. */
  static String stack(MriInput in) {
    List<String> out = new ArrayList<>();
    for (String cat : List.of("LANGUAGE", "FRAMEWORK")) {
      in.stack().items(cat).stream()
          .filter(i -> !i.versions().isEmpty() && !i.name().contains("문법"))
          .limit(3)
          .forEach(i -> out.add(i.label()));
    }
    return String.join(" · ", out);
  }

  static FixPlan of(List<FixTask> raw, Map<String, String> meta) {
    List<FixTask> sorted = new ArrayList<>(raw);
    sorted.sort(ORDER);
    // 근거까지 같은 소견이 둘이면(같은 파일 같은 줄 모양) 뒤의 것에 -2, -3
    Map<String, Integer> seen = new HashMap<>();
    List<FixTask> out = new ArrayList<>();
    for (FixTask t : sorted) {
      int n = seen.merge(t.id(), 1, Integer::sum);
      out.add(n == 1 ? t : t.withId(t.id() + "-" + n));
    }
    return new FixPlan(meta, Map.of(), out, "", List.of(), Map.of(), Map.of());
  }

  /** 분야·중요도(이 이상)로 거른다. 빈 값 = 전부. */
  public FixPlan filter(Set<FixArea> areas, String minLevel) {
    boolean byLevel = minLevel != null && !minLevel.isBlank();
    int max = byLevel ? rank(LEVELS, minLevel) : LEVELS.size();
    if (byLevel && max >= LEVELS.size()) {
      throw new IllegalArgumentException("중요도는 높음·중간·참고(high·medium·info) 중 하나: " + minLevel);
    }
    Map<String, String> f = new LinkedHashMap<>(filter);
    if (areas != null && !areas.isEmpty()) {
      f.put("area", String.join(",", areas.stream().sorted().map(FixArea::id).toList()));
    }
    if (byLevel) {
      f.put("level", minLevel);
    }
    List<FixTask> kept = tasks.stream().filter(t -> keep(t, areas, max)).toList();
    List<FixTask> gone = resolved.stream().filter(t -> keep(t, areas, max)).toList();
    return new FixPlan(meta, f, kept, previousFile, gone, changedFrom, decisions);
  }

  private static boolean keep(FixTask t, Set<FixArea> areas, int max) {
    boolean area = areas == null || areas.isEmpty() || areas.contains(t.area());
    return area && rank(LEVELS, t.level()) <= max;
  }

  /**
   * 지난 판과 견준다: 같은 ID = {@code open}, ID 는 다르나 자리 열쇠(분야·규칙·갈래·파일·대상)가 같은 것 = {@code changed}(근거만
   * 바뀜), 그 밖 = {@code new}. 지난 판에만 있는 작업 = 해소.
   */
  public FixPlan compare(String file, FixPlan prev) {
    Map<String, FixTask> before = new LinkedHashMap<>();
    prev.tasks().forEach(t -> before.put(t.id(), t));
    List<FixTask> marked = new ArrayList<>();
    List<FixTask> unmatched = new ArrayList<>();
    for (FixTask t : tasks) {
      if (before.remove(t.id()) != null) {
        marked.add(t.withStatus("open"));
      } else {
        unmatched.add(t);
      }
    }
    Map<String, String> changed = new LinkedHashMap<>();
    for (FixTask t : unmatched) {
      FixTask was =
          before.values().stream().filter(p -> p.key().equals(t.key())).findFirst().orElse(null);
      if (was != null) {
        before.remove(was.id());
        changed.put(t.id(), was.id());
        marked.add(t.withStatus("changed"));
      } else {
        marked.add(t.withStatus("new"));
      }
    }
    marked.sort(ORDER);
    return new FixPlan(
        meta, filter, marked, file, new ArrayList<>(before.values()), changed, decisions);
  }

  /**
   * 사람·에이전트 판단({@code ID: 오탐 — 이유})을 붙인다: 판단이 붙은 작업은 상태 {@code decided} 로 목록 아래로 내려가고 고칠 일에서 빠진다.
   *
   * @param decisions ID → "판단 — 이유"
   */
  public FixPlan withDecisions(Map<String, String> decisions) {
    if (decisions.isEmpty()) {
      return this;
    }
    List<FixTask> out = new ArrayList<>();
    Map<String, String> found = new LinkedHashMap<>(this.decisions);
    for (FixTask t : tasks) {
      String d = decisions.get(t.id());
      if (d == null && changedFrom.containsKey(t.id())) {
        d = decisions.get(changedFrom.get(t.id()));
      }
      out.add(d == null ? t : t.withStatus(waitsForPerson(d) ? "human" : "decided"));
      if (d != null) {
        found.put(t.id(), d);
      }
    }
    return new FixPlan(meta, filter, out, previousFile, resolved, changedFrom, found);
  }

  /** 사람 확인 필요·못 고침 = 사람을 기다린다(닫힌 것이 아니다). 오탐·받아들임 = 판단 끝남. */
  static boolean waitsForPerson(String decision) {
    return decision.startsWith("사람 확인") || decision.startsWith("못 고침");
  }

  /** 판단 글(없으면 빈 값). */
  public String decision(FixTask t) {
    return decisions.getOrDefault(t.id(), "");
  }

  /** 에이전트가 고칠 일(판단 끝남·사람 확인 대기 뺌). */
  public List<FixTask> open() {
    return tasks.stream()
        .filter(t -> !t.status().equals("decided") && !t.status().equals("human"))
        .toList();
  }

  /** 머리 정보 하나 더(판 번호 등). */
  public FixPlan withMeta(String key, String value) {
    Map<String, String> m = new LinkedHashMap<>(meta);
    m.put(key, value);
    return new FixPlan(m, filter, tasks, previousFile, resolved, changedFrom, decisions);
  }

  public boolean hasPrevious() {
    return !previousFile.isEmpty();
  }

  public long count(String status) {
    return tasks.stream().filter(t -> t.status().equals(status)).count();
  }

  public Map<String, Long> byLevel() {
    return countBy(FixTask::level, LEVELS);
  }

  public Map<String, Long> byCertainty() {
    return countBy(FixTask::certainty, CERTAINTIES);
  }

  public Map<String, Long> byArea() {
    return countBy(t -> t.area().id(), FixArea.ids());
  }

  private Map<String, Long> countBy(Function<FixTask, String> f, List<String> order) {
    Map<String, Long> m = new LinkedHashMap<>();
    for (String k : order) {
      long n = tasks.stream().filter(t -> f.apply(t).equals(k)).count();
      if (n > 0) {
        m.put(k, n);
      }
    }
    return m;
  }

  static int rank(List<String> order, String v) {
    int i = order.indexOf(v);
    return i < 0 ? order.size() : i;
  }
}
