package io.github.drsmin.sysmri.core.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** RAG 검색 단계 실측(D-118): 트레이스의 검색 런 문서 수·글자 수·시간으로 rag.k 를 확정(실측)으로, 느리면 rag.slow. */
class AgentRagTraceTest {

  private static CodeGraph graph(String k) {
    CodeNode ret =
        new CodeNode(
            "rag:kb.py:9",
            NodeKind.CONTAINER,
            "python",
            "as_retriever k=" + k,
            "kb.py:9",
            Map.of(
                "rag.kind", "retriever",
                "rag.class", "as_retriever",
                "rag.framework", "langchain",
                "rag.k", k,
                "rag.owner", "file:kb.py"));
    return new CodeGraph(List.of(ret), List.of());
  }

  /** 검색 런 3개(문서 n 개, 본문 각 chars 자, ms). */
  private static AgentTraces traces(int n, int chars, int ms) {
    StringBuilder runs = new StringBuilder("[");
    for (int i = 0; i < 3; i++) {
      StringBuilder docs = new StringBuilder();
      for (int d = 0; d < n; d++) {
        docs.append(d == 0 ? "" : ",")
            .append("{\"page_content\":\"")
            .append("가".repeat(chars))
            .append("\"}");
      }
      runs.append(i == 0 ? "" : ",")
          .append(
              """
              {"id":"r%d","trace_id":"t%d","name":"VectorStoreRetriever","run_type":"retriever",
               "start_time":"2026-12-05T00:00:00.000","end_time":"2026-12-05T00:00:0%d.%03d",
               "outputs":{"documents":[%s]}}
              """
                  .formatted(i, i, ms / 1000, ms % 1000, docs));
    }
    return AgentTraces.of(runs.append("]").toString(), "runs.json");
  }

  private static AgentTuning tuning(String k, AgentTraces t) {
    return AgentTuning.of(graph(k), MriCriteria.defaults().agentTuning(), t);
  }

  @Test
  void 트레이스_문서가_많으면_k_소견이_실측으로_오른다() {
    AgentTuning t = tuning("4", traces(12, 900, 300));
    AgentRag.Search s = t.rag().searches().get(0);
    assertThat(s.calls()).isEqualTo(3);
    assertThat(s.docs()).isEqualTo(12.0);
    assertThat(s.chars()).isEqualTo(10800.0);
    AgentFinding k =
        t.findings().stream().filter(f -> f.rule() == AgentRule.RAG_K).findFirst().orElseThrow();
    assertThat(k.certainty()).isEqualTo(Certainty.MEASURED);
    assertThat(k.evidence()).contains("평균 문서 12개");
    assertThat(t.findings()).noneMatch(f -> f.rule() == AgentRule.RAG_SLOW);
  }

  @Test
  void 검색이_느리면_rag_slow() {
    AgentTuning t = tuning("4", traces(3, 100, 2500));
    AgentFinding slow =
        t.findings().stream().filter(f -> f.rule() == AgentRule.RAG_SLOW).findFirst().orElseThrow();
    assertThat(slow.certainty()).isEqualTo(Certainty.MEASURED);
    assertThat(slow.target()).isEqualTo("rag:kb.py:9");
    assertThat(slow.evidence()).contains("p95 2500ms");
    // 문서 3개·300자 — k 소견(기본값 아님, 4 ≤ 10)은 없다
    assertThat(t.findings()).noneMatch(f -> f.rule() == AgentRule.RAG_K);
  }

  @Test
  void 트레이스가_없으면_검색_실측도_없다() {
    AgentTuning t = tuning("4", AgentTraces.none());
    assertThat(t.rag().searches()).isEmpty();
    assertThat(t.isEmpty()).isFalse();
  }
}
