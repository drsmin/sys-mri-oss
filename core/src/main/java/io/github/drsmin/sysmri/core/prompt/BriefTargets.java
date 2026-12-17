package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.List;
import java.util.Map;

/** 현대화 브리프(D-156)의 목표 구조: 거래별 패키지 나무와 라이브러리 대응표. */
final class BriefTargets {

  private BriefTargets() {}

  /** 거래 하나의 목표 패키지 나무. */
  static void structure(StringBuilder sb, BriefTx t) {
    BriefCode.Names n = t.names();
    sb.append("## ").append(Tr.t("목표 구조 (TO-BE)")).append("\n\n");
    sb.append(
            Tr.t(
                "Boot 3 모듈 하나에 거래마다 패키지 하나 — 층은 하위 패키지로 나눈다. 여러 거래가 함께 쓰는 오류 코드·예외 처리는 공통 패키지에 한 번만 둔다."))
        .append("\n\n");
    String svc = t.service() == null ? "" : t.service().simple() + "#" + t.service().method();
    String daos =
        String.join("·", t.daos().stream().map(BriefTx.Layer::simple).distinct().toList());
    sb.append("```\n");
    sb.append("src/main/java/").append(n.folder()).append("/\n");
    line(sb, "api/" + n.controller() + ".java", Tr.f("입구(REST) — 거래 {0}", t.x().key()));
    line(sb, "service/" + n.service() + ".java", svc.isEmpty() ? Tr.t("업무 규칙") : "← " + svc);
    if (t.mybatis()) {
      line(
          sb,
          "repository/" + n.mapper() + ".java",
          Tr.f("SQL {0}개", t.queries().size()) + (daos.isEmpty() ? "" : " ← " + daos));
    } else {
      line(
          sb,
          "repository/" + n.repository() + ".java",
          Tr.f("SQL {0}개", t.queries().size()) + (daos.isEmpty() ? "" : " ← " + daos));
    }
    line(sb, "dto/" + n.request() + ".java", Tr.t("요청 record"));
    String ret =
        t.service() == null
            ? ""
            : BriefCode.newReturn(BriefCode.returnType(t.service().code().text()), n);
    if (ret.contains(n.row())) {
      line(sb, "dto/" + n.row() + ".java", Tr.t("응답 record"));
    } else if (ret.equals(n.response())) {
      line(sb, "dto/" + n.response() + ".java", Tr.t("응답 record"));
    }
    String common = n.pkg().substring(0, n.pkg().lastIndexOf('.')) + ".common";
    sb.append("src/main/java/").append(common.replace('.', '/')).append("/\n");
    line(
        sb,
        "ErrorCode.java · BizException.java · ApiExceptionHandler.java",
        Tr.t("공통 — 오류 코드 값 그대로"));
    if (t.mybatis()) {
      sb.append("src/main/resources/mapper/").append(n.mapper()).append(".xml\n");
    }
    sb.append("src/main/resources/application.yml   ")
        .append("# ")
        .append(Tr.t("데이터소스(HikariCP)·JNDI"))
        .append('\n');
    sb.append("src/test/java/…/")
        .append(n.domain())
        .append("ToBeTest.java   ")
        .append("# ")
        .append(Tr.t("AS-IS 기록으로 만든 시험(tobe-tests)"))
        .append('\n');
    sb.append("```\n\n");
  }

  private static void line(StringBuilder sb, String path, String note) {
    String pad = " ".repeat(Math.max(1, 44 - path.length()));
    sb.append("  ").append(path).append(pad).append("# ").append(note).append('\n');
  }

  /** 라이브러리 대응표(스택에서 아는 것) + 늘 넣을 스타터. */
  static void libraries(StringBuilder sb, BriefTx t, Map<String, String> meta, TechStack stack) {
    List<BriefShifts.Lib> libs = BriefShifts.libraries(stack, t.mybatis());
    sb.append("### ").append(Tr.t("라이브러리")).append("\n\n");
    sb.append(Tr.t("| 지금 | Boot 3 에서 |")).append('\n').append("| --- | --- |\n");
    for (BriefShifts.Lib l : libs) {
      sb.append("| ").append(l.from()).append(" | ").append(l.to()).append(" |\n");
    }
    sb.append("| ")
        .append(Tr.t("(새로)"))
        .append(" | spring-boot-starter-web · ")
        .append(t.mybatis() ? "mybatis-spring-boot-starter" : "spring-boot-starter-jdbc")
        .append(" · spring-boot-starter-validation · spring-boot-starter-test |\n\n");
    String now = meta.getOrDefault("stack", "");
    if (!now.isEmpty()) {
      sb.append(Tr.f("지금 판: {0}", now)).append("\n\n");
    }
  }
}
