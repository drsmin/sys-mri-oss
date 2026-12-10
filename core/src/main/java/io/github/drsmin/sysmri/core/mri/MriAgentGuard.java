package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.agent.AgentFinding;
import io.github.drsmin.sysmri.core.agent.AgentRule;
import io.github.drsmin.sysmri.core.agent.AgentTuning;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Agent;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 에이전트 장의 "보안·가드레일 점검표"와 종합 소견 한 줄(D-115). 은행 점검 담당자가 묻는 순서(바깥 내용 → 사람 승인 → 실행 → 응답 검증 → MCP → 키)로,
 * 에이전트마다 한 줄에 모은다. 판정은 {@link AgentRule#SECURITY} 소견을 다시 묶을 뿐 새로 하지 않는다.
 */
final class MriAgentGuard {

  static final String FINDING = "agent.guard";

  /** 점검표 열 = 규칙. */
  private static final List<AgentRule> COLUMNS =
      List.of(
          AgentRule.GUARD_INJECTION,
          AgentRule.TOOL_HITL,
          AgentRule.TOOL_EXEC,
          AgentRule.OUTPUT_GUARD,
          AgentRule.MCP_SERVER);

  private MriAgentGuard() {}

  static List<AgentFinding> security(AgentTuning t) {
    return t.findings().stream().filter(f -> f.rule().security()).toList();
  }

  static Finding finding(AgentTuning t, MriCriteria k) {
    List<AgentFinding> fs = security(t);
    if (fs.isEmpty()) {
      return null;
    }
    long high = fs.stream().filter(f -> f.level().equals("높음")).count();
    Map<String, String> v = new LinkedHashMap<>();
    v.put("agents", String.valueOf(t.agents().size()));
    v.put("count", String.valueOf(fs.size()));
    v.put("high", String.valueOf(high));
    v.put("rules", rules(fs));
    return k.finding(FINDING, high > 0 ? "high" : null, v);
  }

  private static String rules(List<AgentFinding> fs) {
    Map<AgentRule, Long> n = new LinkedHashMap<>();
    for (AgentRule r : AgentRule.values()) {
      long c = fs.stream().filter(f -> f.rule() == r).count();
      if (c > 0) {
        n.put(r, c);
      }
    }
    return n.entrySet().stream()
        .map(e -> e.getKey().title() + " " + e.getValue())
        .collect(Collectors.joining(", "));
  }

  static void of(AgentTuning t, MriCriteria k, int limit, List<Block> b) {
    if (t.agents().isEmpty() && security(t).isEmpty()) {
      return;
    }
    List<AgentFinding> fs = security(t);
    long high = fs.stream().filter(f -> f.level().equals("높음")).count();
    b.add(new Heading("보안·가드레일 점검"));
    MriChapters.text(
        b,
        k.text(
            "agent.guard",
            Map.of("count", String.valueOf(fs.size()), "high", String.valueOf(high))));
    List<List<String>> rows = new ArrayList<>();
    for (Agent a : t.agents()) {
      List<String> row = new ArrayList<>();
      row.add(a.name());
      for (AgentRule r : COLUMNS) {
        row.add(cell(t, a, r));
      }
      rows.add(row);
    }
    List<AgentFinding> secrets = fs.stream().filter(f -> f.rule() == AgentRule.SECRET).toList();
    String note =
        "칸 = 그 에이전트의 소견 수와 가장 높은 중요도, 소견이 없으면 원문에서 본 상태. 키 하드코딩은 에이전트가 아니라 파일 단위라 "
            + (secrets.isEmpty() ? "따로 적었다(없음)." : "따로 적었다(" + secrets.size() + "곳, 소견 표 참고).");
    b.add(
        MriChapters.table(
            "보안·가드레일 점검표",
            note,
            List.of("에이전트", "바깥 내용 → 모델", "위험 동작 사람 승인", "셸·코드 실행", "응답 검증", "MCP 서버"),
            rows,
            limit,
            -1));
  }

  private static String cell(AgentTuning t, Agent a, AgentRule r) {
    List<AgentFinding> mine =
        t.findings().stream()
            .filter(f -> f.rule() == r && AgentTuning.splitAgents(f.agent()).contains(a.name()))
            .toList();
    if (!mine.isEmpty()) {
      String top =
          mine.stream()
              .map(AgentFinding::level)
              .min((x, y) -> Integer.compare(rank(x), rank(y)))
              .orElse("");
      return "소견 " + mine.size() + "건(" + top + ")";
    }
    return switch (r) {
      case TOOL_HITL -> a.hitl().isEmpty() ? "위험 도구 안 보임" : "승인 있음";
      case TOOL_EXEC -> "없음";
      case MCP_SERVER -> "연결 없음";
      case OUTPUT_GUARD -> "검증 있음";
      default -> "이상 없음";
    };
  }

  private static int rank(String level) {
    int i = AgentTuning.LEVELS.indexOf(level);
    return i < 0 ? AgentTuning.LEVELS.size() : i;
  }
}
