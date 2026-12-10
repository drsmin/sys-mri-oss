package io.github.drsmin.sysmri.core.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.agent.AgentTuning.Edge;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.DifficultyScorer;
import io.github.drsmin.sysmri.core.difficulty.DifficultyWeights;
import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternClassifier;
import io.github.drsmin.sysmri.core.pattern.PatternRules;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AgentTuningTest {

  @Test
  void 순환은_고정_조건_Command_엣지를_모두_본다() {
    assertThat(
            AgentTuning.cycle(
                List.of(
                    new Edge("START", "a", "static"),
                    new Edge("a", "b", "conditional"),
                    new Edge("b", "a", "command"),
                    new Edge("a", "END", "conditional"))))
        .isEqualTo("a → b → a");
    assertThat(
            AgentTuning.cycle(
                List.of(new Edge("START", "a", "static"), new Edge("a", "END", "static"))))
        .isEmpty();
    // 대상을 모르는 조건 엣지는 어디로든 간다고 본다
    assertThat(AgentTuning.cycle(List.of(new Edge("a", "*", "conditional")))).isEqualTo("a → a");
  }

  @Test
  void 기준_파일로_중요도를_바꾸고_모르는_키는_거절한다() {
    MriCriteria k =
        MriCriteria.parse(
            "format = sysmri-mri-criteria/1\nagent.loop.limit.level = 높음\nagent.limit.tools = 3\n",
            "t");
    AgentTuningConfig c = MriCriteria.defaults().agentTuning();
    assertThat(c.level(AgentRule.LOOP_LIMIT, null)).isEqualTo("중간");
    assertThat(k.agentTuning().values()).containsEntry("loop.limit.level", "높음");
    assertThat(k.agentTuning().limit("limit.tools", 15)).isEqualTo(3);
    assertThatThrownBy(
            () ->
                MriCriteria.parse(
                    "format = sysmri-mri-criteria/1\nagent.loop.limt.level = 높음\n", "t"))
        .hasMessageContaining("모르는");
  }

  @Test
  void 에이전트가_있으면_결과서에_장과_소견이_들어간다() throws java.io.IOException {
    CodeNode agent =
        new CodeNode(
            "agent:app.graph",
            NodeKind.ENTRYPOINT,
            "python",
            "graph",
            "app.py:10",
            Map.of(
                "entry.type", "agent",
                "agent.kind", "langgraph",
                "agent.nodes", "agent,tools",
                "agent.edges", "START>agent;agent?>tools;agent?>END;tools>agent",
                "agent.tools", "delete_user"));
    CodeNode fn =
        new CodeNode(
            "python:app#delete_user",
            NodeKind.FUNCTION,
            "python",
            "app.delete_user",
            "app.py:3",
            Map.of(
                "agent.tool", "delete_user", "agent.tool.desc.len", "0", "agent.tool.params", "1"));
    CodeGraph g =
        new CodeGraph(
            List.of(agent, fn),
            List.of(
                new CodeEdge(
                    "agent:app.graph",
                    "python:app#delete_user",
                    EdgeKind.ROUTES_TO,
                    io.github.drsmin.sysmri.core.model.EdgeOrigin.STATIC,
                    Map.of("agent.tool", "delete_user"))));
    AgentTuning t = AgentTuning.of(g, MriCriteria.defaults().agentTuning());
    assertThat(t.findings())
        .extracting(f -> f.rule().id())
        .contains("loop.limit", "tool.hitl", "tool.desc");
    assertThat(t.tools().get(0).agents()).containsExactly("graph");
    ClassLoader cl = AgentTuningTest.class.getClassLoader();
    GraphQuery q = new GraphQuery(g);
    Classification c = new PatternClassifier(q, PatternRules.load(cl, List.of())).classifyAll();
    TechStack s = TechStack.of(g, EolTable.load(cl, List.of()));
    DifficultyResult d = new DifficultyScorer(q, c, s, DifficultyWeights.defaults()).score();
    var report =
        MriReports.build(
            new MriInput(
                g, c, s, d, CrudMatrix.of(q, MriReports.CRUD_OPTIONS), Map.of("시스템", "t")));
    assertThat(report.chapters()).extracting(ch -> ch.title()).contains("에이전트 구조와 튜닝 포인트");
    assertThat(report.findings()).extracting(f -> f.key()).contains("agent.tuning");
  }
}
