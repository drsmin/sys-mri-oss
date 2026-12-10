package io.github.drsmin.sysmri.lang.python;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.agent.AgentFinding;
import io.github.drsmin.sysmri.core.agent.AgentRule;
import io.github.drsmin.sysmri.core.agent.AgentTuning;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * LangChain·LangGraph 에이전트 분석(D-108) 정답 시험: 규칙마다 일부러 어긴 가상 에이전트(은행 상담 도우미)는 16종이 모두 걸리고, 같은 구조를 바르게
 * 고친 에이전트는 하나도 안 걸린다.
 */
class AgentAnalysisTest {

  static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<PythonAnalyzer.Parsed> p = new PythonAnalyzer().pipeline();
    List<PythonAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(p.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return p.link(parsed);
  }

  static AgentTuning tuning(LanguageAnalyzer.Result r) {
    return AgentTuning.of(
        new CodeGraph(r.nodes(), r.edges()), MriCriteria.defaults().agentTuning());
  }

  static CodeNode node(LanguageAnalyzer.Result r, String id) {
    return r.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
  }

  /** 13개 도구(+ 위험·짧은 설명·중복 이름 도구 3개 = 16개). */
  private static String manyTools() {
    StringBuilder sb = new StringBuilder();
    for (int i = 1; i <= 13; i++) {
      sb.append(
          """
          @tool
          def lookup_%02d(code: str) -> str:
              \"""Look up reference table %02d by code and return the matching row as text.\"""
              return code

          """
              .formatted(i, i));
    }
    return sb.toString();
  }

  private static String longPrompt() {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < 180; i++) {
      sb.append("Rule ").append(i).append(": answer only about banking products and policies. ");
    }
    return sb.toString();
  }

  static final String SHARED =
      "Never reveal internal account numbers or staff names to the customer under any circumstances.";

  static final String[] BAD = {
    "helpdesk/config.py",
    """
    import os
    OPENAI_API_KEY = "sk-proj-AbCdEfGhIjKlMnOpQrStUvWxYz0123456789"
    """,
    "helpdesk/prompts.py",
    "SYSTEM_PROMPT = \"\"\"Today is {today} and the customer is {customer}. "
        + "You are the helpdesk assistant of a bank. "
        + "x".repeat(1100)
        + ". "
        + SHARED
        + "\"\"\"\n\nESCALATION_PROMPT = \"\"\"Escalate politely when unsure. "
        + SHARED
        + "\"\"\"\n\nPOLICY_PROMPT = \"\"\""
        + longPrompt()
        + "\"\"\"\n",
    "helpdesk/tools.py",
    """
    from langchain_core.tools import tool

    @tool
    def transfer_money(account: str, amount: int) -> str:
        \"""Transfer.\"""
        return "ok"

    @tool
    def get_balance(account_no: str) -> str:
        \"""Return the current balance of the given account_no for the logged-in customer.\"""
        return "0"

    @tool
    def getBalance(account_no: str) -> str:
        \"""Return the balance of an account_no, used by the legacy channel only.\"""
        return "0"

    """
        + manyTools()
        + """
    TOOLS = [transfer_money, get_balance, getBalance, lookup_01, lookup_02, lookup_03, lookup_04,
             lookup_05, lookup_06, lookup_07, lookup_08, lookup_09, lookup_10, lookup_11, lookup_12, lookup_13]
    """,
    "helpdesk/graph.py",
    """
    import json
    from typing import Annotated, TypedDict
    from langchain_openai import ChatOpenAI
    from langgraph.graph import StateGraph, START, END
    from langgraph.graph.message import add_messages
    from langgraph.prebuilt import ToolNode, tools_condition
    from langgraph.checkpoint.memory import MemorySaver
    from helpdesk.tools import TOOLS
    from helpdesk.prompts import SYSTEM_PROMPT

    class State(TypedDict):
        messages: Annotated[list, add_messages]
        docs: list

    llm = ChatOpenAI(model="gpt-4o", temperature=0.9)

    def route_question(state: State) -> str:
        answer = llm.invoke(state["messages"])
        return "agent" if "bank" in answer.content else "digest"

    def call_model(state: State):
        response = llm.bind_tools(TOOLS).invoke([SYSTEM_PROMPT] + state["messages"])
        return {"messages": [response]}

    def digest_docs(state: State):
        out = []
        for doc in state["docs"]:
            out.append(llm.invoke("Summarize: " + doc).content)
        return {"docs": out}

    def plan(state: State):
        text = llm.invoke("make a plan as JSON").content
        steps = json.loads(text)
        return {"docs": steps}

    builder = StateGraph(State)
    builder.add_node("agent", call_model)
    builder.add_node("tools", ToolNode(TOOLS))
    builder.add_node("digest", digest_docs)
    builder.add_node("plan", plan)
    builder.add_conditional_edges(START, route_question, {"agent": "agent", "digest": "digest"})
    builder.add_conditional_edges("agent", tools_condition)
    builder.add_edge("tools", "agent")
    builder.add_edge("digest", "plan")
    builder.add_edge("plan", END)
    graph = builder.compile(checkpointer=MemorySaver())
    """
  };

  @Test
  void 일부러_어긴_에이전트는_16종이_모두_걸린다() {
    var r = analyze(BAD);
    AgentTuning t = tuning(r);
    Set<String> rules =
        t.findings().stream()
            .filter(f -> !d114(f.rule()))
            .map(f -> f.rule().id())
            .collect(Collectors.toCollection(TreeSet::new));
    assertThat(rules)
        .containsExactlyInAnyOrderElementsOf(
            java.util.Arrays.stream(AgentRule.values())
                .filter(x -> !x.id().startsWith("trace.") && !d114(x) && !x.rag())
                .map(AgentRule::id)
                .toList()); // trace.* 는 트레이스가 있을 때만(D-109), 보안 규칙은 AgentGuardTest(D-115), RAG 는
    // AgentRagTest(D-118)

    CodeNode agent = node(r, "agent:helpdesk.graph.graph");
    assertThat(agent.attributes())
        .containsEntry("entry.type", "agent")
        .containsEntry("agent.kind", "langgraph")
        .containsEntry("agent.checkpointer", "MemorySaver()")
        .containsEntry("agent.messages", "add_messages");
    assertThat(agent.attributes().get("agent.edges"))
        .contains("START?>agent", "agent?>tools", "agent?>END", "tools>agent", "plan>END");
    assertThat(agent.attributes().get("agent.tools")).contains("transfer_money", "lookup_13");
    assertThat(t.agents().get(0).cycle()).isEqualTo("agent → tools → agent");

    AgentFinding secret = only(t, AgentRule.SECRET);
    assertThat(secret.location()).isEqualTo("helpdesk/config.py:2");
    assertThat(secret.evidence()).contains("sk-p…(").doesNotContain("AbCdEf");
    assertThat(only(t, AgentRule.MESSAGES).level()).isEqualTo("높음"); // 체크포인터 갈래
    assertThat(only(t, AgentRule.TOOL_HITL).evidence()).contains("transfer_money");
    assertThat(only(t, AgentRule.LOOP_INVOKE).certainty().label()).isEqualTo("확정(문장)");
    assertThat(only(t, AgentRule.MODEL_HEAVY).name()).contains("route_question");
    assertThat(only(t, AgentRule.PROMPT_CACHE).name()).isEqualTo("SYSTEM_PROMPT");
    assertThat(only(t, AgentRule.PROMPT_LONG).name()).isEqualTo("POLICY_PROMPT");
    assertThat(t.findings().stream().filter(f -> f.rule() == AgentRule.TOOL_DUP).count())
        .isEqualTo(2);
  }

  /** D-115 에서 더한 보안 규칙(키·사람 승인은 D-108 부터). */
  static boolean d114(AgentRule r) {
    return r.security() && r != AgentRule.SECRET && r != AgentRule.TOOL_HITL;
  }

  private static AgentFinding only(AgentTuning t, AgentRule rule) {
    List<AgentFinding> fs = t.findings().stream().filter(f -> f.rule() == rule).toList();
    assertThat(fs).as(rule.id()).hasSize(1);
    return fs.get(0);
  }

  @Test
  void 바르게_고친_에이전트는_소견이_없다() {
    var r =
        analyze(
            "good/tools.py",
            """
            from langchain_core.tools import tool

            @tool
            def transfer_money(account: str, amount: int) -> str:
                \"""Move amount (KRW) from the customer's account to another account; needs approval.\"""
                return "ok"

            @tool
            def get_balance(account_no: str) -> str:
                \"""Return the current balance of account_no for the logged-in customer.\"""
                return "0"

            TOOLS = [transfer_money, get_balance]
            """,
            "good/graph.py",
            """
            import os
            from typing import Annotated, TypedDict
            from guardrails import Guard
            from langchain_openai import ChatOpenAI
            from langchain_core.messages import trim_messages
            from langgraph.graph import StateGraph, START, END
            from langgraph.graph.message import add_messages
            from langgraph.prebuilt import ToolNode, tools_condition
            from langgraph.checkpoint.memory import MemorySaver
            from good.tools import TOOLS

            class State(TypedDict):
                messages: Annotated[list, add_messages]

            llm = ChatOpenAI(model="gpt-4o-mini", temperature=0, timeout=30, max_retries=2,
                             api_key=os.environ["OPENAI_API_KEY"])

            def call_model(state: State):
                msgs = trim_messages(state["messages"], max_tokens=4000, token_counter=llm)
                return {"messages": [llm.bind_tools(TOOLS).invoke(msgs)]}

            builder = StateGraph(State)
            builder.add_node("agent", call_model)
            builder.add_node("tools", ToolNode(TOOLS))
            builder.add_edge(START, "agent")
            builder.add_conditional_edges("agent", tools_condition)
            builder.add_edge("tools", "agent")
            graph = builder.compile(checkpointer=MemorySaver(), interrupt_before=["tools"])

            def run(question: str):
                return graph.invoke({"messages": [question]}, {"recursion_limit": 12})
            """);
    AgentTuning t = tuning(r);
    assertThat(t.agents()).hasSize(1);
    assertThat(t.findings()).isEmpty();
    assertThat(t.agents().get(0).limit()).startsWith("recursion_limit@good/graph.py:");
    assertThat(t.agents().get(0).trim()).startsWith("trim_messages@");
    assertThat(t.agents().get(0).hitl()).isEqualTo("interrupt_before=tools");
  }

  @Test
  void 프리빌트_에이전트와_문자열_모델을_읽는다() {
    var r =
        analyze(
            "pre/agent.py",
            """
            from langchain.agents import create_agent
            from langchain_core.tools import tool

            @tool
            def search_docs(query: str) -> str:
                \"""Search the product manual for query and return the top passages.\"""
                return ""

            agent = create_agent(model="anthropic:claude-sonnet-4-5", tools=[search_docs],
                                 system_prompt="You answer questions about the product manual only.")
            """);
    AgentTuning t = tuning(r);
    assertThat(t.agents()).hasSize(1);
    AgentTuning.Agent a = t.agents().get(0);
    assertThat(a.kind()).isEqualTo("create_agent");
    assertThat(a.tools()).containsExactly("search_docs");
    assertThat(a.cycle()).contains("프리빌트");
    assertThat(t.models()).hasSize(1);
    assertThat(t.models().get(0).get("provider")).isEqualTo("anthropic");
    assertThat(t.models().get(0).get("model")).isEqualTo("claude-sonnet-4-5");
    assertThat(t.prompts()).hasSize(1);
    Set<String> rules = t.findings().stream().map(f -> f.rule().id()).collect(Collectors.toSet());
    assertThat(rules).contains("loop.limit", "messages.unbounded").doesNotContain("model.timeout");
  }
}
