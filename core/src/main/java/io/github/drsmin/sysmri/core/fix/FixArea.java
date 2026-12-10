package io.github.drsmin.sysmri.core.fix;

import java.util.Arrays;
import java.util.List;

/** 작업 지시서의 분야: 소견을 내는 분석 세트 하나와 그 확인 명령·MCP 도구. */
public enum FixArea {
  SAST("sast", "코드 보안", "sast", "code_security"),
  PRIVACY("privacy", "개인정보 흐름", "privacy", "privacy_flow"),
  VULN("vuln", "라이브러리 취약점", "vulns", "vulnerabilities"),
  SQL("sql", "SQL 튜닝", "sql-tuning", "sql_tuning"),
  BATCH("batch", "배치·스케줄", "batch", "batch_schedule"),
  INFRA("infra", "인프라·설정", "infra", "infra_config"),
  QUALITY("quality", "코드 품질·테스트", "quality", "code_quality"),
  AGENT("agent", "LLM 에이전트", "agent-tuning", "agent_findings");

  private final String id;
  private final String title;
  private final String command;
  private final String mcpTool;

  FixArea(String id, String title, String command, String mcpTool) {
    this.id = id;
    this.title = title;
    this.command = command;
    this.mcpTool = mcpTool;
  }

  public String id() {
    return id;
  }

  public String title() {
    return title;
  }

  /** 같은 소견만 따로 보는 CLI 명령({@code sysmri <command>}). */
  public String command() {
    return command;
  }

  /** 같은 소견을 주는 MCP 도구. */
  public String mcpTool() {
    return mcpTool;
  }

  public static FixArea of(String id) {
    for (FixArea a : values()) {
      if (a.id.equalsIgnoreCase(id.trim()) || a.name().equalsIgnoreCase(id.trim())) {
        return a;
      }
    }
    throw new IllegalArgumentException("모르는 분야: " + id + " (" + String.join("·", ids()) + ")");
  }

  /** {@code sast,privacy} → 분야 집합. 빈 값 = 빈 집합(전부). */
  public static java.util.Set<FixArea> parse(String s) {
    java.util.Set<FixArea> set = java.util.EnumSet.noneOf(FixArea.class);
    if (s != null) {
      Arrays.stream(s.split(",")).filter(x -> !x.isBlank()).map(FixArea::of).forEach(set::add);
    }
    return set;
  }

  public static List<String> ids() {
    return Arrays.stream(values()).map(FixArea::id).toList();
  }
}
