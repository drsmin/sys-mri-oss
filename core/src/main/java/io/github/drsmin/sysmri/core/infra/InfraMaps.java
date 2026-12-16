package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.infra.Infra.Item;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 인프라·설정 분석(D-122) → JSON 지도(MCP {@code infra_config}·웹 {@code /api/infra}·CLI {@code infra
 * --format json})·표. 결과서 장도 같은 행 도우미를 쓴다.
 */
public final class InfraMaps {

  public static final String CERTAINTY_NOTE =
      "확정(문장) = 설정·매니페스트 원문에 그 값이 있거나 그 자원 안에 설정이 없음 · 추정 = 라이브러리 기본값·다른 파일 값을 이어 미루어 본 것"
          + "(JVM 시스템 속성·운영 환경 변수·WAS 콘솔 설정으로 덮으면 달라진다)";

  public static final String LIMITS =
      "원문에 있는 설정만 본다 — 운영 서버에서 덮어쓰는 환경 변수·-D 옵션·WAS 콘솔 값·Helm 값 파일 조합·Kustomize 덧씌움은 모른다. 프로필(local·dev·test, 기준 "
          + "infra.skip.profiles)과 시험 폴더 설정은 뺀다. Helm 템플릿({{ }})은 값 파일과 합치기 전이라 보지 않는다. Dockerfile 과 K8s 컨테이너는 Dockerfile 이 하나일 때만 잇는다. 실제 사용량(동시 연결·메모리)은 모른다.";

  public static final List<String> CONTAINER_HEADER =
      List.of("종류", "이름", "이미지", "사용자", "메모리 한도", "JVM 힙", "프로브", "위치");
  public static final List<String> POOL_HEADER =
      List.of("구현", "이름", "최대", "최소 유휴", "대기", "검증", "수명", "출처", "위치");
  public static final List<String> SETTING_HEADER = List.of("종류", "이름", "값", "위치");
  public static final List<String> FINDING_HEADER =
      List.of("중요도", "확인 수준", "규칙", "대상", "근거", "덧붙임", "위치");

  private InfraMaps() {}

  private static String nz(String s) {
    return s == null ? "" : s;
  }

  private static String mb(String v) {
    Long n = InfraUnits.number(v);
    return n == null ? nz(v) : n + "MB";
  }

  private static String ms(String v) {
    Long n = InfraUnits.number(v);
    return n == null ? nz(v) : InfraUnits.human(n);
  }

  public static List<List<String>> containerRows(Infra in) {
    List<List<String>> rows = new ArrayList<>();
    for (Item i : in.of(Infra.CONTAINERS)) {
      String heap =
          i.get(InfraFact.XMX) != null
              ? "-Xmx" + i.get(InfraFact.XMX) + "m"
              : i.get(InfraFact.RAM_PCT) != null ? "RAM " + i.get(InfraFact.RAM_PCT) + "%" : "";
      String probe =
          i.kind().equals(InfraFact.K_K8S)
              ? (i.is(InfraFact.READINESS) ? "준비" : "") + (i.is(InfraFact.LIVENESS) ? " 생존" : "")
              : i.is(InfraFact.HEALTH) ? "HEALTHCHECK" : "";
      rows.add(
          List.of(
              InfraRun.where(i),
              i.kind().equals(InfraFact.K_K8S) ? nz(i.get(InfraFact.WORKLOAD)) : i.name(),
              nz(i.get(InfraFact.IMAGE)),
              nz(i.get(i.kind().equals(InfraFact.K_K8S) ? InfraFact.RUN_AS : InfraFact.USER)),
              i.get(InfraFact.LIM_MEM) == null ? "" : mb(i.get(InfraFact.LIM_MEM)),
              heap,
              probe.trim(),
              i.location()));
    }
    return rows;
  }

  public static List<List<String>> poolRows(Infra in) {
    List<List<String>> rows = new ArrayList<>();
    for (Item p : in.of(InfraFact.K_POOL)) {
      rows.add(
          List.of(
              InfraPool.label(p.get(InfraFact.PROVIDER)),
              p.name(),
              nz(p.get(InfraFact.MAX)),
              nz(p.get(InfraFact.MIN_IDLE)),
              p.get(InfraFact.WAIT_MS) == null ? "(기본)" : ms(p.get(InfraFact.WAIT_MS)),
              nz(p.get(InfraFact.VALIDATION)),
              p.get(InfraFact.LIFETIME_MS) == null ? "" : ms(p.get(InfraFact.LIFETIME_MS)),
              nz(p.get(InfraFact.SOURCE)),
              p.location()));
    }
    return rows;
  }

  /** 서버·시간 제한·설정·HTTP 클라이언트 한 표. */
  public static List<List<String>> settingRows(Infra in) {
    List<List<String>> rows = new ArrayList<>();
    for (Item s : in.of(InfraFact.K_SERVER)) {
      List<String> v = new ArrayList<>();
      if (s.get(InfraFact.THREADS) != null) {
        v.add("스레드 " + s.get(InfraFact.THREADS));
      }
      if (s.get(InfraFact.CONN_TIMEOUT_MS) != null) {
        v.add("연결 " + ms(s.get(InfraFact.CONN_TIMEOUT_MS)));
      }
      if (s.get(InfraFact.SESSION_MIN) != null) {
        v.add("세션 " + s.get(InfraFact.SESSION_MIN) + "분");
      }
      rows.add(List.of("서버", s.name(), String.join(" · ", v), s.location()));
    }
    for (Item t : in.of(InfraFact.K_TIMEOUT)) {
      rows.add(
          List.of(
              "시간 제한(" + nz(t.get(InfraFact.SOURCE)) + ")",
              t.name(),
              nz(t.get(InfraFact.VALUE))
                  + (t.get(InfraFact.TIMEOUT_MS) == null
                      ? ""
                      : " = " + ms(t.get(InfraFact.TIMEOUT_MS))),
              t.location()));
    }
    for (Item c : in.of(InfraFact.K_CONFIG)) {
      rows.add(List.of("설정", c.name(), nz(c.get(InfraFact.EVIDENCE)), c.location()));
    }
    for (Item h : in.of(InfraFact.K_HTTP)) {
      rows.add(List.of("HTTP 클라이언트", h.name(), nz(h.get(InfraFact.EVIDENCE)), h.location()));
    }
    return rows;
  }

  public static List<List<String>> findingRows(Infra in) {
    return in.findings().stream()
        .map(
            f ->
                List.of(
                    f.level(),
                    f.certainty().label(),
                    f.rule().title() + (f.variant().isEmpty() ? "" : "(" + f.variant() + ")"),
                    f.where() + " " + f.target(),
                    f.evidence(),
                    f.note(),
                    f.location()))
        .toList();
  }

  /**
   * 거르기. 빈 값은 거르지 않는다.
   *
   * @param rule 규칙 id
   * @param level 이 중요도 이상
   * @param certainty 확인 수준
   * @param text 대상·근거·위치에 든 낱말
   */
  public record Filter(String rule, String level, String certainty, String text) {

    public static final Filter ALL = new Filter("", "", "", "");

    Predicate<InfraFinding> findings() {
      Predicate<InfraFinding> keep = f -> true;
      if (has(rule)) {
        InfraRule r = InfraRule.of(rule.trim());
        keep = keep.and(f -> f.rule() == r);
      }
      if (has(level)) {
        int max = Infra.rank(level.trim());
        if (max >= Infra.LEVELS.size()) {
          throw new IllegalArgumentException("level 은 높음·중간·참고(high·medium·info) 중 하나다: " + level);
        }
        keep = keep.and(f -> Infra.rank(f.level()) <= max);
      }
      if (has(certainty)) {
        Certainty c = Certainty.of(certainty.trim());
        keep = keep.and(f -> f.certainty() == c);
      }
      String w = word();
      return w == null
          ? keep
          : keep.and(
              f ->
                  String.join(" ", f.where(), f.target(), f.evidence(), f.note(), f.location())
                      .toLowerCase(Locale.ROOT)
                      .contains(w));
    }

    Predicate<Item> items() {
      String w = word();
      return i ->
          w == null
              || (i.name() + " " + i.location() + " " + i.attrs().values())
                  .toLowerCase(Locale.ROOT)
                  .contains(w);
    }

    private String word() {
      return has(text) ? text.trim().toLowerCase(Locale.ROOT) : null;
    }

    private static boolean has(String s) {
      return s != null && !s.isBlank();
    }
  }

  /** 걸러서 답한다(소견·사실 각각 {@code limit} 행까지). */
  public static Map<String, Object> answer(Infra in, Filter filter, int limit) {
    List<InfraFinding> fs = in.findings().stream().filter(filter.findings()).toList();
    List<Item> is = in.items().stream().filter(filter.items()).toList();
    int n = Math.max(0, limit);
    Map<String, Object> m = new LinkedHashMap<>();
    Map<String, Long> kinds = new LinkedHashMap<>();
    in.items().forEach(i -> kinds.merge(i.kind(), 1L, Long::sum));
    m.put("facts", kinds);
    m.put("total", in.findings().size());
    m.put("byLevel", in.byLevel());
    Map<String, Long> byC = new LinkedHashMap<>();
    in.byCertainty().forEach((k, v) -> byC.put(k.label(), v));
    m.put("byCertainty", byC);
    Map<String, Long> byRule = new LinkedHashMap<>();
    in.byRule().forEach((k, v) -> byRule.put(k.id(), v));
    m.put("byRule", byRule);
    m.put("matched", fs.size());
    m.put("findings", fs.stream().limit(n).map(InfraMaps::finding).toList());
    m.put("items", is.stream().limit(n).map(InfraMaps::item).toList());
    m.put("truncated", fs.size() > n || is.size() > n);
    if (in.skipped() > 0) {
      m.put("skipped", in.skipped());
    }
    m.put("certaintyNote", CERTAINTY_NOTE);
    m.put(
        "limits",
        in.empty()
            ? "인프라 사실이 없다 — 인프라·설정 분석(D-122) 전 스냅샷이거나 Dockerfile·K8s·풀 설정이 원문에 없다. " + LIMITS
            : LIMITS);
    return m;
  }

  static Map<String, Object> finding(InfraFinding f) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rule", f.rule().id());
    m.put("title", f.rule().title());
    if (!f.variant().isEmpty()) {
      m.put("variant", f.variant());
    }
    m.put("level", f.level());
    m.put("certainty", f.certainty().label());
    m.put("where", f.where());
    m.put("target", f.target());
    m.put("location", f.location());
    m.put("evidence", f.evidence());
    if (!f.note().isEmpty()) {
      m.put("note", f.note());
    }
    m.put("why", f.rule().why());
    m.put("advice", f.rule().advice());
    return m;
  }

  static Map<String, Object> item(Item i) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("kind", i.kind());
    m.put("name", i.name());
    m.put("location", i.location());
    Map<String, String> a = new LinkedHashMap<>();
    i.attrs().entrySet().stream()
        .filter(e -> !e.getKey().endsWith(".line") && !e.getKey().equals(InfraFact.KIND))
        .sorted(Map.Entry.comparingByKey())
        .forEach(e -> a.put(e.getKey().substring("infra.".length()), e.getValue()));
    m.put("attributes", a);
    return m;
  }

  /** 내보내기 표: 소견 · 컨테이너 · 풀 · 서버·시간 제한 · 규칙. */
  public static List<Sheet> sheets(Infra in) {
    List<Sheet> out = new ArrayList<>();
    out.add(
        new Sheet(
            "인프라 소견",
            "소견 " + in.findings().size() + "건 · " + CERTAINTY_NOTE,
            FINDING_HEADER,
            findingRows(in)));
    out.add(new Sheet("컨테이너", "Dockerfile·compose·K8s", CONTAINER_HEADER, containerRows(in)));
    out.add(new Sheet("커넥션 풀", "풀 설정(대기 (기본) = 설정 없음)", POOL_HEADER, poolRows(in)));
    out.add(new Sheet("서버·시간 제한", "서버·시간 제한·설정·HTTP 클라이언트", SETTING_HEADER, settingRows(in)));
    List<List<String>> rules = new ArrayList<>();
    Map<InfraRule, Long> by = in.byRule();
    for (InfraRule r : InfraRule.values()) {
      rules.add(
          List.of(r.id(), r.title(), String.valueOf(by.getOrDefault(r, 0L)), r.why(), r.advice()));
    }
    out.add(new Sheet("인프라 규칙", LIMITS, List.of("규칙", "이름", "건수", "왜 문제인가", "권고"), rules));
    return out;
  }
}
