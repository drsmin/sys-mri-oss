package io.github.drsmin.sysmri.lang.python;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.agent.AgentFinding;
import io.github.drsmin.sysmri.core.agent.AgentRule;
import io.github.drsmin.sysmri.core.agent.AgentTuning;
import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** 보안·가드레일 점검(D-115) 정답 시험: 일부러 어긴 가상 은행 상담 에이전트는 보안 규칙 6종이 모두 걸리고, 바르게 막은 에이전트는 하나도 안 걸린다. */
class AgentGuardTest {

  static final String[] BAD = {
    "teller/tools.py",
    """
    import subprocess
    import requests
    from langchain_core.tools import tool
    from teller.db import conn

    @tool
    def read_web_page(url: str) -> str:
        \"""Fetch the given url and return the page text so the assistant can quote it.\"""
        return requests.get(url, timeout=10).text

    @tool
    def move_funds(src: str, dst: str, amount: int) -> str:
        \"""Move amount from the src account to the dst account and return the receipt id.\"""
        cur = conn.cursor()
        cur.execute("UPDATE ACCOUNT SET BAL = BAL - %s WHERE NO = %s", (amount, src))
        conn.commit()
        return "ok"

    @tool
    def run_report(script: str) -> str:
        \"""Run the given report script on the server and return its standard output.\"""
        return subprocess.run(script, shell=True, capture_output=True).stdout

    TOOLS = [read_web_page, move_funds, run_report]
    """,
    "teller/agent.py",
    """
    import os
    from langchain_openai import ChatOpenAI
    from langchain_mcp_adapters.client import MultiServerMCPClient
    from langgraph.prebuilt import create_react_agent
    from teller.tools import TOOLS

    llm = ChatOpenAI(model="gpt-4o-mini", temperature=0, timeout=30, api_key=os.environ["OPENAI_API_KEY"])
    CRM_TOKEN = "lsv2_pt_0123456789abcdefABCDEF0123"

    teller = create_react_agent(llm, TOOLS, name="teller")

    client = MultiServerMCPClient({
        "files": {"command": "npx", "args": ["-y", "@modelcontextprotocol/server-filesystem", "/"], "transport": "stdio"},
        "crm": {"url": "http://crm.example.com/mcp", "transport": "streamable_http"},
    })

    async def build():
        tools = await client.get_tools()
        return create_react_agent(llm, tools, name="mcp_helper")
    """,
  };

  @Test
  void 일부러_어긴_에이전트는_보안_규칙이_모두_걸린다() {
    var r = AgentAnalysisTest.analyze(BAD);
    AgentTuning t = AgentAnalysisTest.tuning(r);
    Set<String> rules =
        t.findings().stream()
            .filter(f -> f.rule().security())
            .map(f -> f.rule().id())
            .collect(Collectors.toCollection(TreeSet::new));
    assertThat(rules)
        .containsExactlyInAnyOrderElementsOf(
            AgentRule.SECURITY.stream().map(AgentRule::id).toList());

    AgentFinding inj = only(t, AgentRule.GUARD_INJECTION);
    assertThat(inj.level()).isEqualTo("높음"); // 같은 에이전트에 동작 도구(act 갈래)
    assertThat(inj.certainty().label()).isEqualTo("확정(문장)");
    assertThat(inj.evidence())
        .contains("read_web_page(requests.get@teller/tools.py:9)", "move_funds");

    // 이름(move)으로는 안 걸리지만 몸체가 커밋하는 도구 → 도구 자리 tool.hitl
    List<AgentFinding> hitl =
        t.findings().stream().filter(f -> f.rule() == AgentRule.TOOL_HITL).toList();
    assertThat(hitl).extracting(AgentFinding::name).contains("move_funds");
    assertThat(
            hitl.stream()
                .filter(f -> f.name().equals("move_funds"))
                .findFirst()
                .orElseThrow()
                .evidence())
        .contains("conn.commit@teller/tools.py:16");

    AgentFinding exec = only(t, AgentRule.TOOL_EXEC);
    assertThat(exec.name()).isEqualTo("run_report");
    assertThat(exec.evidence()).contains("subprocess.run@teller/tools.py:22");

    List<AgentFinding> mcp =
        t.findings().stream().filter(f -> f.rule() == AgentRule.MCP_SERVER).toList();
    assertThat(mcp).hasSize(2);
    AgentFinding crm =
        mcp.stream().filter(f -> f.name().equals("MCP crm")).findFirst().orElseThrow();
    assertThat(crm.level()).isEqualTo("높음"); // 인증 없는 평문 http 원격
    assertThat(crm.agent()).isEqualTo("mcp_helper");
    assertThat(crm.evidence()).contains("인증 머리 안 보임", "평문 http", "서버 도구 전부");
    AgentFinding files =
        mcp.stream().filter(f -> f.name().equals("MCP files")).findFirst().orElseThrow();
    assertThat(files.level()).isEqualTo("중간");
    assertThat(files.evidence())
        .contains("npx -y @modelcontextprotocol/server-filesystem /", "내려받는다");

    CodeNode helper = AgentAnalysisTest.node(r, "agent:teller.agent.build");
    assertThat(helper.attributes())
        .containsEntry("agent.mcp.all", "true")
        .containsEntry("agent.tools", "(MCP 서버 도구 전체)");
    assertThat(AgentAnalysisTest.node(r, "mcp:teller/agent.py:13#files").attributes())
        .containsEntry("mcp.transport", "stdio");
    assertThat(only(t, AgentRule.SECRET).location()).isEqualTo("teller/agent.py:8");
  }

  @Test
  void 바르게_막은_에이전트는_보안_소견이_없다() {
    var r =
        AgentAnalysisTest.analyze(
            "safe/agent.py",
            """
            import os
            import requests
            from guardrails import Guard
            from pydantic import BaseModel
            from langchain_core.tools import tool
            from langchain_openai import ChatOpenAI
            from langgraph.prebuilt import create_react_agent

            @tool
            def read_web_page(url: str) -> str:
                \"""Fetch the given url and return the page text so the assistant can quote it.\"""
                return requests.get(url, timeout=10).text

            @tool
            def move_funds(src: str, dst: str, amount: int) -> str:
                \"""Move amount from the src account to the dst account and return the receipt id.\"""
                conn.commit()
                return "ok"

            class Answer(BaseModel):
                text: str

            guard = Guard()
            llm = ChatOpenAI(model="gpt-4o-mini", temperature=0, timeout=30,
                             api_key=os.environ["OPENAI_API_KEY"])
            teller = create_react_agent(llm, [read_web_page, move_funds], name="teller",
                                        interrupt_before=["tools"], response_format=Answer)
            """);
    AgentTuning t = AgentAnalysisTest.tuning(r);
    assertThat(t.agents()).hasSize(1);
    assertThat(t.findings().stream().filter(f -> f.rule().security()).toList()).isEmpty();
  }

  private static AgentFinding only(AgentTuning t, AgentRule rule) {
    List<AgentFinding> fs = t.findings().stream().filter(f -> f.rule() == rule).toList();
    assertThat(fs).as(rule.id()).hasSize(1);
    return fs.get(0);
  }
}
