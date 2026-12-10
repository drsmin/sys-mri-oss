package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.agent.AgentFinding;
import io.github.drsmin.sysmri.core.agent.AgentRag;
import io.github.drsmin.sysmri.core.agent.AgentRag.Part;
import io.github.drsmin.sysmri.core.agent.AgentRag.Search;
import io.github.drsmin.sysmri.core.agent.AgentRagMaps;
import io.github.drsmin.sysmri.core.agent.AgentTuning;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 에이전트 장의 "RAG 파이프라인" 절(D-118): 문장 하나 + 부품 표(단계·클래스·위치·에이전트·설정·소견) + 검색 실측 표(트레이스가 있을 때). 판정은
 * {@code rag.*} 소견을 부품 줄에 붙일 뿐 새로 하지 않는다.
 */
final class MriAgentRag {

  private MriAgentRag() {}

  static void of(AgentTuning t, MriCriteria k, int limit, List<Block> b) {
    AgentRag r = t.rag();
    if (r.isEmpty()) {
      return;
    }
    List<AgentFinding> fs = t.findings().stream().filter(f -> f.rule().rag()).toList();
    b.add(new Heading("RAG 파이프라인"));
    MriChapters.text(
        b,
        k.text(
            "agent.rag",
            Map.of(
                "parts", String.valueOf(r.parts().size()),
                "retrievers", String.valueOf(r.of("retriever").size()),
                "rerankers", String.valueOf(r.of("reranker").size()),
                "count", String.valueOf(fs.size()))));
    List<List<String>> rows = new ArrayList<>();
    for (Part p : r.parts()) {
      rows.add(
          List.of(
              AgentRagMaps.kindName(p.kind()),
              p.get("class"),
              p.location(),
              String.join(",", p.agents()),
              AgentRagMaps.summary(p),
              findings(fs, p)));
    }
    b.add(
        MriChapters.table(
            "RAG 부품",
            "'(기본값)' = 원문에 값을 안 써서 프레임워크 기본값이 쓰인다. 토큰 청크는 1토큰≈4자로 어림해 기준과 견준다.",
            List.of("단계", "클래스", "위치", "에이전트", "설정", "소견"),
            rows,
            limit,
            -1));
    if (!r.searches().isEmpty()) {
      List<List<String>> ss = new ArrayList<>();
      for (Search s : r.searches()) {
        ss.add(
            List.of(
                s.name(),
                String.valueOf(s.calls()),
                num(s.ms().p95()),
                s.docs() < 0 ? "-" : num(s.docs()),
                s.chars() < 0 ? "-" : num(s.chars())));
      }
      b.add(
          MriChapters.table(
              "검색 단계 실측",
              "트레이스의 검색(retriever) 런. 문서 수·본문 글자는 검색이 돌려준 것(모델 입력에 그대로 들어간다).",
              List.of("검색", "호출", "p95 ms", "평균 문서 수", "평균 본문 글자"),
              ss,
              limit,
              -1));
    }
  }

  private static String findings(List<AgentFinding> fs, Part p) {
    List<String> out = new ArrayList<>();
    for (AgentFinding f : fs) {
      if (f.target().equals(p.id())) {
        out.add(f.rule().title() + "(" + f.level() + ")");
      }
    }
    return out.isEmpty() ? "-" : String.join(", ", out);
  }

  private static String num(double d) {
    return d == Math.rint(d) ? String.valueOf((long) d) : String.format(Locale.ROOT, "%.1f", d);
  }
}
