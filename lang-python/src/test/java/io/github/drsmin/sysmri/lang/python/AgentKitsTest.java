package io.github.drsmin.sysmri.lang.python;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.agent.AgentFinding;
import io.github.drsmin.sysmri.core.agent.AgentTuning;
import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * LangChain·LangGraph 밖 프레임워크(D-116): CrewAI·OpenAI Agents SDK·AutoGen·LlamaIndex 를 같은 에이전트 속성으로
 * 싣는다.
 */
class AgentKitsTest {

  private static Map<String, String> agent(AgentTuning t, String name) {
    AgentTuning.Agent a =
        t.agents().stream().filter(x -> x.name().equals(name)).findFirst().orElseThrow();
    return Map.of(
        "kind", a.kind(),
        "tools", String.join(",", a.tools()),
        "limit", a.limit(),
        "hitl", a.hitl(),
        "cycle", a.cycle(),
        "edges", a.transitions(),
        "subagents", String.join(",", a.subagents()),
        "models", String.join(",", a.models()),
        "messages", a.messages(),
        "trim", a.trim());
  }

  private static Set<String> rules(AgentTuning t, String agent) {
    return t.findings().stream()
        .filter(f -> agent.equals(f.agent()) || agent.equals(f.name()))
        .map(f -> f.rule().id())
        .collect(Collectors.toSet());
  }

  @Test
  void CrewAI_에이전트_과제_크루() {
    var r =
        AgentAnalysisTest.analyze(
            "crew/tools.py",
            """
            import requests
            from crewai.tools import tool

            @tool("Search the internet")
            def search_internet(query: str) -> str:
                \"""Search the internet about a given topic and return relevant results.\"""
                return requests.get("https://search.example.com", params={"q": query}).text
            """,
            "crew/main.py",
            """
            from crewai import Agent, Task, Crew, Process, LLM
            from crew.tools import search_internet

            llm = LLM(model="gpt-4o", temperature=0.2)

            researcher = Agent(
                role="Senior Researcher",
                goal="Find the latest facts about the given topic for the report",
                backstory="You are a careful analyst.",
                tools=[search_internet],
                llm=llm,
                allow_code_execution=True,
            )
            writer = Agent(role="Writer", goal="Write the report", backstory="Writer", llm=llm, max_iter=5)

            research = Task(description="Research {topic} and list the key facts with sources.", agent=researcher)
            write = Task(description="Write a short report from the research notes.", agent=writer,
                         human_input=True, output_pydantic=Report)

            crew = Crew(agents=[researcher, writer], tasks=[research, write], process=Process.sequential)
            """);
    AgentTuning t = AgentAnalysisTest.tuning(r);
    var res = agent(t, "Senior Researcher");
    assertThat(res.get("kind")).isEqualTo("crewai.Agent");
    assertThat(res.get("tools")).isEqualTo("Search the internet,CodeInterpreterTool");
    assertThat(res.get("limit")).isEqualTo("max_iter 기본 20(CrewAI)");
    assertThat(res.get("models")).isEqualTo("llm:crew/main.py:4");
    assertThat(agent(t, "Writer").get("limit")).startsWith("max_iter=5@");
    assertThat(agent(t, "Writer").get("hitl")).startsWith("human_input@");
    var crew = agent(t, "crew");
    assertThat(crew.get("kind")).isEqualTo("crewai.Crew");
    assertThat(crew.get("edges")).isEqualTo("START → research; research → write; write → END");
    assertThat(crew.get("subagents"))
        .contains("agent:crew.main.researcher", "agent:crew.main.writer");
    assertThat(rules(t, "Senior Researcher")).contains("tool.exec", "guard.injection");
    AgentFinding exec =
        t.findings().stream()
            .filter(f -> f.rule().id().equals("tool.exec"))
            .findFirst()
            .orElseThrow();
    assertThat(exec.evidence()).contains("crewai.Agent 에서는 allow_code_execution");
    CodeNode model = AgentAnalysisTest.node(r, "llm:crew/main.py:4");
    assertThat(model.attributes())
        .containsEntry("llm.model", "gpt-4o")
        .containsEntry("llm.temperature", "0.2");
  }

  @Test
  void CrewBase_데코레이터_크루() {
    var r =
        AgentAnalysisTest.analyze(
            "stock/crew.py",
            """
            from crewai import Agent, Crew, Process, Task
            from crewai.project import CrewBase, agent, crew, task

            @CrewBase
            class StockCrew:
                @agent
                def analyst(self) -> Agent:
                    return Agent(config=self.agents_config['analyst'])

                @task
                def analysis(self) -> Task:
                    return Task(config=self.tasks_config['analysis'], agent=self.analyst())

                @task
                def report(self) -> Task:
                    return Task(config=self.tasks_config['report'], agent=self.analyst())

                @crew
                def crew(self) -> Crew:
                    return Crew(agents=self.agents, tasks=self.tasks, process=Process.hierarchical)
            """);
    AgentTuning t = AgentAnalysisTest.tuning(r);
    var crew = agent(t, "StockCrew.crew");
    assertThat(crew.get("edges"))
        .isEqualTo("START → manager; manager ⇢ analyst|END; analyst → manager");
    assertThat(crew.get("limit")).isEqualTo("manager max_iter 기본 20(CrewAI)");
    assertThat(crew.get("subagents")).isEqualTo("agent:stock.crew.StockCrew.analyst");
  }

  @Test
  void OpenAI_Agents_SDK_핸드오프_가드레일_MCP() {
    var r =
        AgentAnalysisTest.analyze(
            "bank/agents_def.py",
            """
            from agents import Agent, Runner, function_tool, ModelSettings, input_guardrail
            from agents.mcp import MCPServerStdio

            @function_tool(needs_approval=True)
            def transfer(src: str, dst: str, amount: int) -> str:
                \"""Transfer amount from src to dst account and return the receipt.\"""
                return "ok"

            @function_tool
            def delete_account(no: str) -> str:
                \"""Delete the account with the given number from the core system.\"""
                return "ok"

            refund = Agent[Ctx](name="Refund Agent", instructions="Handle refunds politely and verify the order id first.",
                                model="gpt-4.1", tools=[transfer])
            triage = Agent(
                name="Triage Agent",
                instructions=(
                    "You route the customer to the right agent. "
                    "Never answer account questions yourself."
                ),
                model="gpt-4.1-mini",
                model_settings=ModelSettings(temperature=0.3),
                handoffs=[refund],
                tools=[delete_account],
                input_guardrails=[check_input],
            )

            server = MCPServerStdio(params={"command": "npx", "args": ["-y", "@modelcontextprotocol/server-filesystem", "/"]})
            fs_agent = Agent(name="Files", instructions="Answer from the files.", mcp_servers=[server])

            async def main(q):
                return await Runner.run(triage, q, max_turns=6)
            """);
    AgentTuning t = AgentAnalysisTest.tuning(r);
    var refund = agent(t, "Refund Agent");
    assertThat(refund.get("kind")).isEqualTo("openai.Agent");
    assertThat(refund.get("hitl")).isEqualTo("needs_approval@transfer");
    assertThat(refund.get("cycle")).contains("모델 → 도구 → 모델");
    assertThat(refund.get("limit")).isEqualTo("max_turns 기본 10(Agents SDK)");
    var triage = agent(t, "Triage Agent");
    assertThat(triage.get("subagents")).isEqualTo("agent:bank.agents_def.refund");
    assertThat(triage.get("limit")).startsWith("max_turns=6@");
    assertThat(rules(t, "Triage Agent")).contains("tool.hitl").doesNotContain("guard.injection");
    CodeNode m = AgentAnalysisTest.node(r, triage.get("models"));
    assertThat(m.attributes())
        .containsEntry("llm.model", "gpt-4.1-mini")
        .containsEntry("llm.temperature", "0.3");
    assertThat(
            t.prompts().stream()
                .filter(p -> p.name().startsWith("Triage Agent"))
                .findFirst()
                .orElseThrow()
                .length())
        .isGreaterThan(60);
    assertThat(agent(t, "Files").get("tools")).isEqualTo("(MCP 서버 도구 전체)");
    assertThat(t.findings().stream().map(f -> f.rule().id())).contains("mcp.server");
  }

  @Test
  void 프로젝트_안_agents_패키지는_SDK_가_아니다() {
    var r =
        AgentAnalysisTest.analyze(
            "agents/__init__.py",
            """
            class Agent:
                def __init__(self, name):
                    self.name = name
            """,
            "app.py",
            """
            from agents import Agent
            from langchain_openai import ChatOpenAI
            bot = Agent("x")
            """);
    assertThat(AgentAnalysisTest.tuning(r).agents()).isEmpty();
  }

  @Test
  void AutoGen_팀과_옛_그룹_채팅() {
    var r =
        AgentAnalysisTest.analyze(
            "team.py",
            """
            from autogen_agentchat.agents import AssistantAgent, UserProxyAgent, CodeExecutorAgent
            from autogen_agentchat.teams import RoundRobinGroupChat, SelectorGroupChat
            from autogen_agentchat.conditions import TextMentionTermination
            from autogen_ext.models.openai import OpenAIChatCompletionClient
            from autogen_ext.code_executors.local import LocalCommandLineCodeExecutor

            client = OpenAIChatCompletionClient(model="gpt-4o", temperature=0)

            def get_weather(city: str) -> str:
                \"""Get the weather for the given city.\"""
                return "sunny"

            writer = AssistantAgent("writer", model_client=client, tools=[get_weather],
                                    system_message="You write short and correct answers for the customer.")
            coder = CodeExecutorAgent("coder", code_executor=LocalCommandLineCodeExecutor(work_dir="w"))
            user = UserProxyAgent("user")

            team = RoundRobinGroupChat([writer, coder, user], termination_condition=TextMentionTermination("APPROVE"))
            """,
            "old.py",
            """
            import autogen

            helper = autogen.AssistantAgent(name="helper", llm_config={"config_list": [{"model": "gpt-4"}], "temperature": 0.7})
            runner = autogen.UserProxyAgent(name="runner", human_input_mode="NEVER",
                                            code_execution_config={"work_dir": "coding", "use_docker": False})
            chat = autogen.GroupChat(agents=[helper, runner], messages=[], max_round=12)
            """);
    AgentTuning t = AgentAnalysisTest.tuning(r);
    var writer = agent(t, "writer");
    assertThat(writer.get("kind")).isEqualTo("autogen.AssistantAgent");
    assertThat(writer.get("messages")).isEqualTo("model_context");
    assertThat(writer.get("cycle")).isEmpty();
    assertThat(writer.get("models")).isEqualTo("llm:team.py:7");
    assertThat(agent(t, "coder").get("tools")).isEqualTo("code_executor");
    var team = agent(t, "team");
    assertThat(team.get("edges"))
        .isEqualTo("START → writer; writer ⇢ coder|END; coder ⇢ user|END; user ⇢ writer|END");
    assertThat(team.get("hitl")).startsWith("UserProxyAgent@");
    assertThat(team.get("limit")).isEmpty();
    assertThat(rules(t, "team")).contains("loop.limit");
    assertThat(rules(t, "writer")).contains("messages.unbounded");
    assertThat(rules(t, "coder")).contains("tool.exec");
    var chat = agent(t, "chat");
    assertThat(chat.get("limit")).startsWith("max_round=12@");
    assertThat(chat.get("hitl")).isEmpty();
    assertThat(agent(t, "runner").get("tools")).isEqualTo("code_executor");
    CodeNode old = AgentAnalysisTest.node(r, agent(t, "helper").get("models"));
    assertThat(old.attributes())
        .containsEntry("llm.model", "gpt-4")
        .containsEntry("llm.temperature", "0.7");
  }

  @Test
  void LlamaIndex_에이전트와_워크플로() {
    var r =
        AgentAnalysisTest.analyze(
            "rag.py",
            """
            from llama_index.core.agent.workflow import FunctionAgent, ReActAgent, AgentWorkflow
            from llama_index.core.tools import FunctionTool
            from llama_index.llms.openai import OpenAI
            from llama_index.core.agent import ReActAgent as LegacyReAct

            llm = OpenAI(model="gpt-4o-mini", temperature=0.1)

            def multiply(a: int, b: int) -> int:
                \"""Multiply two integers a and b and return the product.\"""
                return a * b

            calc = FunctionAgent(name="calc", description="math", tools=[FunctionTool.from_defaults(fn=multiply)],
                                 llm=llm, system_prompt="You are a careful calculator. Use the tools.")
            writer = ReActAgent(name="writer", description="writes", tools=[], llm=llm)
            flow = AgentWorkflow(agents=[calc, writer], root_agent=calc.name)
            old = LegacyReAct.from_tools([multiply], llm=llm, max_iterations=5)

            async def main():
                return await calc.run(user_msg="2*3", max_iterations=8)
            """);
    AgentTuning t = AgentAnalysisTest.tuning(r);
    var calc = agent(t, "calc");
    assertThat(calc.get("kind")).isEqualTo("llama.FunctionAgent");
    assertThat(calc.get("tools")).isEqualTo("multiply");
    assertThat(calc.get("limit")).startsWith("max_iterations=8@");
    assertThat(calc.get("models")).isEqualTo("llm:rag.py:6");
    assertThat(agent(t, "writer").get("limit")).isEqualTo("max_iterations 기본 20(LlamaIndex)");
    var flow = agent(t, "flow");
    assertThat(flow.get("edges")).isEqualTo("calc ⇢ *; writer ⇢ *; START → calc");
    assertThat(agent(t, "old").get("kind")).isEqualTo("llama.ReActAgent");
    assertThat(agent(t, "old").get("limit")).startsWith("max_iterations=5@");
    List<String> classes = t.models().stream().map(m -> m.get("class")).distinct().toList();
    assertThat(classes).containsExactly("OpenAI");
  }
}
