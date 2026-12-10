package io.github.drsmin.sysmri.core.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.agent.AgentTraces.Span;
import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AgentTracesTest {

  /** 순환(agent ⇄ tools)·상한 없음·메시지 쌓기·위험 도구·timeout 없는 모델이 있는 그래프. */
  static CodeGraph graph() {
    CodeNode agent =
        new CodeNode(
            "agent:app.graph",
            NodeKind.ENTRYPOINT,
            "python",
            "support",
            "app.py:40",
            Map.of(
                "entry.type", "agent",
                "agent.kind", "langgraph",
                "agent.nodes", "agent,tools",
                "agent.edges", "START>agent;agent?>tools;agent?>END;tools>agent",
                "agent.tools", "delete_user",
                "agent.messages", "add_messages",
                "agent.models", "llm:app.py:5"));
    CodeNode fn =
        new CodeNode(
            "python:app#call_model",
            NodeKind.FUNCTION,
            "python",
            "app.call_model",
            "app.py:20",
            Map.of());
    CodeNode tool =
        new CodeNode(
            "python:app#delete_user",
            NodeKind.FUNCTION,
            "python",
            "app.delete_user",
            "app.py:3",
            Map.of(
                "agent.tool", "delete_user",
                "agent.tool.desc.len", "40",
                "agent.tool.desc", "Delete a user account by id permanently.",
                "agent.tool.params", "1",
                "agent.tool.params.doc", "1"));
    CodeNode llm =
        new CodeNode(
            "llm:app.py:5",
            NodeKind.CONTAINER,
            "python",
            "ChatOpenAI",
            "app.py:5",
            Map.of("llm.class", "ChatOpenAI", "llm.model", "gpt-4o-mini", "llm.temperature", "0"));
    return new CodeGraph(
        List.of(agent, fn, tool, llm),
        List.of(
            new CodeEdge(
                "agent:app.graph",
                "python:app#call_model",
                EdgeKind.ROUTES_TO,
                EdgeOrigin.STATIC,
                Map.of("agent.node", "agent")),
            new CodeEdge(
                "agent:app.graph",
                "python:app#delete_user",
                EdgeKind.ROUTES_TO,
                EdgeOrigin.STATIC,
                Map.of("agent.tool", "delete_user"))));
  }

  /**
   * LangSmith 런 하나(JSON).
   *
   * @param who "id|trace|parent|name|run_type|node|step" (parent·node 는 비면 없음)
   * @param when "시작초-끝초"(10:00 기준, 예 "01.000-04.000")
   */
  static String run(String who, String when, String extra, String error) {
    String[] w = who.split("\\|", -1);
    String[] t = when.split("-");
    String parent = w[2];
    String type = w[4];
    String node = w[5];
    return "{\"id\":\""
        + w[0]
        + "\",\"trace_id\":\""
        + w[1]
        + "\",\"parent_run_id\":"
        + (parent.isEmpty() ? "null" : "\"" + parent + "\"")
        + ",\"name\":\""
        + w[3]
        + "\",\"run_type\":\""
        + type
        + "\",\"start_time\":\"2026-12-04T10:00:"
        + t[0]
        + "Z\",\"end_time\":\"2026-12-04T10:00:"
        + t[1]
        + "Z\",\"error\":"
        + (error == null ? "null" : "\"" + error + "\"")
        + ",\"extra\":{\"metadata\":{\"thread_id\":\"th1\""
        + (node.isEmpty() ? "" : ",\"langgraph_node\":\"" + node + "\",\"langgraph_step\":" + w[6])
        + (type.equals("llm") ? ",\"ls_model_name\":\"gpt-4o-mini\"" : "")
        + "}}"
        + extra
        + "}";
  }

  /** 12단계를 돈 실행 하나(모델 호출 입력 토큰이 늘고, 마지막 도구가 실패해 실행 전체가 오류). */
  static String langsmith() {
    List<String> runs = new ArrayList<>();
    runs.add(run("r|T1||support|chain||0", "00.000-50.000", "", "ValueError"));
    int sec = 1;
    for (int step = 1; step <= 12; step += 2) {
      String n = "n" + step;
      runs.add(run(n + "|T1|r|agent|chain|agent|" + step, span(sec, sec + 3), "", null));
      long in = 200L * step;
      runs.add(
          run(
              "l" + step + "|T1|" + n + "|ChatOpenAI|llm||0",
              span(sec, sec + 3),
              ",\"outputs\":{\"generations\":[[{\"message\":{\"kwargs\":{\"usage_metadata\":"
                  + "{\"input_tokens\":"
                  + in
                  + ",\"output_tokens\":20}}}}]]}",
              null));
      String t = "t" + step;
      runs.add(run(t + "|T1|r|tools|chain|tools|" + (step + 1), span(sec + 3, sec + 4), "", null));
      boolean last = step == 11;
      runs.add(
          run(
              "d" + step + "|T1|" + t + "|delete_user|tool||0",
              span(sec + 3, sec + 4),
              "",
              last ? "TimeoutError: backend timed out" : null));
      sec += 5;
    }
    return "[" + String.join(",", runs) + "]";
  }

  private static String span(int from, int to) {
    return String.format("%02d.000-%02d.000", from, to);
  }

  @Test
  void LangSmith_런을_읽고_노드를_물려받는다() {
    AgentTraces t = AgentTraces.of(langsmith(), "runs.json");
    Span llm = t.spans().stream().filter(s -> s.id().equals("l3")).findFirst().orElseThrow();
    assertThat(llm.kind()).isEqualTo("llm");
    assertThat(llm.node()).isEqualTo("agent"); // 부모 노드 스팬에서
    assertThat(llm.step()).isEqualTo(3);
    assertThat(llm.in()).isEqualTo(600);
    assertThat(llm.out()).isEqualTo(20);
    assertThat(llm.model()).isEqualTo("gpt-4o-mini");
    assertThat(llm.ms()).isEqualTo(3000.0);
    assertThat(llm.thread()).isEqualTo("th1");
  }

  @Test
  void 기준을_넘은_정적_소견은_확정_실측으로_오르고_실측_소견이_더해진다() {
    AgentTuning t =
        AgentTuning.of(
            graph(),
            MriCriteria.defaults().agentTuning(),
            AgentTraces.of(langsmith(), "runs.json"));
    AgentMeasured m = t.measured();
    assertThat(m.agents()).hasSize(1);
    assertThat(m.agents().get(0).match()).isEqualTo("이름");
    assertThat(m.agents().get(0).maxSteps()).isEqualTo(12);
    assertThat(m.agents().get(0).failed()).isEqualTo(1);
    AgentFinding loop = find(t, "loop.limit");
    assertThat(loop.certainty()).isEqualTo(Certainty.MEASURED);
    assertThat(loop.evidence()).contains("실측: 실행 1번 최대 12단계");
    AgentFinding msgs = find(t, "messages.unbounded");
    assertThat(msgs.certainty()).isEqualTo(Certainty.MEASURED); // 200 → 2,200 = 11배
    assertThat(msgs.evidence()).contains("200 → 2,200");
    AgentFinding err = find(t, "trace.error");
    assertThat(err.certainty()).isEqualTo(Certainty.MEASURED);
    assertThat(err.level()).isEqualTo("높음"); // 실행 전체를 끝낸 실패
    assertThat(err.location()).isEqualTo("app.py:3");
    assertThat(err.evidence()).contains("TimeoutError");
    // 정적 근거가 없는 규칙은 손대지 않는다
    assertThat(find(t, "tool.hitl").certainty()).isEqualTo(Certainty.INFERRED);
    assertThat(AgentTuningMaps.sheets(t)).extracting(s -> s.title()).contains("실측: 노드", "실측: 도구");
  }

  @Test
  void 기준에_못_미치면_확인_수준은_그대로_두고_근거에만_적는다() {
    MriCriteria k =
        MriCriteria.parse(
            "format = sysmri-mri-criteria/1\nagent.limit.trace.steps = 50\nagent.limit.trace.growth = 20\n",
            "t");
    AgentTuning t =
        AgentTuning.of(graph(), k.agentTuning(), AgentTraces.of(langsmith(), "runs.json"));
    AgentFinding loop = find(t, "loop.limit");
    assertThat(loop.certainty()).isEqualTo(Certainty.STATEMENT);
    assertThat(loop.evidence()).contains("기준 미만, 확인 수준 그대로");
    assertThat(find(t, "messages.unbounded").certainty()).isEqualTo(Certainty.INFERRED);
  }

  @Test
  void OTLP_JSON_의_GenAI_OpenInference_속성을_읽는다() {
    String otlp =
        """
        {"resourceSpans":[{"resource":{"attributes":[]},"scopeSpans":[{"spans":[
         {"traceId":"aa","spanId":"01","parentSpanId":"","name":"support","startTimeUnixNano":"1000000000","endTimeUnixNano":"9000000000",
          "attributes":[{"key":"openinference.span.kind","value":{"stringValue":"CHAIN"}}],"status":{"code":2,"message":"GraphRecursionError: Recursion limit of 25 reached"}},
         {"traceId":"aa","spanId":"02","parentSpanId":"01","name":"agent","startTimeUnixNano":"1000000000","endTimeUnixNano":"3000000000",
          "attributes":[{"key":"openinference.span.kind","value":{"stringValue":"CHAIN"}},
            {"key":"metadata","value":{"stringValue":"{\\"langgraph_node\\": \\"agent\\", \\"langgraph_step\\": 26}"}}],"status":{}},
         {"traceId":"aa","spanId":"03","parentSpanId":"02","name":"chat gpt-4o-mini","startTimeUnixNano":"1000000000","endTimeUnixNano":"2500000000",
          "attributes":[{"key":"gen_ai.operation.name","value":{"stringValue":"chat"}},
            {"key":"gen_ai.request.model","value":{"stringValue":"gpt-4o-mini"}},
            {"key":"gen_ai.usage.input_tokens","value":{"intValue":"1200"}},
            {"key":"gen_ai.usage.output_tokens","value":{"intValue":"30"}}],"status":{"code":"STATUS_CODE_UNSET"}}
        ]}]}]}
        """;
    AgentTraces t = AgentTraces.of(otlp, "otel.json");
    Span chat = t.spans().get(2);
    assertThat(chat.kind()).isEqualTo("llm");
    assertThat(chat.node()).isEqualTo("agent");
    assertThat(chat.step()).isEqualTo(26);
    assertThat(chat.in()).isEqualTo(1200);
    assertThat(chat.ms()).isEqualTo(1500.0);
    assertThat(t.spans().get(0).error()).startsWith("GraphRecursionError");
    AgentTuning tuning = AgentTuning.of(graph(), MriCriteria.defaults().agentTuning(), t);
    assertThat(tuning.measured().agents().get(0).recursion()).isEqualTo(1);
    assertThat(find(tuning, "loop.limit").evidence()).contains("재귀 한도 오류 1번");
  }

  @Test
  void JSONL_과_폴더_파일을_읽고_못_맞춘_실행은_따로_센다(@TempDir Path dir) throws Exception {
    String a = run("x|T9||other-bot|chain||0", "00.000-01.000", "", null);
    String b = run("y|T9|x|plan|chain|plan|1", "00.000-01.000", "", null);
    Path f = dir.resolve("runs.jsonl");
    Files.writeString(f, a + "\n" + b + "\n");
    AgentTraces t = AgentTraces.load(List.of(f));
    assertThat(t.spans()).hasSize(2);
    // 에이전트가 둘이면 '하나뿐' 으로 맞추지 않는다
    CodeGraph g = graph();
    List<CodeNode> nodes = new ArrayList<>(g.nodes().values());
    nodes.add(
        new CodeNode(
            "agent:app.other",
            NodeKind.ENTRYPOINT,
            "python",
            "billing",
            "b.py:1",
            Map.of("entry.type", "agent", "agent.kind", "langgraph", "agent.nodes", "pay")));
    AgentTuning tuning =
        AgentTuning.of(new CodeGraph(nodes, g.edges()), MriCriteria.defaults().agentTuning(), t);
    assertThat(tuning.measured().unmatched()).containsEntry("other-bot", 1);
    assertThat(tuning.measured().agents()).isEmpty();
    Path bad = dir.resolve("bad.json");
    Files.writeString(bad, "{\"hello\": 1}");
    assertThatThrownBy(() -> AgentTraces.load(List.of(bad))).hasMessageContaining("트레이스를 못 찾았다");
  }

  @Test
  void 오류_글에서_트레이스백은_떼고_예외만_남긴다() {
    assertThat(
            AgentTraces.error(
                "TimeoutError('late')Traceback (most recent call last):\n  File \"/home/x/a.py\", line 1\nTimeoutError: late"))
        .isEqualTo("TimeoutError('late')");
    assertThat(
            AgentTraces.error(
                "Traceback (most recent call last):\n  File \"a.py\"\nValueError: bad"))
        .isEqualTo("ValueError: bad");
  }

  private static AgentFinding find(AgentTuning t, String rule) {
    return t.findings().stream()
        .filter(f -> f.rule().id().equals(rule))
        .findFirst()
        .orElseThrow(() -> new AssertionError("소견 없음: " + rule + " in " + t.findings()));
  }
}
