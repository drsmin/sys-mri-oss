package io.github.drsmin.sysmri.core.fix;

import java.util.LinkedHashMap;
import java.util.Map;

/** 작업 하나를 고친 뒤 확인하는 법(D-125): 분야 명령을 규칙·파일로 좁혀 다시 돌리거나, 같은 인자의 MCP 도구. */
final class FixVerify {

  private FixVerify() {}

  /**
   * {@code sysmri <분야 명령> <원문 인자> --rule <규칙> --q <파일 이름> --json} — 답의 findings 에 이 위치·근거가 없으면
   * 해소(거르기는 JSON 답에만 걸린다).
   */
  static String cli(FixPlan p, FixTask t) {
    String src = p.meta().getOrDefault("src", "--src .");
    if (t.area() == FixArea.VULN) {
      return "sysmri vulns " + src + " --q " + quote(coord(t.target())) + " --json";
    }
    String q = fileName(t.path());
    return "sysmri "
        + t.area().command()
        + " "
        + src
        + " --rule "
        + t.rule()
        + (q.isEmpty() ? "" : " --q " + quote(q))
        + " --json";
  }

  static Map<String, Object> mcp(FixTask t) {
    Map<String, Object> args = new LinkedHashMap<>();
    if (t.area() == FixArea.VULN) {
      args.put("q", coord(t.target()));
    } else {
      args.put("rule", t.rule());
      String q = fileName(t.path());
      if (!q.isEmpty()) {
        args.put("q", q);
      }
    }
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("tool", t.area().mcpTool());
    m.put("args", args);
    return m;
  }

  static String fileName(String path) {
    int s = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
    return s < 0 ? path : path.substring(s + 1);
  }

  private static String coord(String target) {
    int sp = target.indexOf(' ');
    return sp < 0 ? target : target.substring(0, sp);
  }

  private static String quote(String s) {
    return s.matches("[\\w.\\-:/]+") ? s : "'" + s.replace("'", "'\\''") + "'";
  }
}
