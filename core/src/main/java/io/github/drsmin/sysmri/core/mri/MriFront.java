package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 화면(프런트) 소견(D-112). 언어 플러그인이 실은 중립 속성만 본다 — {@code ui.client}(브라우저 번들로 가는 코드)·{@code ui.secrets}(그
 * 파일의 키처럼 보이는 값)·{@code ui.lines}(클라이언트 컴포넌트 줄 수)·{@code http.loop}(반복문 안 API 호출). 소견 조건·숫자는 여기,
 * 말·중요도는 기준 파일 {@code finding.front.*}(D-076)와 언어 말투(D-110).
 */
final class MriFront {

  /** 이 줄 수 이상인 클라이언트 컴포넌트를 "크다" 로 본다. */
  static final int LARGE_LINES = 300;

  private static final int SHOW = 5;

  /** 소견 키와 자리 값. */
  record Hit(String key, Map<String, String> vars) {}

  private MriFront() {}

  static List<Hit> hits(CodeGraph g) {
    List<Hit> out = new ArrayList<>();
    secrets(g, out);
    loops(g, out);
    large(g, out);
    return out;
  }

  private static List<CodeNode> sorted(CodeGraph g) {
    return g.nodes().values().stream().sorted(Comparator.comparing(CodeNode::id)).toList();
  }

  private static void secrets(CodeGraph g, List<Hit> out) {
    List<String> names = new ArrayList<>();
    for (CodeNode n : sorted(g)) {
      String s = n.attributes().get("ui.secrets");
      if (s == null || s.isBlank()) {
        continue;
      }
      String file = file(n);
      for (String one : s.split(";")) {
        // 이름=가린 값@줄
        int at = one.lastIndexOf('@');
        String nameVal = at > 0 ? one.substring(0, at) : one;
        String line = at > 0 ? one.substring(at + 1) : "";
        names.add(file + ":" + line + " " + nameVal.replace('=', ' '));
      }
    }
    if (!names.isEmpty()) {
      out.add(new Hit("front.secret", vars(names.size(), names)));
    }
  }

  private static void loops(CodeGraph g, List<Hit> out) {
    List<String> names = new ArrayList<>();
    int count = 0;
    for (CodeNode n : sorted(g)) {
      String s = n.attributes().get("http.loop");
      if (s == null || s.isBlank()) {
        continue;
      }
      String[] calls = s.split(";");
      count += calls.length;
      List<String> what = new ArrayList<>();
      for (String c : calls) {
        // GET /x @12 map
        String[] p = c.strip().split(" ");
        what.add(p.length >= 4 ? p[0] + " " + p[1] + ", " + p[3] : c.strip());
      }
      names.add(n.name() + "(" + String.join("; ", what) + ")");
    }
    if (count > 0) {
      out.add(new Hit("front.fetch.loop", vars(count, names)));
    }
  }

  private static void large(CodeGraph g, List<Hit> out) {
    List<CodeNode> big = new ArrayList<>();
    for (CodeNode n : g.nodes().values()) {
      if (n.kind() == NodeKind.FUNCTION
          && "true".equals(n.attributes().get("ui.client"))
          && lines(n) >= LARGE_LINES) {
        big.add(n);
      }
    }
    if (big.isEmpty()) {
      return;
    }
    big.sort(Comparator.comparingInt(MriFront::lines).reversed().thenComparing(CodeNode::id));
    List<String> names = big.stream().map(n -> f("{0}({1}줄)", n.name(), lines(n))).toList();
    Map<String, String> v = vars(big.size(), names);
    v.put("lines", Integer.toString(LARGE_LINES));
    out.add(new Hit("front.client.large", v));
  }

  private static int lines(CodeNode n) {
    try {
      return Integer.parseInt(n.attributes().getOrDefault("ui.lines", "0"));
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  private static String file(CodeNode n) {
    String loc = n.location();
    int colon = loc.lastIndexOf(':');
    return colon > 0 ? loc.substring(0, colon) : loc;
  }

  private static Map<String, String> vars(int count, List<String> names) {
    Map<String, String> v = new LinkedHashMap<>();
    v.put("count", Integer.toString(count));
    String shown = String.join(", ", names.subList(0, Math.min(SHOW, names.size())));
    v.put("names", names.size() > SHOW ? f("{0} 외 {1}곳", shown, names.size() - SHOW) : shown);
    return v;
  }
}
