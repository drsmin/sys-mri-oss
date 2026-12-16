package io.github.drsmin.sysmri.core.security;

import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 코드 보안 점검(D-119) → JSON 지도(MCP {@code code_security}·웹 {@code /api/sast}·CLI {@code sast --format
 * json})·표.
 */
public final class SastMaps {

  /** 확인 수준 설명(답·결과서에 같은 문구). */
  public static final String CERTAINTY_NOTE =
      "확정(문장) = 원문 한 문장에 그 모양이 분명히 있음(입력 식이 위험한 호출에 바로 들어감·약한 알고리즘 이름·평문 비밀값) · "
          + "추정 = 변수로 이어 본 것(파일 안 위에서 아래로만 따라가 메서드·검증 함수를 모름)이나 이름으로 미루어 본 것(확인 필요)";

  /** 한계 설명. */
  public static final String LIMITS =
      "정적 규칙 점검이다: 데이터 흐름은 파일 하나 안에서만 따라가고 메서드·클래스를 넘는 흐름, 입력 검증·이스케이프 함수, 프레임워크 필터(XSS 필터·"
          + "WAF)는 보지 않는다. 소견이 없다고 안전하다는 뜻이 아니며, 인증·권한·세션 같은 설계 취약점은 이 점검 범위 밖이다.";

  private SastMaps() {}

  /**
   * 걸러서.
   *
   * @param rule 규칙 id(비면 전부)
   * @param level 이 중요도 이상(비면 전부)
   * @param certainty 확인 수준(statement·inferred 또는 한글, 비면 전부)
   * @param text 위치·근거·메서드·화면에 든 낱말(비면 전부)
   * @param limit 소견 행 상한
   */
  public static Map<String, Object> answer(
      Sast s, String rule, String level, String certainty, String text, int limit) {
    return answer(s, new Filter(rule, level, certainty, text, null), limit);
  }

  /**
   * 거르기 조건.
   *
   * @param rule 규칙 id(비면 전부)
   * @param level 이 중요도 이상(비면 전부)
   * @param certainty 확인 수준(statement·inferred 또는 한글, 비면 전부)
   * @param text 위치·근거·메서드·화면에 든 낱말(비면 전부)
   * @param tool 도구 이름(sys-mri·SpotBugs 등, 대소문자 무시) 또는 {@code overlap}(sys-mri 와 외부 도구가 함께)·{@code
   *     external}(외부 도구만 낸 것), D-144. 비면 전부
   */
  public record Filter(String rule, String level, String certainty, String text, String tool) {

    Predicate<SastFinding> predicate() {
      Predicate<SastFinding> keep = f -> true;
      if (given(rule)) {
        SastRule r = SastRule.of(rule.trim());
        keep = keep.and(f -> f.rule() == r);
      }
      if (given(level)) {
        int max = Sast.rank(level.trim());
        if (max >= Sast.LEVELS.size()) {
          throw new IllegalArgumentException("level 은 높음·중간·참고(high·medium·info) 중 하나다: " + level);
        }
        keep = keep.and(f -> Sast.rank(f.level()) <= max);
      }
      if (given(certainty)) {
        Certainty c = Certainty.of(certainty.trim());
        keep = keep.and(f -> f.certainty() == c);
      }
      if (given(text)) {
        String w = text.trim().toLowerCase(Locale.ROOT);
        keep = keep.and(f -> haystack(f).contains(w));
      }
      return given(tool) ? keep.and(tool(tool.trim())) : keep;
    }

    private static boolean given(String v) {
      return v != null && !v.isBlank();
    }

    private static String haystack(SastFinding f) {
      return String.join(
              " ", f.location(), f.evidence(), f.note(), f.owner(), String.join(" ", f.entries()))
          .toLowerCase(Locale.ROOT);
    }

    private static Predicate<SastFinding> tool(String t) {
      return switch (t.toLowerCase(Locale.ROOT)) {
        case "overlap", "겹침" -> SastFinding::overlapped;
        case "external", "외부" -> SastFinding::externalOnly;
        default -> f -> f.tools().stream().anyMatch(x -> x.equalsIgnoreCase(t));
      };
    }
  }

  /** 걸러서. */
  public static Map<String, Object> answer(Sast s, Filter filter, int limit) {
    Predicate<SastFinding> keep = filter.predicate();
    List<SastFinding> fs = s.findings().stream().filter(keep).toList();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("scanned", s.scanned());
    m.put("files", s.files());
    m.put("total", s.findings().size());
    m.put("filesWithFindings", s.filesWithFindings());
    m.put("byLevel", s.byLevel());
    Map<String, Long> byC = new LinkedHashMap<>();
    s.byCertainty().forEach((k, v) -> byC.put(k.label(), v));
    m.put("byCertainty", byC);
    Map<String, Long> byRule = new LinkedHashMap<>();
    s.byRule().forEach((k, v) -> byRule.put(k.id(), v));
    m.put("byRule", byRule);
    if (s.hasTools()) {
      m.put("byTool", s.byTool());
      m.put("tools", s.tools().stream().map(SastMaps::tool).toList());
      m.put("overlap", s.findings().stream().filter(SastFinding::overlapped).count());
      m.put("externalOnly", s.findings().stream().filter(SastFinding::externalOnly).count());
    }
    m.put("matched", fs.size());
    List<Map<String, Object>> rows = new ArrayList<>();
    fs.stream().limit(Math.max(0, limit)).forEach(f -> rows.add(finding(f)));
    m.put("findings", rows);
    m.put("truncated", fs.size() > rows.size());
    m.put("certaintyNote", CERTAINTY_NOTE);
    m.put(
        "limits",
        s.scannedAny()
            ? LIMITS
            : "이 스냅샷은 코드 보안 점검(D-119) 전에 분석해 매퍼 ${} 소견만 있다. 다시 분석하면 전 규칙이 걸린다. " + LIMITS);
    return m;
  }

  static Map<String, Object> tool(SastTool t) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("name", t.name());
    if (!t.version().isEmpty()) {
      m.put("version", t.version());
    }
    m.put("source", t.source());
    m.put("total", t.total());
    m.put("kept", t.kept());
    m.put("skipped", t.skipped());
    m.put("suppressed", t.suppressed());
    m.put("unplaced", t.unplaced());
    m.put("overlap", t.overlap());
    m.put("only", t.only());
    return m;
  }

  /** 도구 칸 한 줄: "sys-mri + SpotBugs". */
  public static String tools(SastFinding f) {
    return String.join(" + ", f.tools());
  }

  static Map<String, Object> finding(SastFinding f) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rule", f.rule().id());
    m.put("title", f.rule().title());
    m.put("cwe", f.rule().cwe());
    if (!f.variant().isEmpty()) {
      m.put("variant", f.variant());
    }
    m.put("level", f.level());
    m.put("certainty", f.certainty().label());
    m.put("location", f.location());
    m.put("evidence", f.evidence());
    if (!f.note().isEmpty()) {
      m.put("note", f.note());
    }
    if (!f.owner().isEmpty()) {
      m.put("owner", f.owner());
    }
    m.put("entries", f.entries());
    m.put("tools", f.tools());
    if (!f.toolRules().isEmpty()) {
      m.put("toolRules", f.toolRules());
    }
    m.put("why", f.rule().why());
    m.put("advice", f.rule().advice());
    return m;
  }

  /** 내보내기 표(xlsx·md): 소견 전체 · 규칙 설명. */
  public static List<Sheet> sheets(Sast s) {
    List<Sheet> out = new ArrayList<>();
    List<List<String>> rows = new ArrayList<>();
    for (SastFinding f : s.findings()) {
      rows.add(
          List.of(
              f.level(),
              f.certainty().label(),
              f.rule().title(),
              f.rule().cwe(),
              f.location(),
              f.evidence(),
              f.note(),
              f.owner(),
              String.join(", ", f.entries()),
              tools(f),
              String.join(", ", f.toolRules())));
    }
    out.add(
        new Sheet(
            "코드 보안 소견",
            "점검 파일 " + s.files() + "개 · 소견 " + s.findings().size() + "건",
            List.of(
                "중요도", "확인 수준", "규칙", "CWE", "위치", "근거", "입력·조합", "담은 곳", "화면·거래", "도구", "도구 규칙"),
            rows));
    if (s.hasTools()) {
      List<List<String>> trows = new ArrayList<>();
      for (SastTool t : s.tools()) {
        trows.add(
            List.of(
                t.name(),
                t.version(),
                t.source(),
                String.valueOf(t.total()),
                String.valueOf(t.kept()),
                String.valueOf(t.overlap()),
                String.valueOf(t.only()),
                String.valueOf(t.skipped()),
                String.valueOf(t.suppressed()),
                String.valueOf(t.unplaced())));
      }
      out.add(
          new Sheet(
              "외부 도구 결과",
              "SARIF·SonarQube·SpotBugs 결과를 합친 요약(D-144)",
              List.of(
                  "도구", "판", "파일", "결과", "보안 소견", "sys-mri 와 겹침", "도구만", "보안 아님", "억제", "경로 못 찾음"),
              trows));
    }
    List<List<String>> rules = new ArrayList<>();
    Map<SastRule, Long> by = s.byRule();
    for (SastRule r : SastRule.values()) {
      rules.add(
          List.of(
              r.id(),
              r.title(),
              r.cwe(),
              String.valueOf(by.getOrDefault(r, 0L)),
              r.why(),
              r.advice()));
    }
    out.add(new Sheet("코드 보안 규칙", "", List.of("규칙", "이름", "CWE", "건수", "왜 문제인가", "권고"), rules));
    return out;
  }
}
