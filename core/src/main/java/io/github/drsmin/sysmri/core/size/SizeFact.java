package io.github.drsmin.sysmri.core.size;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.Map;
import java.util.TreeMap;

/**
 * 소스량 사실(D-128) 노드 계약. core {@link SizeScan} 이 분석 때 한 번 싣는다 — 파일마다가 아니라 (쓰임새, 모듈, 언어)마다 하나라 그래프가
 * 커지지 않는다. 위치는 비워 "분석 파일" 수에 끼지 않게 한다.
 *
 * <p>id {@code size:<쓰임새>:<모듈>:<언어>} · 쓰임새 = {@code main}(업무)·{@code test}(시험)·{@code generated}(생성
 * 코드)·{@code external}(들여온 남의 코드)
 */
public final class SizeFact {

  public static final String PREFIX = "size:";
  public static final String LANGUAGE = "size";

  public static final String ROLE = "size.role";
  public static final String MODULE = "size.module";
  public static final String LANG = "size.lang";
  public static final String LABEL = "size.label";
  public static final String GROUP = "size.group";
  public static final String FILES = "size.files";
  public static final String LINES = "size.lines";
  public static final String CODE = "size.code";
  public static final String COMMENT = "size.comment";
  public static final String BLANK = "size.blank";

  public static final String MAIN = "main";
  public static final String TEST = "test";
  public static final String GENERATED = "generated";
  public static final String EXTERNAL = "external";

  private SizeFact() {}

  /** 노드 하나로 읽은 값. */
  public record Row(
      String role,
      String module,
      String lang,
      String label,
      String group,
      int files,
      SizeCount n) {}

  static CodeNode node(Row r) {
    Map<String, String> a = new TreeMap<>();
    a.put(ROLE, r.role());
    a.put(MODULE, r.module());
    a.put(LANG, r.lang());
    a.put(LABEL, r.label());
    a.put(GROUP, r.group());
    a.put(FILES, String.valueOf(r.files()));
    a.put(LINES, String.valueOf(r.n().lines()));
    a.put(CODE, String.valueOf(r.n().code()));
    a.put(COMMENT, String.valueOf(r.n().comment()));
    a.put(BLANK, String.valueOf(r.n().blank()));
    return new CodeNode(
        PREFIX + r.role() + ":" + r.module() + ":" + r.lang(),
        NodeKind.CONTAINER,
        LANGUAGE,
        r.label(),
        "",
        a);
  }

  /** 이 노드가 소스량 사실인가. */
  public static boolean is(CodeNode n) {
    return n.kind() == NodeKind.CONTAINER && n.id().startsWith(PREFIX);
  }

  static Row read(CodeNode n) {
    Map<String, String> a = n.attributes();
    return new Row(
        a.getOrDefault(ROLE, MAIN),
        a.getOrDefault(MODULE, "(전체)"),
        a.getOrDefault(LANG, ""),
        a.getOrDefault(LABEL, n.name()),
        a.getOrDefault(GROUP, SizeLang.CODE),
        num(a.get(FILES)),
        new SizeCount(num(a.get(LINES)), num(a.get(CODE)), num(a.get(COMMENT)), num(a.get(BLANK))));
  }

  private static int num(String s) {
    try {
      return s == null ? 0 : Integer.parseInt(s.trim());
    } catch (NumberFormatException e) {
      return 0;
    }
  }
}
