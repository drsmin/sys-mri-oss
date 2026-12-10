package io.github.drsmin.sysmri.core.size;

import java.util.List;
import java.util.Locale;

/**
 * 규모를 셀 파일 종류(D-128): 확장자 → 언어·묶음·주석 문법. 묶음은 코드·화면·SQL·설정 넷이고, 기능점수 근사와 상관없이 "소스량"만 센다.
 *
 * @param id 노드 id 에 들어가는 짧은 이름
 * @param label 사람이 읽는 이름
 * @param group 묶음(코드·화면·SQL·설정)
 * @param syntax 주석 문법
 */
public record SizeLang(String id, String label, String group, Syntax syntax) {

  public static final String CODE = "코드";
  public static final String SCREEN = "화면";
  public static final String SQL = "SQL";
  public static final String CONFIG = "설정";

  /** 묶음 순서(표·답의 순서). */
  public static final List<String> GROUPS = List.of(CODE, SCREEN, SQL, CONFIG);

  /** 주석 문법. 줄 주석·블록 주석(시작·끝)·문자열 따옴표. */
  public record Syntax(List<String> line, List<String[]> blocks, String quotes, boolean cobol) {}

  static final Syntax C =
      new Syntax(List.of("//"), List.<String[]>of(new String[] {"/*", "*/"}), "\"'`", false);
  static final Syntax HASH = new Syntax(List.of("#"), List.of(), "\"'", false);
  static final Syntax PHP =
      new Syntax(List.of("//", "#"), List.<String[]>of(new String[] {"/*", "*/"}), "\"'`", false);
  static final Syntax PY =
      new Syntax(
          List.of("#"),
          List.<String[]>of(new String[] {"\"\"\"", "\"\"\""}, new String[] {"'''", "'''"}),
          "\"'",
          false);
  static final Syntax PROPS = new Syntax(List.of("#", "!"), List.of(), "", false);
  static final Syntax SQL_S =
      new Syntax(List.of("--"), List.<String[]>of(new String[] {"/*", "*/"}), "'", false);
  static final Syntax MARKUP =
      new Syntax(List.of(), List.<String[]>of(new String[] {"<!--", "-->"}), "", false);
  static final Syntax JSP =
      new Syntax(
          List.of(),
          List.<String[]>of(new String[] {"<%--", "--%>"}, new String[] {"<!--", "-->"}),
          "",
          false);
  static final Syntax SFC =
      new Syntax(
          List.of("//"),
          List.<String[]>of(new String[] {"<!--", "-->"}, new String[] {"/*", "*/"}),
          "",
          false);
  static final Syntax CSS =
      new Syntax(List.of(), List.<String[]>of(new String[] {"/*", "*/"}), "", false);
  static final Syntax COBOL = new Syntax(List.of("*>"), List.of(), "", true);

  /** XML 은 내용으로 가른다: MyBatis·iBATIS 매퍼면 SQL, 아니면 설정. */
  static final SizeLang MAPPER = new SizeLang("mapper", "SQL 매퍼(XML)", SQL, MARKUP);

  static final SizeLang XML = new SizeLang("xml", "XML", CONFIG, MARKUP);

  private static final java.util.Map<String, SizeLang> BY_EXT = new java.util.HashMap<>();

  private static void add(SizeLang l, String... exts) {
    for (String e : exts) {
      BY_EXT.put(e, l);
    }
  }

  static {
    add(new SizeLang("java", "Java", CODE, C), "java");
    add(new SizeLang("kotlin", "Kotlin", CODE, C), "kt", "kts");
    add(new SizeLang("groovy", "Groovy", CODE, C), "groovy");
    add(new SizeLang("js", "JavaScript", CODE, C), "js", "jsx", "mjs", "cjs");
    add(new SizeLang("ts", "TypeScript", CODE, C), "ts", "tsx");
    add(new SizeLang("python", "Python", CODE, PY), "py");
    add(new SizeLang("php", "PHP", CODE, PHP), "php", "phtml", "inc"); // D-142
    add(new SizeLang("c", "C·Pro*C", CODE, C), "c", "h", "pc");
    add(new SizeLang("cpp", "C++", CODE, C), "cpp", "cc", "hpp");
    add(new SizeLang("csharp", "C#", CODE, C), "cs");
    add(new SizeLang("go", "Go", CODE, C), "go");
    add(new SizeLang("cobol", "COBOL", CODE, COBOL), "cbl", "cob", "cpy");
    add(new SizeLang("shell", "셸", CODE, HASH), "sh", "bash", "ksh");
    add(new SizeLang("jsp", "JSP", SCREEN, JSP), "jsp", "jspf", "jspx", "tag");
    add(new SizeLang("html", "HTML", SCREEN, MARKUP), "html", "htm", "xhtml");
    add(new SizeLang("sfc", "Vue·Svelte", SCREEN, SFC), "vue", "svelte");
    add(new SizeLang("css", "CSS", SCREEN, CSS), "css", "scss", "less");
    add(new SizeLang("sql", "SQL", SQL, SQL_S), "sql", "ddl");
    add(XML, "xml");
    add(new SizeLang("yaml", "YAML", CONFIG, HASH), "yml", "yaml");
    add(new SizeLang("properties", "Properties", CONFIG, PROPS), "properties");
  }

  /** 확장자로 언어. 셀 대상이 아니면 null(문서·데이터·바이너리·묶은 JS). */
  public static SizeLang of(String rel) {
    String p = rel.replace('\\', '/').toLowerCase(Locale.ROOT);
    String name = p.substring(p.lastIndexOf('/') + 1);
    if (name.endsWith(".min.js")
        || name.endsWith(".bundle.js")
        || name.endsWith(".d.ts")
        || name.endsWith(".min.css")) {
      return null;
    }
    int dot = name.lastIndexOf('.');
    return dot < 0 ? null : BY_EXT.get(name.substring(dot + 1));
  }

  /** XML 내용을 보고 매퍼면 매퍼로. */
  static SizeLang refine(SizeLang l, String content) {
    if (l != XML) {
      return l;
    }
    String head = content.length() > 4000 ? content.substring(0, 4000) : content;
    return head.contains("<mapper") || head.contains("<sqlMap") ? MAPPER : XML;
  }

  /** 묶음 순서 번호. */
  public static int groupRank(String group) {
    int i = GROUPS.indexOf(group);
    return i < 0 ? GROUPS.size() : i;
  }
}
