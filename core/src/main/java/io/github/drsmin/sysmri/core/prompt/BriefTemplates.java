package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.text.Tr;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 현대화 브리프(D-156)의 "후" 코드 틀 — 서비스·저장소(JdbcClient)·매퍼(MyBatis 3)·입구(@RestController)·요청/응답 record. 이
 * 거래의 이름과 SQL 로 채우고, 업무 본문은 원본을 줄 단위로 옮기라는 주석으로 남긴다(검증 전 본보기).
 */
final class BriefTemplates {

  private static final String IND = "  ";

  private BriefTemplates() {}

  // ── 서비스 ──────────────────────────────────────────────

  static String service(BriefTx t, BriefTx.Layer s, List<String[]> setters) {
    BriefCode.Names n = t.names();
    String body = s.code().text();
    String ret = BriefCode.newReturn(BriefCode.returnType(body), n);
    String repo = t.mybatis() ? n.mapper() : n.repository();
    List<String[]> keep = new ArrayList<>();
    for (String[] p : setters) {
      if (!BriefCode.daoType(p[0])) {
        keep.add(p);
      }
    }
    StringBuilder sb = new StringBuilder();
    serviceHead(sb, n, ret, repo);
    sb.append("/** ")
        .append(Tr.f("원본 {0} 을 옮겼다(거래 {1}).", s.simple() + "#" + s.method(), t.x().key()))
        .append(" */\n");
    sb.append("@Service ").append(BriefCode.comment("XML <bean> 대신 컴포넌트 스캔")).append('\n');
    sb.append("public class ").append(n.service()).append(" {\n\n");
    String repoVar = BriefCode.low(repo);
    sb.append(IND).append("private final ").append(repo).append(' ').append(repoVar).append(";\n");
    for (String[] p : keep) {
      sb.append(IND)
          .append("private final ")
          .append(p[0])
          .append(' ')
          .append(p[1])
          .append("; ")
          .append(BriefCode.comment("원본과 같은 인터페이스 — 구현 빈은 그대로"))
          .append('\n');
    }
    sb.append('\n');
    constructor(sb, n.service(), repo, repoVar, keep);
    sb.append(IND)
        .append(
            t.write()
                ? "@Transactional(rollbackFor = Exception.class) "
                : "@Transactional(readOnly = true) ")
        .append(BriefCode.comment(t.write() ? "원본 tx:advice — 서비스 메서드 하나 = 트랜잭션 하나" : "읽기 거래"))
        .append('\n');
    sb.append(IND)
        .append("public ")
        .append(ret)
        .append(' ')
        .append(n.method())
        .append('(')
        .append(n.request())
        .append(" req) {\n");
    for (String k : BriefCode.inputKeys(body)) {
      sb.append(IND)
          .append(IND)
          .append("String ")
          .append(k)
          .append(" = req.")
          .append(k)
          .append("(); // ← input.get(\"")
          .append(k)
          .append("\")\n");
    }
    sb.append(IND)
        .append(IND)
        .append(BriefCode.comment("여기부터 원본 본문을 줄 단위로 옮긴다 — 검사 순서·trim·기본값·오류 코드는 그대로, 타입만 바꾼다"))
        .append('\n');
    sb.append(IND).append(IND).append(BriefCode.comment("DAO 호출은 같은 이름의 저장소 메서드로")).append('\n');
    sb.append(IND).append(IND).append("// …\n");
    sb.append(IND).append("}\n}\n");
    return sb.toString();
  }

  private static void serviceHead(StringBuilder sb, BriefCode.Names n, String ret, String repo) {
    sb.append("package ").append(n.pkg()).append(".service;\n\n");
    sb.append("import ").append(n.pkg()).append(".dto.").append(n.request()).append(";\n");
    if (ret.equals(n.response()) || ret.contains(n.row())) {
      sb.append("import ")
          .append(n.pkg())
          .append(".dto.")
          .append(ret.contains(n.row()) ? n.row() : n.response())
          .append(";\n");
    }
    sb.append("import ").append(n.pkg()).append(".repository.").append(repo).append(";\n");
    if (ret.startsWith("List<")) {
      sb.append("import java.util.List;\n");
    }
    sb.append("import org.springframework.stereotype.Service;\n");
    sb.append("import org.springframework.transaction.annotation.Transactional;\n\n");
  }

  private static void constructor(
      StringBuilder sb, String cls, String repo, String repoVar, List<String[]> keep) {
    List<String> params = new ArrayList<>();
    params.add(repo + " " + repoVar);
    keep.forEach(p -> params.add(p[0] + " " + p[1]));
    sb.append(IND)
        .append("public ")
        .append(cls)
        .append('(')
        .append(String.join(", ", params))
        .append(") { ")
        .append(BriefCode.comment("설정자 주입 대신 생성자 주입"))
        .append('\n');
    sb.append(IND)
        .append(IND)
        .append("this.")
        .append(repoVar)
        .append(" = ")
        .append(repoVar)
        .append(";\n");
    for (String[] p : keep) {
      sb.append(IND)
          .append(IND)
          .append("this.")
          .append(p[1])
          .append(" = ")
          .append(p[1])
          .append(";\n");
    }
    sb.append(IND).append("}\n\n");
  }

  // ── 저장소(JdbcClient) ──────────────────────────────────────────────

  static String repository(BriefTx t, List<BriefSource.Statement> sts) {
    BriefCode.Names n = t.names();
    StringBuilder sb = new StringBuilder();
    sb.append("package ").append(n.pkg()).append(".repository;\n\n");
    sb.append("import ").append(n.pkg()).append(".dto.").append(n.row()).append(";\n");
    sb.append("import java.util.List;\n");
    sb.append("import org.springframework.jdbc.core.simple.JdbcClient;\n");
    sb.append("import org.springframework.stereotype.Repository;\n\n");
    sb.append("@Repository\npublic class ").append(n.repository()).append(" {\n\n");
    sb.append(IND).append("private final JdbcClient jdbc;\n\n");
    sb.append(IND).append("public ").append(n.repository()).append("(JdbcClient jdbc) {\n");
    sb.append(IND).append(IND).append("this.jdbc = jdbc;\n").append(IND).append("}\n");
    for (BriefSource.Statement s : sts) {
      sb.append('\n');
      jdbcMethod(sb, s, n);
    }
    sb.append("}\n");
    return sb.toString();
  }

  private static void jdbcMethod(StringBuilder sb, BriefSource.Statement s, BriefCode.Names n) {
    List<String> params = BriefCode.params(s.body());
    String scalar = scalar(s.head());
    String ret = s.write() ? "int" : scalar.isEmpty() ? "List<" + n.row() + ">" : scalar;
    sb.append(IND)
        .append(BriefCode.comment("원본"))
        .append(' ')
        .append(s.path())
        .append(':')
        .append(s.line())
        .append(" (")
        .append(s.id())
        .append(")\n");
    List<String> args = new ArrayList<>();
    params.forEach(p -> args.add(BriefCode.fieldType(p) + " " + p));
    sb.append(IND)
        .append("public ")
        .append(ret)
        .append(' ')
        .append(leaf(s.id()))
        .append('(')
        .append(String.join(", ", args))
        .append(") {\n");
    sb.append(IND).append(IND).append("return jdbc.sql(\"\"\"\n");
    for (String l : BriefCode.named(s.body()).split("\n")) {
      sb.append(IND).append(IND).append(IND).append(IND).append(l).append('\n');
    }
    sb.append(IND).append(IND).append(IND).append(IND).append("\"\"\")\n");
    for (String p : params) {
      sb.append(IND)
          .append(IND)
          .append(IND)
          .append(".param(\"")
          .append(p)
          .append("\", ")
          .append(p)
          .append(")\n");
    }
    if (s.write()) {
      sb.append(IND).append(IND).append(IND).append(".update();\n");
    } else if (scalar.isEmpty()) {
      sb.append(IND).append(IND).append(IND).append(".query(").append(n.row()).append(".class)\n");
      sb.append(IND)
          .append(IND)
          .append(IND)
          .append(".list(); ")
          .append(BriefCode.comment("한 행이면 .optional()"))
          .append('\n');
    } else {
      sb.append(IND)
          .append(IND)
          .append(IND)
          .append(".query(")
          .append(box(scalar))
          .append(".class)\n");
      sb.append(IND).append(IND).append(IND).append(".single();\n");
    }
    sb.append(IND).append("}\n");
  }

  /** 결과 타입이 값 하나(int·long·string)면 그 자바 타입, 아니면 빈 값. */
  static String scalar(String head) {
    java.util.regex.Matcher m =
        java.util.regex.Pattern.compile("result(?:Class|Type)\\s*=\\s*\"([^\"]+)\"").matcher(head);
    if (!m.find()) {
      return "";
    }
    String c = m.group(1).replaceFirst("^java\\.lang\\.", "").toLowerCase(java.util.Locale.ROOT);
    return switch (c) {
      case "int", "integer" -> "int";
      case "long" -> "long";
      case "string" -> "String";
      default -> "";
    };
  }

  private static String box(String t) {
    return switch (t) {
      case "int" -> "Integer";
      case "long" -> "Long";
      default -> t;
    };
  }

  private static String leaf(String id) {
    String s = id.substring(id.lastIndexOf('.') + 1);
    return s.isEmpty() ? "query" : s;
  }

  // ── 매퍼(MyBatis 3) ──────────────────────────────────────────────

  static String mapper(BriefTx t, List<BriefSource.Statement> sts) {
    BriefCode.Names n = t.names();
    StringBuilder sb = new StringBuilder();
    sb.append("// ").append(n.folder()).append("/repository/").append(n.mapper()).append(".java\n");
    sb.append("@Mapper\npublic interface ").append(n.mapper()).append(" {\n");
    for (BriefSource.Statement s : sts) {
      String scalar = scalar(s.head());
      String ret = s.write() ? "int" : scalar.isEmpty() ? "List<" + n.row() + ">" : scalar;
      sb.append(IND)
          .append(ret)
          .append(' ')
          .append(leaf(s.id()))
          .append("(Map<String, Object> params); ")
          .append(BriefCode.comment("또는 요청 record"))
          .append('\n');
    }
    sb.append("}\n");
    return sb.toString();
  }

  static String mapperXml(BriefTx t, List<BriefSource.Statement> sts) {
    BriefCode.Names n = t.names();
    StringBuilder sb = new StringBuilder();
    sb.append("<!-- src/main/resources/mapper/").append(n.mapper()).append(".xml -->\n");
    sb.append("<mapper namespace=\"")
        .append(n.pkg())
        .append(".repository.")
        .append(n.mapper())
        .append("\">\n");
    for (BriefSource.Statement s : sts) {
      String scalar = scalar(s.head());
      sb.append(IND).append('<').append(s.kind()).append(" id=\"").append(leaf(s.id())).append('"');
      if (!s.write()) {
        sb.append(" resultType=\"")
            .append(
                scalar.isEmpty()
                    ? n.pkg() + ".dto." + n.row()
                    : box(scalar).equals("String") ? "string" : scalar)
            .append('"');
      }
      sb.append(">\n");
      for (String l : BriefCode.mybatis(s.body()).split("\n")) {
        sb.append(IND).append(IND).append(l).append('\n');
      }
      sb.append(IND).append("</").append(s.kind()).append(">\n");
    }
    sb.append("</mapper>\n");
    return sb.toString();
  }

  // ── 입구 ──────────────────────────────────────────────

  static String controller(BriefTx t, String ret) {
    BriefCode.Names n = t.names();
    String path =
        "/api/"
            + t.x()
                .key()
                .toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9/]+", "-")
                .replaceAll("^/+", "");
    StringBuilder sb = new StringBuilder();
    sb.append("package ").append(n.pkg()).append(".api;\n\n");
    sb.append("import ").append(n.pkg()).append(".dto.").append(n.request()).append(";\n");
    if (ret.contains(n.row()) || ret.equals(n.response())) {
      sb.append("import ")
          .append(n.pkg())
          .append(".dto.")
          .append(ret.contains(n.row()) ? n.row() : n.response())
          .append(";\n");
    }
    sb.append("import ").append(n.pkg()).append(".service.").append(n.service()).append(";\n");
    if (ret.startsWith("List<")) {
      sb.append("import java.util.List;\n");
    }
    sb.append("import org.springframework.web.bind.annotation.*;\n\n");
    sb.append("@RestController\n@RequestMapping(\"").append(path).append("\")\n");
    sb.append("public class ").append(n.controller()).append(" {\n\n");
    sb.append(IND).append("private final ").append(n.service()).append(" service;\n\n");
    sb.append(IND)
        .append("public ")
        .append(n.controller())
        .append('(')
        .append(n.service())
        .append(" service) {\n");
    sb.append(IND).append(IND).append("this.service = service;\n").append(IND).append("}\n\n");
    if (t.write()) {
      sb.append(IND).append("@PostMapping\n");
      sb.append(IND)
          .append("public ")
          .append(ret)
          .append(' ')
          .append(n.method())
          .append("(@RequestBody ")
          .append(n.request())
          .append(" req) {\n");
    } else {
      sb.append(IND).append("@GetMapping\n");
      sb.append(IND)
          .append("public ")
          .append(ret)
          .append(' ')
          .append(n.method())
          .append("(@ModelAttribute ")
          .append(n.request())
          .append(" req) {\n");
    }
    sb.append(IND)
        .append(IND)
        .append(ret.equals("void") ? "" : "return ")
        .append("service.")
        .append(n.method())
        .append("(req);\n");
    sb.append(IND).append("}\n}\n");
    return sb.toString();
  }

  // ── 요청·응답 ──────────────────────────────────────────────

  static String records(BriefTx t, List<String> keys, String ret, List<String> fields) {
    BriefCode.Names n = t.names();
    StringBuilder sb = new StringBuilder();
    sb.append("// ")
        .append(n.folder())
        .append("/dto/")
        .append(n.request())
        .append(".java — ")
        .append(Tr.t("입력 키 그대로, 값은 문자열(원본 Map 과 같게)"))
        .append('\n');
    sb.append("public record ")
        .append(n.request())
        .append('(')
        .append(components(keys, true))
        .append(") {}\n");
    String out = ret.contains(n.row()) ? n.row() : ret.equals(n.response()) ? n.response() : "";
    if (!out.isEmpty()) {
      sb.append("\n// ")
          .append(n.folder())
          .append("/dto/")
          .append(out)
          .append(".java — ")
          .append(Tr.t("필드 이름은 원본 응답 키 그대로, 타입은 짐작 — 원본 VO·컬럼으로 확정"))
          .append('\n');
      sb.append("public record ")
          .append(out)
          .append('(')
          .append(components(fields, false))
          .append(") {}\n");
    }
    return sb.toString();
  }

  private static String components(List<String> names, boolean strings) {
    Set<String> seen = new LinkedHashSet<>(names);
    List<String> out = new ArrayList<>();
    for (String k : seen) {
      out.add((strings ? "String" : BriefCode.fieldType(k)) + " " + k);
    }
    return out.isEmpty() ? "" : String.join(", ", out);
  }
}
