package io.github.drsmin.sysmri.core.analysis;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 언어를 넘는 HTTP 연결(D-111). 화면 쪽 함수가 속성 {@code http.calls}({@code GET /api/v1/items/{} @12;POST
 * /x @30}) 로 실은 백엔드 호출을, 같은 그래프의 API 진입점({@code entry.type=api} 의 {@code web.path}·{@code
 * http.verbs}) 과 ROUTES_TO 로 잇는다. 플러그인끼리는 서로를 모르므로(D-004) 합친 뒤 core 가 한다 — React 화면과 Java·Python
 * 서버를 한 폴더로 분석하면 화면 → 서버 SQL 까지 한 흐름이 된다.
 *
 * <p>경로 비교는 마디 단위: 자리 변수({@code {id}}·{@code :id}·{@code <int:id>}·{@code [id]}·{@code $id}·{@code
 * {}})는 아무 마디와, {@code {x*}}·{@code **} 는 나머지 전부와 맞는다. 정확히 맞으면 신뢰도 높음, 한쪽 경로가 다른 쪽 뒤에 붙은 것이면(기본
 * URL·게이트웨이 접두가 달라서) 그 하나뿐이고 마디가 둘 이상 맞을 때만 {@code medium}. 메서드는 둘 다 알 때만 거른다.
 */
final class HttpLinks {

  static final String ATTR = "http.calls";

  private static final Pattern ENTRY = Pattern.compile("^(\\S+) (\\S+) @(\\d+)$");

  private record Api(String id, String[] segs, Set<String> verbs) {}

  private HttpLinks() {}

  /** 새로 낼 엣지(이미 있는 것과 겹치면 부르는 쪽이 거른다). */
  static List<CodeEdge> link(Map<String, CodeNode> nodes) {
    List<Api> apis = apis(nodes);
    List<CodeEdge> out = new ArrayList<>();
    if (apis.isEmpty()) {
      return out;
    }
    for (CodeNode n : nodes.values()) {
      String calls = n.attributes().get(ATTR);
      if (calls == null || calls.isBlank()) {
        continue;
      }
      String file =
          n.location().contains(":")
              ? n.location().substring(0, n.location().lastIndexOf(':'))
              : n.location();
      for (String c : calls.split(";")) {
        Matcher m = ENTRY.matcher(c.strip());
        if (m.matches()) {
          match(
              n.id(),
              m.group(1).toUpperCase(Locale.ROOT),
              m.group(2),
              file + ":" + m.group(3),
              apis,
              out);
        }
      }
    }
    return out;
  }

  private static void match(
      String from, String verb, String url, String where, List<Api> apis, List<CodeEdge> out) {
    String[] client = segs(url);
    List<Api> exact = new ArrayList<>();
    List<Api> suffix = new ArrayList<>();
    for (Api a : apis) {
      if (!a.verbs().isEmpty() && !a.verbs().contains(verb)) {
        continue;
      }
      if (same(client, 0, a.segs(), 0)) {
        exact.add(a);
      } else if (tail(client, a.segs())) {
        suffix.add(a);
      }
    }
    List<Api> hits = !exact.isEmpty() ? exact : suffix.size() == 1 ? suffix : List.of();
    for (Api a : hits) {
      Map<String, String> attrs = new TreeMap<>();
      attrs.put("location", where);
      attrs.put("route.url", url);
      attrs.put("route.method", verb);
      attrs.put("http.link", exact.isEmpty() ? "suffix" : "exact");
      if (exact.isEmpty()) {
        attrs.put("confidence", "medium");
      }
      out.add(new CodeEdge(from, a.id(), EdgeKind.ROUTES_TO, EdgeOrigin.STATIC, attrs));
    }
  }

  /** 한쪽이 다른 쪽 뒤에 붙었나(짧은 쪽 마디가 둘 이상이고 그 마디들이 글자로 하나 이상 맞을 때). */
  private static boolean tail(String[] a, String[] b) {
    String[] shorter = a.length <= b.length ? a : b;
    String[] longer = a.length <= b.length ? b : a;
    if (shorter.length < 2 || shorter.length == longer.length) {
      return false;
    }
    long literal = Arrays.stream(shorter).filter(s -> !wild(s) && !rest(s)).count();
    return literal >= 1 && same(shorter, 0, longer, longer.length - shorter.length);
  }

  private static boolean same(String[] a, int i, String[] b, int j) {
    while (i < a.length && j < b.length) {
      if (rest(a[i]) || rest(b[j])) {
        return true;
      }
      if (!wild(a[i]) && !wild(b[j]) && !a[i].equals(b[j])) {
        return false;
      }
      i++;
      j++;
    }
    return i == a.length && j == b.length;
  }

  static String[] segs(String path) {
    String p = path;
    int q = p.indexOf('?');
    if (q >= 0) {
      p = p.substring(0, q);
    }
    return Arrays.stream(p.split("/")).filter(s -> !s.isEmpty()).toArray(String[]::new);
  }

  private static boolean wild(String s) {
    return s.startsWith("{")
        || s.startsWith(":")
        || s.startsWith("<")
        || s.startsWith("[")
        || s.startsWith("$")
        || s.equals("*");
  }

  private static boolean rest(String s) {
    return s.equals("**") || s.endsWith("*}") || s.startsWith("[...") || s.startsWith("<path:");
  }

  private static List<Api> apis(Map<String, CodeNode> nodes) {
    List<Api> apis = new ArrayList<>();
    for (CodeNode n : nodes.values()) {
      if (n.kind() == NodeKind.ENTRYPOINT && "api".equals(n.attributes().get("entry.type"))) {
        String p = n.attributes().get("web.path");
        if (p != null) {
          String v = n.attributes().getOrDefault("http.verbs", "");
          Set<String> verbs =
              v.isBlank()
                  ? Set.of()
                  : Set.copyOf(Arrays.asList(v.toUpperCase(Locale.ROOT).split("\\s*,\\s*")));
          apis.add(new Api(n.id(), segs(p), verbs));
        }
      }
    }
    return apis;
  }
}
