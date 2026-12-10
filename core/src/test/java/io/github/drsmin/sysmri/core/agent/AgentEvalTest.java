package io.github.drsmin.sysmri.core.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import io.github.drsmin.sysmri.core.agent.AgentEval.Level;
import io.github.drsmin.sysmri.core.agent.AgentEval.Result;
import io.github.drsmin.sysmri.core.agent.AgentEvalSet.Case;
import io.github.drsmin.sysmri.core.agent.AgentEvalSet.Observed;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 평가 회귀 세트(D-116): 트레이스 → 케이스, 다시 돌린 트레이스와 견주기. */
class AgentEvalTest {

  private static AgentTuningConfig cfg(String criteria) {
    return MriCriteria.parse("format = sysmri-mri-criteria/1\n" + criteria, "t").agentTuning();
  }

  /** 실행 하나(LangSmith 런 묶음): 루트 + 모델 호출 + 도구들. */
  record R(
      String id,
      String thread,
      int turn,
      String evalCase,
      String question,
      String history,
      String answer,
      List<String> tools,
      long in,
      long out,
      int seconds,
      String error) {}

  static R run(String id, String q, String answer, List<String> tools) {
    return new R(id, "t1", 1, "", q, "", answer, tools, 1000, 100, 10, "");
  }

  static String langsmith(List<R> runs) {
    List<String> objs = new ArrayList<>();
    int base = 0;
    for (R r : runs) {
      String t0 = "2026-12-05T01:00:" + String.format("%02d", base) + "Z";
      String t1 = "2026-12-05T01:00:" + String.format("%02d", base + r.seconds()) + "Z";
      String meta =
          "{\"thread_id\":\""
              + r.thread()
              + "\",\"turn\":"
              + r.turn()
              + (r.evalCase().isEmpty() ? "" : ",\"eval_case\":\"" + r.evalCase() + "\"")
              + "}";
      String hist = r.history().isEmpty() ? "" : r.history() + ",";
      objs.add(
          "{\"id\":\""
              + r.id()
              + "\",\"trace_id\":\""
              + r.id()
              + "\",\"name\":\"bank-agent\",\"run_type\":\"chain\",\"start_time\":\""
              + t0
              + "\",\"end_time\":\""
              + t1
              + "\",\"extra\":{\"metadata\":"
              + meta
              + "},\"error\":"
              + (r.error().isEmpty() ? "null" : "\"" + r.error() + "\"")
              + ",\"inputs\":{\"messages\":["
              + hist
              + "{\"role\":\"user\",\"content\":\""
              + r.question()
              + "\"}]},\"outputs\":"
              + (r.answer() == null
                  ? "null"
                  : "{\"messages\":[{\"type\":\"human\",\"content\":\""
                      + r.question()
                      + "\"},{\"type\":\"ai\",\"content\":\""
                      + r.answer()
                      + "\",\"tool_calls\":[]}]}")
              + "}");
      objs.add(
          "{\"id\":\""
              + r.id()
              + "-m\",\"trace_id\":\""
              + r.id()
              + "\",\"parent_run_id\":\""
              + r.id()
              + "\",\"name\":\"ChatOpenAI\",\"run_type\":\"llm\",\"start_time\":\""
              + t0
              + "\",\"end_time\":\""
              + t1
              + "\",\"extra\":{\"metadata\":{\"langgraph_node\":\"agent\",\"langgraph_step\":1,"
              + "\"ls_model_name\":\"gpt-4o-mini\"}},\"prompt_tokens\":"
              + r.in()
              + ",\"completion_tokens\":"
              + r.out()
              + "}");
      for (int i = 0; i < r.tools().size(); i++) {
        objs.add(tool(r, i, "2026-12-05T01:00:" + String.format("%02d", base + 1 + i) + "Z"));
      }
      base += r.seconds() + 1;
    }
    return "[" + String.join(",", objs) + "]";
  }

  private static String tool(R r, int i, String ts) {
    return "{\"id\":\""
        + r.id()
        + "-t"
        + i
        + "\",\"trace_id\":\""
        + r.id()
        + "\",\"parent_run_id\":\""
        + r.id()
        + "\",\"name\":\""
        + r.tools().get(i)
        + "\",\"run_type\":\"tool\",\"start_time\":\""
        + ts
        + "\",\"end_time\":\""
        + ts
        + "\",\"extra\":{\"metadata\":{\"langgraph_node\":\"tools\",\"langgraph_step\":2}}}";
  }

  static List<Observed> observe(String text, AgentTuningConfig cfg) {
    return AgentEvalSet.observe(AgentTraces.of(text, "x.json"), AgentEvalIo.read(text), cfg);
  }

  static final String Q1 = "계좌 잔액 조회는 어떻게 하나요?";
  static final String A1 = "인터넷뱅킹에 로그인한 뒤 조회 메뉴에서 계좌를 고르면 잔액이 보입니다.";
  static final String Q2 = "이체 한도를 올리고 싶어요";
  static final String A2 = "이체 한도는 영업점 방문 또는 보안매체 인증 후 앱에서 올릴 수 있습니다.";

  static List<R> baseRuns() {
    return List.of(
        run("b1", Q1, A1, List.of("lookup_account")),
        new R(
            "b2",
            "t1",
            2,
            "",
            Q2,
            "{\"role\":\"user\",\"content\":\""
                + Q1
                + "\"},{\"role\":\"assistant\",\"content\":\""
                + A1
                + "\"},{\"role\":\"tool\",\"content\":\"{}\"}",
            A2,
            List.of("search_policy", "lookup_limit"),
            2000,
            200,
            10,
            ""));
  }

  static AgentEvalSet baseSet() {
    return AgentEvalSet.of(observe(langsmith(baseRuns()), cfg("")), List.of("base.json"), "");
  }

  @Test
  void 트레이스에서_실제_대화를_케이스로_뽑는다() {
    AgentEvalSet s = baseSet();
    assertThat(s.cases()).hasSize(2);
    Case c1 = s.cases().get(0);
    assertThat(c1.id()).isEqualTo("c001");
    assertThat(c1.agent()).isEqualTo("bank-agent");
    assertThat(c1.input()).isEqualTo(Q1);
    assertThat(c1.answer()).isEqualTo(A1);
    assertThat(c1.tools()).containsExactly("lookup_account");
    assertThat(c1.base().tokens()).isEqualTo(1100);
    // gpt-4o-mini: 입력 1,000 × $0.15 + 출력 100 × $0.60 (1백만 토큰당)
    assertThat(c1.base().usd()).isCloseTo(0.00021, within(1e-9));
    assertThat(c1.base().ms()).isEqualTo(10_000);
    Case c2 = s.cases().get(1);
    assertThat(c2.turn()).isEqualTo("2");
    // 앞 대화는 사용자·AI 말만(도구 메시지는 뺀다)
    assertThat(c2.history()).extracting(AgentEvalIo.Msg::role).containsExactly("user", "ai");
    assertThat(c2.tools()).containsExactly("search_policy", "lookup_limit");
    assertThat(AgentEvalMaps.summary(s)).contains("케이스 2건", "도구 호출 3번");
  }

  @Test
  void 파일로_쓰고_다시_읽어도_같다() {
    AgentEvalSet s = baseSet();
    String json = s.toJson().replace("\"must\": []", "\"must\": [\"영업점\"]");
    AgentEvalSet back = AgentEvalSet.parse(json, "cases.json");
    assertThat(back.cases()).hasSize(2);
    assertThat(back.cases().get(1).history()).isEqualTo(s.cases().get(1).history());
    assertThat(back.cases().get(0).base()).isEqualTo(s.cases().get(0).base());
    assertThat(back.cases().get(0).must()).containsExactly("영업점");
    assertThatThrownBy(() -> AgentEvalSet.parse("{\"format\":\"x\"}", "a.json"))
        .hasMessageContaining("sysmri-eval/1");
  }

  @Test
  void 같은_실행이면_모두_같음() {
    AgentEval e =
        AgentEval.compare(
            baseSet(), List.of("b.json"), observe(langsmith(baseRuns()), cfg("")), cfg(""), null);
    assertThat(e.results()).extracting(Result::level).containsOnly(Level.SAME);
    assertThat(e.regressed()).isFalse();
    assertThat(AgentEvalMaps.summary(e)).contains("같음 2");
  }

  @Test
  void 답이_많이_달라지면_확인_필요_판정을_주면_따른다() {
    List<R> after =
        List.of(
            run("n1", Q1, "모르겠습니다.", List.of("lookup_account")),
            new R(
                "n2",
                "t1",
                2,
                "",
                Q2,
                "{\"role\":\"user\",\"content\":\""
                    + Q1
                    + "\"},{\"role\":\"ai\",\"content\":\""
                    + A1
                    + "\"}",
                A2,
                List.of("search_policy", "lookup_limit"),
                2000,
                200,
                10,
                ""));
    List<Observed> runs = observe(langsmith(after), cfg(""));
    AgentEval plain = AgentEval.compare(baseSet(), List.of(), runs, cfg(""), null);
    assertThat(plain.results().get(0).level()).isEqualTo(Level.CHECK);
    assertThat(plain.results().get(0).reasons()).contains("달라짐");
    assertThat(plain.results().get(1).level()).isEqualTo(Level.SAME);

    AgentEval.Judge worse =
        new AgentEval.Judge() {
          @Override
          public AgentEval.Verdict judge(String q, String expected, String actual) {
            return new AgentEval.Verdict(Level.WORSE, "답을 피했다");
          }

          @Override
          public String name() {
            return "시험";
          }
        };
    AgentEval judged = AgentEval.compare(baseSet(), List.of(), runs, cfg(""), worse);
    assertThat(judged.results().get(0).level()).isEqualTo(Level.WORSE);
    assertThat(judged.results().get(0).reasons()).contains("LLM 판정 나빠짐", "답을 피했다");
    assertThat(judged.regressed()).isTrue();
  }

  @Test
  void 도구가_빠지거나_새로_실패하거나_비용이_늘면_잡는다() {
    List<R> after =
        List.of(
            new R("n1", "t1", 1, "", Q1, "", A1, List.of(), 3000, 300, 10, ""),
            new R(
                "n2",
                "t1",
                2,
                "",
                Q2,
                "{\"role\":\"user\",\"content\":\""
                    + Q1
                    + "\"},{\"role\":\"ai\",\"content\":\""
                    + A1
                    + "\"}",
                null,
                List.of("search_policy"),
                2000,
                200,
                10,
                "TimeoutError"));
    AgentEval e =
        AgentEval.compare(baseSet(), List.of(), observe(langsmith(after), cfg("")), cfg(""), null);
    Result r1 = e.results().get(0);
    assertThat(r1.level()).isEqualTo(Level.WORSE);
    assertThat(r1.reasons()).contains("도구: 빠짐 [lookup_account]", "비용:", "3.00배");
    Result r2 = e.results().get(1);
    assertThat(r2.level()).isEqualTo(Level.WORSE);
    assertThat(r2.reasons()).contains("새로 실패", "빈 답", "빠짐 [lookup_limit]");
  }

  @Test
  void 꼭_들어갈_말이_없으면_나빠짐이고_실행이_없으면_실행_없음() {
    AgentEvalSet s =
        AgentEvalSet.parse(
            baseSet().toJson().replaceFirst("\"must\": \\[]", "\"must\": [\"조회 메뉴\"]"), "c.json");
    List<R> after =
        List.of(run("n1", Q1, "인터넷뱅킹 첫 화면에서 계좌를 누르면 잔액이 보입니다.", List.of("lookup_account")));
    AgentEval e =
        AgentEval.compare(s, List.of(), observe(langsmith(after), cfg("")), cfg(""), null);
    assertThat(e.results().get(0).level()).isEqualTo(Level.WORSE);
    assertThat(e.results().get(0).reasons()).contains("꼭 들어갈 말 없음 [조회 메뉴]");
    assertThat(e.results().get(1).level()).isEqualTo(Level.MISSING);
  }

  @Test
  void 메타데이터_eval_case_로_맞추고_남는_실행은_센다() {
    // 입력 글이 바뀌어도(프롬프트 앞머리를 붙이는 등) 다시 돌리는 틀이 실은 eval_case 로 맞춘다
    List<R> after =
        List.of(
            new R(
                "n1",
                "t1",
                1,
                "c001",
                "[상담] " + Q1,
                "",
                A1,
                List.of("lookup_account"),
                1000,
                100,
                10,
                ""),
            run("n9", "다른 질문", "다른 답", List.of()));
    AgentEval e =
        AgentEval.compare(baseSet(), List.of(), observe(langsmith(after), cfg("")), cfg(""), null);
    assertThat(e.results().get(0).level()).isEqualTo(Level.SAME);
    assertThat(e.unmatched()).isEqualTo(1);
  }

  @Test
  void 기준_파일로_경계와_도구_비교_방식을_바꾼다() {
    List<R> after =
        List.of(run("n1", Q1, A1, List.of("lookup_account", "lookup_account")), baseRuns().get(1));
    List<Observed> runs = observe(langsmith(after), cfg(""));
    // 같은 도구를 한 번 더 부르면 순서 모드에서도 같은 순서(반복 수만 다름)
    assertThat(
            AgentEval.compare(baseSet(), List.of(), runs, cfg(""), null).results().get(0).level())
        .isEqualTo(Level.SAME);
    assertThat(AgentEval.tools(List.of("a", "b"), List.of("b", "a"), "order").level())
        .isEqualTo(Level.CHECK);
    assertThat(AgentEval.tools(List.of("a", "b"), List.of("b", "a"), "set").level())
        .isEqualTo(Level.SAME);
    assertThat(AgentEval.tools(List.of("a"), List.of(), "off")).isNull();
    assertThat(cfg("agent.eval.tools = set\nagent.eval.similar = 0.9\n").limit("eval.similar", 0))
        .isEqualTo(0.9);
    assertThatThrownBy(() -> cfg("agent.eval.similar = 많이\n"))
        .hasMessageContaining("agent.eval.similar");
  }

  @Test
  void 글자_겹침은_말투가_조금_달라도_높다() {
    assertThat(AgentEval.similarity(A1, A1)).isEqualTo(1.0);
    assertThat(AgentEval.similarity(A1, "인터넷뱅킹 로그인 후 조회 메뉴에서 계좌를 고르면 잔액이 나옵니다."))
        .isGreaterThan(0.6);
    assertThat(AgentEval.similarity(A1, "모르겠습니다.")).isLessThan(0.2);
  }

  @Test
  void OTel_루트_스팬의_input_value_output_value_를_읽는다() {
    String otlp =
        """
        {"resourceSpans":[{"scopeSpans":[{"spans":[
         {"traceId":"t","spanId":"r","parentSpanId":"","name":"bank-agent",
          "startTimeUnixNano":"1000000000","endTimeUnixNano":"3000000000",
          "attributes":[
           {"key":"openinference.span.kind","value":{"stringValue":"AGENT"}},
           {"key":"session.id","value":{"stringValue":"s9"}},
           {"key":"input.value","value":{"stringValue":"{\\"messages\\": [{\\"role\\": \\"user\\", \\"content\\": \\"안녕\\"}]}"}},
           {"key":"output.value","value":{"stringValue":"{\\"messages\\": [{\\"type\\": \\"ai\\", \\"data\\": {\\"content\\": [{\\"type\\": \\"text\\", \\"text\\": \\"반갑습니다\\"}]}}]}"}}]},
         {"traceId":"t","spanId":"m","parentSpanId":"r","name":"ChatOpenAI",
          "startTimeUnixNano":"1000000000","endTimeUnixNano":"2000000000",
          "attributes":[{"key":"openinference.span.kind","value":{"stringValue":"LLM"}},
           {"key":"llm.model_name","value":{"stringValue":"gpt-4o-mini"}},
           {"key":"llm.token_count.prompt","value":{"intValue":"10"}},
           {"key":"llm.token_count.completion","value":{"intValue":"5"}}]}
        ]}]}]}
        """;
    AgentEvalSet s = AgentEvalSet.of(observe(otlp, cfg("")), List.of("o.json"), "");
    assertThat(s.cases()).hasSize(1);
    Case c = s.cases().get(0);
    assertThat(c.input()).isEqualTo("안녕");
    assertThat(c.answer()).isEqualTo("반갑습니다");
    assertThat(c.thread()).isEqualTo("s9");
    assertThat(c.base().tokens()).isEqualTo(15);
    assertThat(c.base().ms()).isEqualTo(2000);
  }
}
