package io.github.drsmin.sysmri.core.size;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.quality.QualityScan;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 원문 → 소스량 사실(D-128). {@code ProjectAnalyzer} 가 언어 플러그인과 따로 한 번 부른다 — 언어 플러그인이 없는
 * 파일(JSP·SQL·XML·COBOL·셸 등)도 센다. 쓰임새(업무·시험·생성·들여온 코드)는 코드 품질(D-123)과 같은 기준.
 */
public final class SizeScan {

  /** MyBatis Generator 가 주석 없이 낸 매퍼(XML 의 Example_Where_Clause·인터페이스의 ...ByExample). */
  private static final java.util.regex.Pattern MBG =
      java.util.regex.Pattern.compile(
          "<sql id=\"Example_Where_Clause\">|\\b(?:count|select|delete|update\\w*)ByExample\\s*\\(");

  private SizeScan() {}

  /** 원문 하나. */
  public record Text(String path, String content) {}

  /** 셀 파일인가(확장자). */
  public static boolean wanted(String rel) {
    return SizeLang.of(rel) != null;
  }

  /** 파일 모두 → (쓰임새, 모듈, 언어)마다 노드 하나. */
  public static List<CodeNode> scan(List<Text> texts) {
    Acc acc = new Acc();
    texts.forEach(t -> acc.add(t.path(), t.content()));
    return acc.nodes();
  }

  /** 파일을 하나씩 더하는 모음(원문을 붙잡아 두지 않는다 — 파일마다 센 값만). */
  public static final class Acc {
    private record One(String rel, SizeLang lang, String role, SizeCount n) {}

    private final List<One> files = new ArrayList<>();

    public void add(String path, String content) {
      String rel = path.replace('\\', '/');
      SizeLang l = SizeLang.of(rel);
      if (l != null) {
        l = SizeLang.refine(l, content);
        files.add(new One(rel, l, role(rel, content, l), SizeCount.of(content, l.syntax())));
      }
    }

    public List<CodeNode> nodes() {
      Set<String> made = made();
      Map<String, SizeFact.Row> rows = new TreeMap<>();
      for (One f : files) {
        String role = made.contains(f.rel()) ? SizeFact.GENERATED : f.role();
        String module = QualityScan.module(f.rel());
        String key = role + ":" + module + ":" + f.lang().id();
        SizeFact.Row old = rows.get(key);
        SizeLang l = f.lang();
        rows.put(
            key,
            old == null
                ? new SizeFact.Row(role, module, l.id(), l.label(), l.group(), 1, f.n())
                : new SizeFact.Row(
                    role,
                    module,
                    l.id(),
                    l.label(),
                    l.group(),
                    old.files() + 1,
                    old.n().plus(f.n())));
      }
      List<CodeNode> out = new ArrayList<>();
      rows.values().forEach(r -> out.add(SizeFact.node(r)));
      return out;
    }

    /**
     * 짝으로 알아보는 생성물: Sass·Less 로 만든 CSS(같은 이름 .scss·.less 가 있다) · MyBatis Generator 모델(같은 폴더에 {@code
     * <이름>Example.java}).
     */
    private Set<String> made() {
      Set<String> names = new HashSet<>();
      files.forEach(f -> names.add(f.rel()));
      Set<String> sass = new HashSet<>();
      for (String r : names) {
        if (r.endsWith(".scss") || r.endsWith(".less")) {
          sass.add(base(r).replaceFirst("^_", ""));
        }
      }
      Set<String> out = new HashSet<>();
      for (String r : names) {
        if (r.endsWith(".css") && sass.contains(base(r))) {
          out.add(r);
        }
        if (r.endsWith(".java") && names.contains(r.replaceFirst("\\.java$", "Example.java"))) {
          out.add(r);
        }
      }
      return out;
    }

    private static String base(String rel) {
      String n = rel.substring(rel.lastIndexOf('/') + 1);
      return n.substring(0, n.lastIndexOf('.'));
    }
  }

  static String role(String rel, String content, SizeLang l) {
    if (QualityScan.external(rel)) {
      return SizeFact.EXTERNAL;
    }
    if (l.group().equals(SizeLang.CODE) && QualityScan.testPath(rel)
        || rel.contains("/src/test/")
        || rel.startsWith("src/test/")) {
      return SizeFact.TEST;
    }
    if (rel.contains("/generated/")
        || rel.contains("/generated-sources/")
        || QualityScan.generated(content)
        || MBG.matcher(content).find()) {
      return SizeFact.GENERATED;
    }
    return SizeFact.MAIN;
  }
}
