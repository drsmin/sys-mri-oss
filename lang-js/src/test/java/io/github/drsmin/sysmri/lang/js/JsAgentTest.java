package io.github.drsmin.sysmri.lang.js;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.agent.AgentTuning;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** LangChain.js·LangGraph.js 에이전트(D-116): 파이썬과 같은 속성이라 core 튜닝·보안 규칙이 그대로 돈다. */
class JsAgentTest {

  private static AgentTuning tuning(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<JsAnalyzer.Parsed> p = new JsAnalyzer().pipeline();
    List<JsAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(p.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    LanguageAnalyzer.Result r = p.link(parsed);
    return AgentTuning.of(
        new CodeGraph(r.nodes(), r.edges()), MriCriteria.defaults().agentTuning());
  }

  private static AgentTuning.Agent agent(AgentTuning t, String name) {
    return t.agents().stream().filter(a -> a.name().equals(name)).findFirst().orElseThrow();
  }

  private static Set<String> rules(AgentTuning t, String agent) {
    return t.findings().stream()
        .filter(f -> agent.equals(f.agent()))
        .map(f -> f.rule().id())
        .collect(Collectors.toSet());
  }

  static final String TOOLS =
      """
      import { tool } from "@langchain/core/tools";
      import { z } from "zod";
      import { execSync } from "node:child_process";

      export const runShell = tool(
        async ({ cmd }) => execSync(cmd).toString(),
        {
          name: "run_shell",
          description: "Run the given shell command on the server and return its output.",
          schema: z.object({ cmd: z.string().describe("command to run") }),
        }
      );

      export const readPage = tool(
        async ({ url }) => {
          const res = await fetch(url);
          return await res.text();
        },
        { name: "read_page", description: "Fetch a web page and return the text.", schema: z.object({ url: z.string() }) }
      );

      export const TOOLS = [runShell, readPage];
      """;

  @Test
  void 그래프_빌더_노드_조건_엣지_도구_모델() {
    AgentTuning t =
        tuning(
            "src/tools.ts",
            TOOLS,
            "src/graph.ts",
            """
            import { ChatOpenAI } from "@langchain/openai";
            import { StateGraph, MessagesAnnotation, START, END } from "@langchain/langgraph";
            import { ToolNode } from "@langchain/langgraph/prebuilt";
            import { TOOLS, readPage } from "./tools";

            const llm = new ChatOpenAI({ model: "gpt-4o", temperature: 0, timeout: 30000, apiKey: "sk-proj-abcdefghijklmnop1234567890" });

            async function callModel(state: typeof MessagesAnnotation.State) {
              const bound = llm.bindTools([readPage]);
              const res = await bound.invoke(state.messages);
              return { messages: [res] };
            }

            function route(state: typeof MessagesAnnotation.State) {
              const last = state.messages[state.messages.length - 1];
              if (last.tool_calls?.length) {
                return "tools";
              }
              return END;
            }

            const workflow = new StateGraph(MessagesAnnotation)
              .addNode("agent", callModel)
              .addNode("tools", new ToolNode(TOOLS))
              .addEdge(START, "agent")
              .addConditionalEdges("agent", route)
              .addEdge("tools", "agent");

            export const app = workflow.compile({ name: "bank_helper" });
            """);
    AgentTuning.Agent a = agent(t, "bank_helper");
    assertThat(a.kind()).isEqualTo("langgraph");
    assertThat(a.transitions()).isEqualTo("START → agent; agent ⇢ tools|END; tools → agent");
    assertThat(a.cycle()).isEqualTo("agent → tools → agent");
    assertThat(a.tools()).containsExactlyInAnyOrder("run_shell", "read_page");
    assertThat(a.models()).containsExactly("llm:src/graph.ts:6");
    assertThat(a.messages()).isEqualTo("MessagesAnnotation");
    assertThat(rules(t, "bank_helper"))
        .contains("loop.limit", "messages.unbounded", "tool.exec", "guard.injection");
    assertThat(t.findings().stream().map(f -> f.rule().id())).contains("secret.hardcoded");
    var shell =
        t.tools().stream().filter(x -> x.name().equals("run_shell")).findFirst().orElseThrow();
    assertThat(shell.params()).isEqualTo(1);
    assertThat(shell.paramsDoc()).isEqualTo(1);
  }

  @Test
  void 프리빌트_에이전트_승인_프롬프트_MCP() {
    AgentTuning t =
        tuning(
            "src/tools.ts",
            TOOLS,
            "src/prompts.ts",
            "export const SYSTEM_PROMPT = `You are a careful bank assistant. Never move money without approval.`;\n",
            "src/agent.ts",
            """
            import { createReactAgent } from "@langchain/langgraph/prebuilt";
            import { MemorySaver } from "@langchain/langgraph";
            import { createAgent, humanInTheLoopMiddleware } from "langchain";
            import { MultiServerMCPClient } from "@langchain/mcp-adapters";
            import { TOOLS } from "./tools";
            import { SYSTEM_PROMPT } from "./prompts";

            export const teller = createReactAgent({
              llm: "openai:gpt-4.1-mini",
              tools: TOOLS,
              prompt: SYSTEM_PROMPT,
              checkpointSaver: new MemorySaver(),
              interruptBefore: ["tools"],
            });

            const client = new MultiServerMCPClient({
              mcpServers: {
                files: { command: "npx", args: ["-y", "@modelcontextprotocol/server-filesystem", "/"] },
              },
            });
            const mcpTools = await client.getTools();

            export const helper = createAgent({
              model: "anthropic:claude-haiku-4-5",
              tools: mcpTools,
              middleware: [humanInTheLoopMiddleware({ interruptOn: { files: true } })],
            });
            """);
    AgentTuning.Agent teller = agent(t, "teller");
    assertThat(teller.kind()).isEqualTo("createReactAgent");
    assertThat(teller.cycle()).contains("모델 → 도구 → 모델");
    assertThat(teller.hitl()).startsWith("interruptBefore=tools");
    assertThat(teller.checkpointer()).isEqualTo("new MemorySaver()");
    assertThat(teller.tools()).containsExactly("run_shell", "read_page");
    assertThat(rules(t, "teller")).contains("tool.exec").doesNotContain("tool.hitl");
    assertThat(t.prompts()).extracting(AgentTuning.Prompt::name).contains("SYSTEM_PROMPT");
    var helper = agent(t, "helper");
    assertThat(helper.tools()).containsExactly("(MCP 서버 도구 전체)");
    assertThat(helper.hitl()).startsWith("humanInTheLoopMiddleware@");
    assertThat(t.findings().stream().map(f -> f.rule().id())).contains("mcp.server");
  }

  @Test
  void LangChain_없는_파일은_에이전트_분석을_하지_않는다() {
    AgentTuning t =
        tuning(
            "src/a.ts",
            "export const PROMPT_TEXT = 'You are a helpful assistant for the shop.';\n"
                + "export function f() { return 1; }\n");
    assertThat(t.agents()).isEmpty();
    assertThat(t.prompts()).isEmpty();
  }
}
