package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 이미 모은 프로젝트의 공통 타입(D-061)을 새 거래 생성에 넘긴다(D-062). 브리프에 원문을 싣고, 생성 코드가 import 해 쓴 타입만 원문 그대로 생성 폴더의
 * 공통 패키지에 넣어 검증·특성 테스트·혼자 빌드가 그대로 서게 한다. 그 거래를 모을 때 {@link SharedTypes} 가 같은 원문인지 보고 이미 있는 타입의 사용자로
 * 붙인다.
 *
 * @param pkg 공통 패키지(없으면 빈 문자열)
 * @param sources FQCN → 원문(디스크 그대로)
 */
record CommonTypes(String pkg, Map<String, String> sources) {

  static final CommonTypes NONE = new CommonTypes("", Map.of());

  private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);
  private static final Pattern PACKAGE = Pattern.compile("(?m)^package\\s+([\\w.]+)\\s*;");

  CommonTypes {
    sources = java.util.Collections.unmodifiableMap(new TreeMap<>(sources));
  }

  boolean isEmpty() {
    return sources.isEmpty();
  }

  /**
   * 모은 프로젝트({@code sysmri assemble} 결과)의 공통 타입을 읽는다.
   *
   * @throws IllegalArgumentException 모은 프로젝트가 아니거나 상태에 적힌 파일이 없다
   */
  static CommonTypes read(Path project) throws IOException {
    ProjectState st =
        ProjectState.read(project)
            .orElseThrow(
                () ->
                    new IllegalArgumentException(
                        "--common 은 sysmri assemble 로 모은 프로젝트다("
                            + ProjectState.FILE
                            + " 없음): "
                            + project));
    Map<String, String> src = new TreeMap<>();
    for (String fqcn : st.commons().types().keySet()) {
      Path f = project.resolve(path(fqcn));
      if (!Files.isRegularFile(f)) {
        throw new IllegalArgumentException("상태에 있는 공통 타입 파일이 없다: " + f);
      }
      src.put(fqcn, Files.readString(f, StandardCharsets.UTF_8));
    }
    return new CommonTypes(st.commonPackage(), src);
  }

  /** 프로젝트 기준 경로 {@code src/main/java/a/b/C.java}. */
  static String path(String fqcn) {
    return "src/main/java/" + fqcn.replace('.', '/') + ".java";
  }

  /** 공통 패키지 아래 경로인가. */
  boolean inPackage(String rel) {
    return !pkg.isEmpty() && rel.startsWith("src/main/java/" + pkg.replace('.', '/') + "/");
  }

  /**
   * 생성 코드(공통 패키지 밖 Java 원문)가 쓰는 공통 타입과 그 타입들이 다시 쓰는 공통 타입(닫힘).
   *
   * @param code 경로 → 원문
   */
  Set<String> used(Map<String, String> code) {
    Set<String> out = new TreeSet<>();
    if (isEmpty()) {
      return out;
    }
    Deque<String> todo = new ArrayDeque<>();
    code.forEach(
        (rel, src) -> {
          if (rel.endsWith(".java") && !inPackage(rel)) {
            todo.addAll(refs(src, null));
          }
        });
    while (!todo.isEmpty()) {
      String f = todo.pop();
      if (out.add(f)) {
        todo.addAll(refs(sources.get(f), f));
      }
    }
    return out;
  }

  /**
   * 원문이 가리키는 공통 타입. 점으로 이은 이름(import·FQCN·와일드카드 import)과, 공통 타입 자신이면 같은 패키지의 단순 이름까지 본다.
   *
   * @param self 원문이 공통 타입이면 그 FQCN(아니면 null)
   */
  private Set<String> refs(String src, String self) {
    String text = COMMENTS.matcher(src).replaceAll(" ");
    Set<String> out = new TreeSet<>();
    Matcher q =
        Pattern.compile("\\b" + Pattern.quote(pkg) + "\\.([\\w.]*\\*|[\\w.]*\\w)").matcher(text);
    while (q.find()) {
      String tail = q.group(1);
      out.addAll(tail.equals("*") || tail.endsWith(".*") ? wildcard(tail) : longest(tail));
    }
    String own = self != null ? self.substring(0, self.lastIndexOf('.')) : packageOf(text);
    for (String f : sources.keySet()) {
      String p = f.substring(0, f.lastIndexOf('.'));
      if (p.equals(own) && !f.equals(self)) {
        String simple = f.substring(f.lastIndexOf('.') + 1);
        if (Pattern.compile("\\b" + Pattern.quote(simple) + "\\b").matcher(text).find()) {
          out.add(f);
        }
      }
    }
    return out;
  }

  private static String packageOf(String text) {
    Matcher m = PACKAGE.matcher(text);
    return m.find() ? m.group(1) : "";
  }

  /** {@code sub.*} → 그 패키지 바로 아래 공통 타입. */
  private Set<String> wildcard(String tail) {
    String p = tail.equals("*") ? pkg : pkg + "." + tail.substring(0, tail.length() - 2);
    Set<String> out = new TreeSet<>();
    sources.keySet().stream()
        .filter(f -> f.substring(0, f.lastIndexOf('.')).equals(p))
        .forEach(out::add);
    return out;
  }

  /** {@code sub.X.Inner.CONST} → 있는 공통 타입 중 가장 긴 앞부분. */
  private Set<String> longest(String tail) {
    String[] parts = tail.split("\\.");
    for (int n = parts.length; n >= 1; n--) {
      String f = pkg + "." + String.join(".", java.util.Arrays.copyOf(parts, n));
      if (sources.containsKey(f)) {
        return Set.of(f);
      }
    }
    return Set.of();
  }

  /**
   * 생성 파일에 공통 타입을 넣는다: 생성기가 공통 패키지에 쓴 파일은 빼고(고친 공통 타입은 쓰지 않는다), 생성 코드가 쓰는 공통 타입 원문을 그대로.
   *
   * @return 넣은 뒤의 파일과 넣은 공통 타입·생성기가 공통 패키지에 새로 쓴(없는) 타입
   */
  Injected inject(Map<String, String> files) {
    Map<String, String> out = new LinkedHashMap<>();
    Set<String> foreign = new TreeSet<>();
    files.forEach(
        (rel, src) -> {
          if (inPackage(rel) && rel.endsWith(".java")) {
            String fqcn =
                rel.substring("src/main/java/".length(), rel.length() - ".java".length())
                    .replace('/', '.');
            if (!sources.containsKey(fqcn)) {
              foreign.add(fqcn);
            }
            return;
          }
          out.put(rel, src);
        });
    Set<String> used = used(out);
    used.forEach(f -> out.put(path(f), sources.get(f)));
    return new Injected(out, used, foreign);
  }

  /**
   * @param files 공통 타입을 넣은 생성 파일
   * @param used 넣은 공통 타입
   * @param foreign 생성기가 공통 패키지에 쓴, 프로젝트에 없는 타입(거절 사유)
   */
  record Injected(Map<String, String> files, Set<String> used, Set<String> foreign) {}

  /** 생성 폴더(통과한 시도)에서 쓰는 공통 타입 — 넣은 원문이 디스크에 있다. */
  Set<String> usedIn(Path generated) throws IOException {
    if (isEmpty()) {
      return Set.of();
    }
    Map<String, String> code = new LinkedHashMap<>();
    for (Path f : JavaBuild.javaFiles(generated.resolve("src/main/java"))) {
      code.put(
          generated.relativize(f).toString().replace('\\', '/'),
          Files.readString(f, StandardCharsets.UTF_8));
    }
    return used(code);
  }

  /** 브리프 절: 공통 타입 원문. */
  String briefSection() {
    if (isEmpty()) {
      return "";
    }
    StringBuilder sb =
        new StringBuilder("\n## 이미 있는 공통 타입 (`").append(pkg).append("`, ").append(sources.size());
    sb.append("개)\n\n이미 모은 프로젝트에서 여러 거래가 같이 쓰는 타입이다. 고치지 않고 import 해 쓴다.\n\n");
    sources.forEach(
        (f, src) ->
            sb.append("### ").append(f).append("\n\n```java\n").append(src).append("```\n\n"));
    return sb.toString();
  }

  /** 생성 규칙 한 줄. */
  String rule() {
    return "- **이미 모은 프로젝트의 공통 타입이 있다**(아래 `"
        + pkg
        + "` 원문 "
        + sources.size()
        + "개: "
        + String.join(", ", simpleNames(sources.keySet()))
        + "). 같은 역할(같은 SQL·필드·오류 코드)이면 새로 만들지 말고 `import "
        + pkg
        + ".…;` 로 **그대로** 쓴다. 고치지 않는다 — 다른 거래가 같이 쓰고, 에이전트가 원문을 넣는다(`"
        + pkg
        + "` 아래에 파일을 쓰면 버리고, 없는 타입이면 거절한다). 모양이 맞지 않으면(필드·메서드·SQL 이 다르면) base 패키지에 따로 만든다."
        + " 검증·특성 테스트는 그 패키지도 스캔한다.";
  }

  private static java.util.List<String> simpleNames(Collection<String> fqcns) {
    return fqcns.stream().map(f -> "`" + f.substring(f.lastIndexOf('.') + 1) + "`").toList();
  }
}
