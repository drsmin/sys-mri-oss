package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.agent.AgentCostMaps;
import io.github.drsmin.sysmri.core.agent.AgentMeasured;
import io.github.drsmin.sysmri.core.agent.AgentMeasuredMaps;
import io.github.drsmin.sysmri.core.agent.AgentTuning;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.List;
import java.util.Map;

/**
 * 결과서 에이전트 장의 "실측(트레이스)" 절(D-109)과 "비용·지연 추정" 절(D-114). 트레이스가 붙었을 때만. 표는 {@link AgentMeasuredMaps}
 * 와 같다.
 */
final class MriAgentMeasured {

  private MriAgentMeasured() {}

  static void of(AgentTuning t, int limit, MriCriteria k, List<Block> b) {
    AgentMeasured m = t.measured();
    b.add(new Heading("실측(실행 트레이스)"));
    MriChapters.text(
        b,
        k.text(
            "agent.measured",
            Map.of(
                "sources", String.join(", ", m.sources()),
                "spans", String.valueOf(m.spans()),
                "runs", String.valueOf(m.matchedRuns()),
                "unmatched", String.valueOf(m.unmatchedRuns()),
                "measured", String.valueOf(t.byCertainty().getOrDefault(Certainty.MEASURED, 0L)))));
    for (Sheet s : AgentMeasuredMaps.sheets(m)) {
      b.add(MriChapters.table(s.title(), s.note(), s.header(), s.rows(), limit, -1));
    }
    if (m.cost().isEmpty()) {
      return;
    }
    b.add(new Heading("비용·지연 추정"));
    MriChapters.text(
        b,
        k.text(
            "agent.cost",
            Map.of("summary", AgentCostMaps.summary(m.cost()), "date", m.cost().priceDate())));
    for (Sheet s : AgentCostMaps.sheets(m.cost())) {
      b.add(MriChapters.table(s.title(), s.note(), s.header(), s.rows(), limit, -1));
    }
  }
}
