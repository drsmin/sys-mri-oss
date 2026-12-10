package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 기술 스택 근거 하나(FR-90~93, D-022). 그래프에는 {@code CONTAINER} 노드 하나로 들어간다.
 *
 * @param category 분류(LANGUAGE·FRAMEWORK·…)
 * @param name 이름
 * @param version 버전({@code -} = 모름)
 * @param path 근거 파일
 * @param line 근거 줄(1부터)
 * @param snippet 그 줄 원문
 * @param basis 근거 종류(pom·gradle·ant·jar·web.xml·line·script·file·syntax)
 * @param coord 패키지 좌표({@code Maven:group:artifact}·group 모르면 {@code Maven::artifact}·{@code
 *     npm:jquery}, 없으면 빈 값). 오프라인 취약점 번들(D-066)과 맞추는 열쇠
 * @param sha1 jar 파일의 SHA-1(D-069, jar 근거만, 없으면 빈 값). 해시 대응표로 좌표를 정확히 찾는 열쇠
 * @param scope 빌드 의존 범위(D-094, {@code test}·{@code provided}·{@code runtime} 등, 기본 compile 이면 빈 값).
 *     BOM 이 끌어오는 라이브러리를 셀 때 test 범위는 뺀다
 */
record StackFact(
    String category,
    String name,
    String version,
    String path,
    int line,
    String snippet,
    String basis,
    String coord,
    String sha1,
    String scope) {

  private static final int MAX_SNIPPET = 160;

  /** Maven 좌표(group 모르면 빈 칸). */
  static String maven(String group, String artifact) {
    return "Maven:" + (group == null ? "" : group.strip()) + ":" + artifact.strip();
  }

  StackFact {
    version = version == null || version.isBlank() ? "-" : version.strip();
    snippet = snippet == null ? "" : clip(snippet.strip());
    coord = coord == null ? "" : coord;
    sha1 = sha1 == null ? "" : sha1;
    scope =
        scope == null || scope.isBlank() || scope.strip().equals("compile") ? "" : scope.strip();
  }

  StackFact withCoord(String c) {
    return new StackFact(category, name, version, path, line, snippet, basis, c, sha1, scope);
  }

  StackFact withScope(String s) {
    return new StackFact(category, name, version, path, line, snippet, basis, coord, sha1, s);
  }

  String location() {
    return path + ":" + line;
  }

  /** 같은 파일·줄의 같은 항목이면 같은 id. */
  String nodeId() {
    return JavaLinker.LANGUAGE
        + ":stack:"
        + category
        + ":"
        + name
        + "@"
        + version
        + "@"
        + location();
  }

  CodeNode toNode() {
    Map<String, String> a = new LinkedHashMap<>();
    a.put(TechStack.CATEGORY, category);
    a.put(TechStack.NAME, name);
    a.put(TechStack.VERSION, version);
    a.put(TechStack.SNIPPET, snippet);
    a.put(TechStack.BASIS, basis);
    if (!coord.isEmpty()) {
      a.put(TechStack.COORD, coord);
    }
    if (!sha1.isEmpty()) {
      a.put(TechStack.SHA1, sha1);
    }
    if (!scope.isEmpty()) {
      a.put(TechStack.SCOPE, scope);
    }
    String label = version.equals("-") ? name : name + " " + version;
    return new CodeNode(nodeId(), NodeKind.CONTAINER, JavaLinker.LANGUAGE, label, location(), a);
  }

  private static String clip(String s) {
    return s.length() <= MAX_SNIPPET ? s : s.substring(0, MAX_SNIPPET) + "…";
  }
}
