package io.github.drsmin.sysmri.core.size;

import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 규모(D-128)의 표·답 — 결과서 장·CLI {@code sysmri size}·MCP {@code system_size}·웹 {@code /api/size} 가 같은
 * 값을 쓴다.
 */
public final class SizeMaps {

  public static final String CERTAINTY_NOTE =
      "확정(문장) = 원문에서 센 줄 수·노드 수 · 추정 = 기능점수(간이법 근사: 물리 테이블을 논리 파일로, 처리 메서드를 단위 프로세스로 봄)·개발원가 참고값";

  public static final String LIMITS =
      "기능점수는 정식 측정(IFPUG·NESMA·간이법 산정 절차)을 대신하지 않는다 — 코드에서 거꾸로 센 근사라 공통코드·이력 테이블까지 논리 파일로 세고, 한 처리 메서드가 여러 기능을 하면 하나로 센다. "
          + "개발원가는 보정계수(size.fp.adjust)를 넣기 전에는 '보정 전' 참고값이고 직접경비·이윤·부가세는 뺐다. 주석 문법은 언어별 근사(한 줄 안 문자열만 건너뜀)이다.";

  public static final List<String> LANG_HEADER =
      List.of("묶음", "언어", "파일", "전체 줄", "코드 줄", "주석 줄", "빈 줄", "주석 비율");
  public static final List<String> MODULE_HEADER =
      List.of("모듈", "파일", "코드 줄", "주석 줄", "시험 코드 줄", "처리 단위", "FP(트랜잭션)");
  public static final List<String> FEATURE_HEADER = List.of("기능", "수", "센 방법");
  public static final List<String> FP_HEADER = List.of("유형", "설명", "수", "가중치", "점수");
  public static final List<String> UNIT_HEADER =
      List.of("처리", "종류", "유형", "근거", "쓰는 테이블", "읽는 테이블", "부르는 곳", "위치");
  public static final List<String> DATA_HEADER = List.of("테이블", "유형", "쓰는 처리", "읽는 처리", "근거");

  private static final Map<String, String> FEATURE_HOW =
      Map.ofEntries(
          Map.entry("화면", "화면 파일·페이지 진입점"),
          Map.entry("API", "REST·HTTP 라우트 진입점"),
          Map.entry("거래코드", "백엔드 거래 식별자(tx.code·mci.id 로 이은 라우팅)"),
          Map.entry("배치 작업", "스케줄러·배치 프레임워크·crontab 등(배치 분석)"),
          Map.entry("에이전트", "LLM 에이전트 그래프(기능점수에서 뺌)"),
          Map.entry("처리 단위", "진입점이 닿는 처리 메서드(같은 메서드는 하나) + 배치"),
          Map.entry("테이블", "SQL·DDL 이 가리키는 테이블"),
          Map.entry("SQL 문", "SQL 파일·코드 안 SQL 문"),
          Map.entry("클래스", "클래스·인터페이스(시험 코드 뺌)"),
          Map.entry("메서드·함수", "메서드·함수(시험 코드 뺌)"));

  private SizeMaps() {}

  /** 천 단위 쉼표(정수) · 소수 첫째 자리. */
  public static String formatted(double v) {
    return num(v);
  }

  static String n(long v) {
    return String.format("%,d", v);
  }

  static String pct(int part, int whole) {
    return whole == 0 ? "0%" : Math.round(part * 1000.0 / whole) / 10.0 + "%";
  }

  static String num(double v) {
    return v == Math.rint(v) ? n((long) v) : String.format("%,.1f", v);
  }

  /** 언어별 업무 소스량(묶음 → 코드 줄 순) + 합계 행. 쓰임새를 고르면 그것만. */
  public static List<List<String>> langRows(Size s, String role) {
    Map<String, Object[]> acc = new LinkedHashMap<>();
    for (SizeFact.Row r : s.rows()) {
      if (!r.role().equals(role)) {
        continue;
      }
      Object[] v =
          acc.computeIfAbsent(
              r.lang(), k -> new Object[] {r.group(), r.label(), 0, SizeCount.ZERO});
      v[2] = (int) v[2] + r.files();
      v[3] = ((SizeCount) v[3]).plus(r.n());
    }
    List<Object[]> vs = new ArrayList<>(acc.values());
    vs.sort(
        (a, b) -> {
          int g =
              Integer.compare(SizeLang.groupRank((String) a[0]), SizeLang.groupRank((String) b[0]));
          return g != 0 ? g : Integer.compare(((SizeCount) b[3]).code(), ((SizeCount) a[3]).code());
        });
    List<List<String>> rows = new ArrayList<>();
    int files = 0;
    SizeCount t = SizeCount.ZERO;
    for (Object[] v : vs) {
      SizeCount c = (SizeCount) v[3];
      rows.add(row((String) v[0], (String) v[1], (int) v[2], c));
      files += (int) v[2];
      t = t.plus(c);
    }
    if (rows.size() > 1) {
      rows.add(row("합계", "", files, t));
    }
    return rows;
  }

  private static List<String> row(String group, String label, int files, SizeCount c) {
    return List.of(
        group,
        label,
        n(files),
        n(c.lines()),
        n(c.code()),
        n(c.comment()),
        n(c.blank()),
        pct(c.comment(), c.code() + c.comment()));
  }

  public static List<List<String>> moduleRows(Size s) {
    List<List<String>> rows = new ArrayList<>();
    for (Size.Module m : s.modules()) {
      rows.add(
          List.of(
              m.name().equals(".") ? "(루트)" : m.name(),
              n(m.files()),
              n(m.code()),
              n(m.comment()),
              n(m.testCode()),
              kinds(m.kinds()),
              num(m.fp())));
    }
    return rows;
  }

  private static String kinds(Map<String, Long> k) {
    if (k.isEmpty()) {
      return "-";
    }
    List<String> out = new ArrayList<>();
    k.forEach((a, b) -> out.add(a + " " + b));
    return String.join(" · ", out);
  }

  public static List<List<String>> featureRows(Size s) {
    List<List<String>> rows = new ArrayList<>();
    s.features().forEach((k, v) -> rows.add(List.of(k, n(v), FEATURE_HOW.getOrDefault(k, ""))));
    return rows;
  }

  public static List<List<String>> fpRows(Size s) {
    Map<SizeFp.Type, Long> by = s.byType();
    List<List<String>> rows = new ArrayList<>();
    for (SizeFp.Type t : SizeFp.Type.values()) {
      if (t == SizeFp.Type.NONE) {
        continue;
      }
      rows.add(
          List.of(
              t.name(),
              t.label(),
              n(by.get(t)),
              num(s.cfg().weight(t)),
              num(Math.round(s.points(t) * 10) / 10.0)));
    }
    rows.add(List.of("합계", "기능점수(간이법 근사)", "", "", num(s.fp())));
    if (by.get(SizeFp.Type.NONE) > 0) {
      rows.add(List.of("(뺌)", "테이블에 닿지 않는 처리", n(by.get(SizeFp.Type.NONE)), "0", "0"));
    }
    return rows;
  }

  public static List<List<String>> unitRows(List<SizeFp.Unit> us) {
    List<List<String>> rows = new ArrayList<>();
    for (SizeFp.Unit u : us) {
      rows.add(
          List.of(
              u.name(),
              u.kind(),
              u.type() == SizeFp.Type.NONE ? "-" : u.type().name(),
              u.why(),
              String.join(", ", u.writes()),
              String.join(", ", u.reads()),
              String.join(", ", u.entries()),
              u.location()));
    }
    return rows;
  }

  public static List<List<String>> dataRows(Size s) {
    List<List<String>> rows = new ArrayList<>();
    for (SizeFp.Data d : s.data()) {
      rows.add(List.of(d.table(), d.type().name(), n(d.writers()), n(d.readers()), d.why()));
    }
    return rows;
  }

  /** 개발원가 참고 문장. */
  public static String cost(Size s) {
    SizeConfig c = s.cfg();
    return "기능점수 "
        + num(s.fp())
        + " × 단가 "
        + n(c.price())
        + "원"
        + (c.adjust() == 1.0 ? "" : " × 보정 " + c.adjust())
        + " = "
        + n(s.cost())
        + "원"
        + (c.adjust() == 1.0 ? "(보정 전)" : "")
        + " · 단가 근거: "
        + c.priceBasis();
  }

  /** 요약(답·결과서 개요가 같이 쓴다). */
  public static Map<String, Object> summary(Size s) {
    SizeCount main = s.total(SizeFact.MAIN);
    SizeCount test = s.total(SizeFact.TEST);
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("files", s.files(SizeFact.MAIN));
    m.put("lines", main.lines());
    m.put("code", main.code());
    m.put("comment", main.comment());
    m.put("blank", main.blank());
    m.put("testFiles", s.files(SizeFact.TEST));
    m.put("testCode", test.code());
    m.put("generatedCode", s.total(SizeFact.GENERATED).code());
    m.put("externalCode", s.total(SizeFact.EXTERNAL).code());
    Map<String, Integer> groups = new LinkedHashMap<>();
    s.byGroup().forEach((k, v) -> groups.put(k, v.code()));
    m.put("codeByGroup", groups);
    m.put("features", s.features());
    Map<String, Object> fp = new LinkedHashMap<>();
    s.byType().forEach((k, v) -> fp.put(k.name(), v));
    fp.put("fp", s.fp());
    fp.put("dataPoints", Math.round(s.dataPoints() * 10) / 10.0);
    fp.put("transactionPoints", Math.round(s.transactionPoints() * 10) / 10.0);
    fp.put("method", "간이법(평균 복잡도) 근사");
    fp.put("price", s.cfg().price());
    fp.put("adjust", s.cfg().adjust());
    fp.put("cost", s.cost());
    fp.put("costNote", cost(s));
    fp.put("locPerFp", s.locPerFp());
    Map<String, Double> weights = new LinkedHashMap<>();
    for (SizeFp.Type t : SizeFp.Type.values()) {
      if (t != SizeFp.Type.NONE) {
        weights.put(t.name(), s.cfg().weight(t));
      }
    }
    fp.put("weights", weights);
    m.put("functionPoints", fp);
    return m;
  }

  /**
   * 거르기: 종류(화면·API·거래코드·배치)·유형(EI·EO·EQ·NONE)·낱말.
   *
   * @param kind 비면 전부
   * @param type 비면 전부
   * @param q 비면 전부
   */
  public record Filter(String kind, String type, String q) {
    public static final Filter ALL = new Filter("", "", "");

    Predicate<SizeFp.Unit> units() {
      return u ->
          (blank(kind) || u.kind().equals(kind.strip()))
              && (blank(type)
                  || u.type().name().equalsIgnoreCase(type.strip())
                  || u.type().label().equals(type.strip()))
              && (blank(q)
                  || (u.name()
                          + " "
                          + u.entries()
                          + " "
                          + u.location()
                          + " "
                          + u.writes()
                          + u.reads())
                      .toLowerCase(java.util.Locale.ROOT)
                      .contains(q.strip().toLowerCase(java.util.Locale.ROOT)));
    }

    private static boolean blank(String s) {
      return s == null || s.isBlank();
    }
  }

  /** MCP·웹·CLI json 의 답. */
  public static Map<String, Object> answer(Size s, Filter filter, int limit) {
    int lim = Math.max(0, limit);
    List<SizeFp.Unit> us = s.units().stream().filter(filter.units()).toList();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("summary", summary(s));
    m.put("languages", table(LANG_HEADER, langRows(s, SizeFact.MAIN)));
    m.put("modules", table(MODULE_HEADER, moduleRows(s)));
    m.put("matched", us.size());
    m.put("units", us.stream().limit(lim).map(SizeMaps::unit).toList());
    m.put("data", s.data().stream().limit(lim).map(SizeMaps::data).toList());
    m.put("truncated", us.size() > lim || s.data().size() > lim);
    m.put("certaintyNote", CERTAINTY_NOTE);
    m.put(
        "limits",
        s.scanned()
            ? LIMITS
            : "소스량 사실이 없다 — 규모 측정(D-128) 전 스냅샷이라 줄 수는 0 이다(기능 수·기능점수는 그래프로 셌다). 다시 analyze 한다. "
                + LIMITS);
    return m;
  }

  private static List<Map<String, String>> table(List<String> header, List<List<String>> rows) {
    List<Map<String, String>> out = new ArrayList<>();
    for (List<String> r : rows) {
      Map<String, String> m = new LinkedHashMap<>();
      for (int i = 0; i < header.size(); i++) {
        m.put(header.get(i), r.get(i));
      }
      out.add(m);
    }
    return out;
  }

  private static Map<String, Object> unit(SizeFp.Unit u) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("name", u.name());
    m.put("kind", u.kind());
    m.put("type", u.type().name());
    m.put("why", u.why());
    m.put("writes", u.writes());
    m.put("reads", u.reads());
    m.put("entries", u.entries());
    m.put("module", u.module());
    m.put("location", u.location());
    return m;
  }

  private static Map<String, Object> data(SizeFp.Data d) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("table", d.table());
    m.put("type", d.type().name());
    m.put("writers", d.writers());
    m.put("readers", d.readers());
    m.put("why", d.why());
    return m;
  }

  /** xlsx·md 시트. */
  public static List<Sheet> sheets(Size s) {
    List<Sheet> out = new ArrayList<>();
    out.add(new Sheet("언어별 소스량", "업무 코드(시험·생성·들여온 코드 뺌)", LANG_HEADER, langRows(s, SizeFact.MAIN)));
    List<List<String>> test = langRows(s, SizeFact.TEST);
    if (!test.isEmpty()) {
      out.add(new Sheet("시험 코드", "src/test·test_*.py·*.test.ts 등", LANG_HEADER, test));
    }
    out.add(new Sheet("모듈별 규모", "FP 는 트랜잭션 기능만", MODULE_HEADER, moduleRows(s)));
    out.add(new Sheet("기능 수", "그래프 노드로 셈", FEATURE_HEADER, featureRows(s)));
    out.add(new Sheet("기능점수(추정)", cost(s), FP_HEADER, fpRows(s)));
    out.add(new Sheet("처리 단위", "트랜잭션 기능 근거", UNIT_HEADER, unitRows(s.units())));
    out.add(new Sheet("데이터 기능", "테이블 = 논리 파일로 본 근사", DATA_HEADER, dataRows(s)));
    return out;
  }
}
