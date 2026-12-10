package io.github.drsmin.sysmri.core.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 보안 규칙(D-115) 도구 이름 낱말: 밑줄·대소문자 바뀜으로 가르고, 5자 이상 낱말만 앞머리로 맞춘다. */
class AgentGuardNamesTest {

  @Test
  void 이름_낱말은_밑줄과_대소문자_바뀜으로_가른다() {
    List<String> exec = List.of("shell", "repl");
    assertThat(AgentGuardChecks.hit("PythonREPLTool", exec)).isTrue();
    assertThat(AgentGuardChecks.hit("ShellTool", exec)).isTrue();
    assertThat(AgentGuardChecks.hit("reply_to_customer", exec)).isFalse();
    List<String> web = List.of("tavily", "web", "scrape");
    assertThat(AgentGuardChecks.hit("TavilySearch", web)).isTrue();
    assertThat(AgentGuardChecks.hit("scraper_tool", web)).isTrue();
    assertThat(AgentGuardChecks.hit("webhook_notify", web)).isFalse();
  }
}
