package io.github.drsmin.sysmri.core.guide;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 지침 파일 답(D-152): 웹 {@code /api/agent-guide}·MCP {@code agent_guide} 가 같은 지도를 돌려준다. */
public final class GuideMaps {

  private GuideMaps() {}

  /**
   * @param markdown 이미 쓴 지침 파일 글(말 범위 안에서 쓴 것)
   */
  public static Map<String, Object> answer(AgentGuide g, GuideMarkdown.Kind kind, String markdown) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("format", AgentGuide.FORMAT);
    m.put("file", kind.file());
    m.put("files", List.of(GuideMarkdown.Kind.AGENTS.file(), GuideMarkdown.Kind.CLAUDE.file()));
    m.put("size", new LinkedHashMap<>(g.size()));
    List<Object> cmds = new ArrayList<>();
    for (GuideBuild.Cmd c : g.build().commands()) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("kind", c.kind());
      o.put("command", c.command());
      o.put("where", c.where());
      cmds.add(o);
    }
    m.put("commands", cmds);
    m.put("measured", g.build().measured());
    Map<String, Object> nt = new LinkedHashMap<>();
    g.noTouch().forEach(n -> nt.put(n.kind().name().toLowerCase(java.util.Locale.ROOT), n.total()));
    m.put("noTouch", nt);
    m.put("hotspots", g.hotspots().size());
    m.put("hard", g.hard().size());
    m.put("open", new LinkedHashMap<>(g.open()));
    m.put("openTotal", g.openTotal());
    m.put("high", g.high());
    m.put("sections", sections(markdown));
    m.put("lines", markdown.split("\n", -1).length);
    m.put("markdown", markdown);
    return m;
  }

  /** {@code ## } 제목들(미리 보기 목차). */
  static List<String> sections(String md) {
    List<String> out = new ArrayList<>();
    for (String l : md.split("\n")) {
      if (l.startsWith("## ")) {
        out.add(l.substring(3).strip());
      }
    }
    return out;
  }
}
