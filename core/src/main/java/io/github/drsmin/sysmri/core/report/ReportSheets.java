package io.github.drsmin.sysmri.core.report;

import io.github.drsmin.sysmri.core.query.ChangeImpact;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.Hop;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 리포트·CRUD 매트릭스 → 내보내기 표(FR-103). 심의 양식에 붙이기 쉽게 한 칸에 한 값, 근거 경로는 한 줄 문자열. */
public final class ReportSheets {

  private ReportSheets() {}

  /** 리포트의 표: 요약 → 변경 → 테스트 대상 → 화면 → 거래 → MCI → 테이블 → 함께 고칠 코드 → 경고. */
  public static List<Sheet> of(ImpactReport r) {
    List<Sheet> out = new ArrayList<>();
    out.add(summary(r));
    out.add(requests(r));
    out.add(tests(r));
    out.add(screens(r));
    out.add(transactions(r));
    out.add(mci(r));
    out.add(items("테이블 CRUD", "바뀌는 데이터와 그 변경을 거쳐 하는 일", r.impact().tables()));
    out.add(
        items(
            "함께 고칠 코드",
            "같은 전문 레이아웃·필드 이름을 코드에 박아 둔 곳(DEPENDS_ON change.together)",
            r.impact().code()));
    List<List<String>> w = new ArrayList<>();
    r.warnings().forEach(x -> w.add(List.of(x)));
    out.add(new Sheet("경고", "추적 불가·후보·비정형 — 사람이 확인할 것", List.of("경고"), w));
    return out;
  }

  private static Sheet summary(ImpactReport r) {
    List<List<String>> rows = new ArrayList<>();
    r.meta().forEach((k, v) -> rows.add(List.of(k, v)));
    rows.add(List.of("변경요청", r.requests().size() + "건 (추적 불가 " + r.unresolved().size() + ")"));
    rows.add(List.of("영향 화면", r.screens().size() + "개"));
    rows.add(List.of("영향 거래", r.transactions().size() + "개"));
    rows.add(
        List.of(
            "외부 연동(MCI)", r.transactions().stream().filter(t -> !t.mci().isEmpty()).count() + "개"));
    rows.add(List.of("테이블", r.impact().tables().size() + "개"));
    rows.add(List.of("함께 고칠 코드", r.impact().code().size() + "곳"));
    long high = r.tests().stream().filter(t -> t.level().equals("높음")).count();
    rows.add(List.of("테스트 대상", r.tests().size() + "건 (위험 높음 " + high + ")"));
    rows.add(List.of("경고", r.warnings().size() + "건"));
    return new Sheet("요약", "변경 영향도 리포트 — SYS-MRI", List.of("항목", "값"), rows);
  }

  private static Sheet requests(ImpactReport r) {
    List<List<String>> rows = new ArrayList<>();
    int n = 1;
    for (ChangeRequest c : r.requests()) {
      rows.add(
          List.of(
              String.valueOf(n++),
              c.kind().label(),
              c.spec(),
              c.resolved() ? "풀림" : "추적 불가",
              c.note(),
              String.join("\n", c.changes().stream().map(x -> x.label()).toList())));
    }
    return new Sheet(
        "변경", "입력한 변경요청과 그래프에서 찾은 변경 지점", List.of("번호", "종류", "변경", "상태", "설명", "변경 지점"), rows);
  }

  private static Sheet tests(ImpactReport r) {
    List<List<String>> rows = new ArrayList<>();
    int n = 1;
    for (ImpactReport.TestTarget t : r.tests()) {
      rows.add(
          List.of(
              String.valueOf(n++),
              t.id(),
              t.name(),
              t.crud(),
              t.level(),
              String.valueOf(t.risk()),
              String.join("\n", t.factors()),
              String.join("\n", t.scenarios()),
              t.existingTests().isEmpty() ? "(그래프에 없음)" : String.join("\n", t.existingTests())));
    }
    return new Sheet(
        "테스트 대상",
        "위험도 순. 점수 = 영향 화면 수×10(최대 30) + 데이터 변경 40 + 비정형 20 + MCI 10. 50↑ 높음·30↑ 중간",
        List.of("순위", "거래·화면", "이름", "CRUD", "위험도", "점수", "근거", "확인 시나리오", "기존 테스트"),
        rows);
  }

  private static Sheet screens(ImpactReport r) {
    List<List<String>> rows = new ArrayList<>();
    for (ImpactReport.Screen s : r.screens()) {
      ChangeImpact.Item i = s.item();
      rows.add(
          List.of(
              i.id(),
              i.name(),
              s.url(),
              i.crud(),
              crudBy(i),
              s.pattern().isEmpty() ? "(미분류)" : s.pattern() + " " + s.patternName(),
              s.match().isEmpty() ? "" : s.match() + " " + s.rate() + "%",
              s.irregular() ? "예" : "",
              String.join(", ", s.transactions()),
              confidence(i),
              i.location(),
              path(i)));
    }
    return new Sheet(
        "영향 화면",
        "이 변경을 거치는 화면과 그 화면이 하는 일",
        List.of(
            "화면", "이름", "URL", "CRUD", "CRUD 근거", "패턴", "일치", "비정형", "거래", "신뢰도", "위치", "근거 경로"),
        rows);
  }

  private static Sheet transactions(ImpactReport r) {
    List<List<String>> rows = new ArrayList<>();
    for (ImpactReport.Transaction t : r.transactions()) {
      ChangeImpact.Item i = t.item();
      rows.add(
          List.of(
              i.id(),
              i.name(),
              i.crud(),
              crudBy(i),
              t.mci(),
              String.join("\n", t.screens()),
              String.join(
                  ", ", t.tables().stream().map(x -> x.replaceFirst("^table:", "")).toList()),
              confidence(i),
              i.location(),
              path(i)));
    }
    return new Sheet(
        "영향 거래",
        "거래코드·MCI 인터페이스 ID 단위",
        List.of("거래코드", "받는 코드", "CRUD", "CRUD 근거", "MCI", "쓰는 화면", "테이블", "신뢰도", "위치", "근거 경로"),
        rows);
  }

  private static Sheet mci(ImpactReport r) {
    List<List<String>> rows = new ArrayList<>();
    for (ImpactReport.Transaction t : r.transactions()) {
      if (!t.mci().isEmpty()) {
        rows.add(
            List.of(t.item().id(), t.mci(), t.item().name(), t.item().crud(), t.item().location()));
      }
    }
    return new Sheet(
        "외부 연동(MCI)",
        "채널 ↔ 계정계 MCI 전문(프로토콜/레이아웃) — 상대 시스템과 일정 협의",
        List.of("인터페이스 ID", "프로토콜/레이아웃", "받는 코드", "CRUD", "위치"),
        rows);
  }

  private static Sheet items(String title, String note, List<ChangeImpact.Item> items) {
    List<List<String>> rows = new ArrayList<>();
    for (ChangeImpact.Item i : items) {
      rows.add(
          List.of(i.id(), i.name(), i.crud(), crudBy(i), confidence(i), i.location(), path(i)));
    }
    return new Sheet(
        title, note, List.of("id", "이름", "CRUD", "CRUD 근거", "신뢰도", "위치", "근거 경로"), rows);
  }

  /** CRUD 매트릭스 표: 화면 시트 + 거래 시트 + 컬럼 시트(행 × 테이블 × 컬럼). */
  public static List<Sheet> of(CrudMatrix m) {
    List<String> header = new ArrayList<>(List.of("id", "이름"));
    m.tables().forEach(t -> header.add(t.replaceFirst("^table:", "")));
    List<Sheet> out = new ArrayList<>();
    out.add(new Sheet("화면 CRUD", "화면 × 테이블 (? = 후보)", header, matrixRows(m.tables(), m.screens())));
    out.add(
        new Sheet(
            "거래 CRUD", "거래코드 × 테이블 (? = 후보)", header, matrixRows(m.tables(), m.transactions())));
    List<List<String>> cols = new ArrayList<>();
    for (List<CrudMatrix.Row> group : List.of(m.screens(), m.transactions())) {
      for (CrudMatrix.Row row : group) {
        for (Map.Entry<String, CrudMatrix.Cell> e :
            new java.util.TreeMap<>(row.cells()).entrySet()) {
          String table = e.getKey().replaceFirst("^table:", "");
          if (e.getValue().columns().isEmpty()) {
            cols.add(List.of(row.id(), table, "(모름)", e.getValue().crud()));
          }
          new java.util.TreeMap<>(e.getValue().columns())
              .forEach((c, crud) -> cols.add(List.of(row.id(), table, c, crud)));
        }
      }
    }
    out.add(
        new Sheet(
            "컬럼 CRUD", "행 × 테이블 × 컬럼 (* = 전체 컬럼)", List.of("화면·거래", "테이블", "컬럼", "CRUD"), cols));
    return out;
  }

  private static List<List<String>> matrixRows(List<String> tables, List<CrudMatrix.Row> rows) {
    List<List<String>> out = new ArrayList<>();
    for (CrudMatrix.Row r : rows) {
      List<String> line = new ArrayList<>(List.of(r.id(), r.name()));
      for (String t : tables) {
        CrudMatrix.Cell c = r.cells().get(t);
        line.add(c == null ? "" : c.crud() + (c.candidate() ? "?" : ""));
      }
      out.add(line);
    }
    return out;
  }

  /**
   * CRUD 글자마다 그 글자를 만든 SQL(D-086 {@code crudBy}, D-087): 글자 한 줄씩 {@code U: account.updateBalance}.
   * SQL 은 짧은 이름이라 원문은 MCP {@code get_source}·웹 검색으로 간다.
   */
  static String crudBy(ChangeImpact.Item i) {
    List<String> lines = new ArrayList<>();
    i.crudBy()
        .forEach(
            (letter, ids) ->
                lines.add(
                    letter
                        + ": "
                        + String.join(", ", ids.stream().map(ReportSheets::shortId).toList())));
    return String.join("\n", lines);
  }

  private static String confidence(ChangeImpact.Item i) {
    return i.confidence().label() + (i.candidate() ? " (후보)" : "");
  }

  /**
   * 근거 경로 한 줄: {@code accountList.jsp → AccountController#list → [AC0101]
   * AccountServiceImpl#getAccountList}.
   */
  static String path(ChangeImpact.Item i) {
    List<Hop> hops = i.evidence().hops();
    if (hops.isEmpty()) {
      return "(변경 지점 자체)";
    }
    StringBuilder sb = new StringBuilder(shortId(hops.get(0).from()));
    for (Hop h : hops) {
      sb.append(" → ");
      if (h.transactionCode() != null) {
        sb.append('[').append(h.transactionCode()).append("] ");
      }
      sb.append(shortId(h.to()));
    }
    return sb.toString();
  }

  static String shortId(String id) {
    int colon = id.indexOf(':');
    String body = colon >= 0 ? id.substring(colon + 1) : id;
    if (id.startsWith("java:") || id.startsWith("python:")) {
      int hash = body.indexOf('#');
      String type = hash >= 0 ? body.substring(0, hash) : body;
      String simple = type.substring(type.lastIndexOf('.') + 1);
      return hash >= 0 ? simple + body.substring(hash) : simple;
    }
    if (id.startsWith("table:") || id.startsWith("sql:")) {
      return body;
    }
    return body.substring(body.lastIndexOf('/') + 1);
  }
}
