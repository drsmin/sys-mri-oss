package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;
import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Cards;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.security.Sast;
import io.github.drsmin.sysmri.core.security.SastFinding;
import io.github.drsmin.sysmri.core.security.SastRule;
import io.github.drsmin.sysmri.core.security.SastTool;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 결과서 "코드 보안 점검" 장과 종합 소견 한 줄(D-119). 점검한 그래프이거나 매퍼 ${} 소견이 있을 때만 싣는다. */
final class MriSastChapter {

  /** 장 제목. */
  static final String TITLE = "코드 보안 점검";

  /** 종합 소견 규칙 이름. */
  static final String FINDING = "sast";

  private MriSastChapter() {}

  /** 결과서에 실을 점검 결과. 점검 노드도 소견도 없으면 null. */
  static Sast of(MriInput in) {
    Sast s = Sast.of(in.graph(), in.criteria().sast());
    return s.scannedAny() || !s.findings().isEmpty() ? s : null;
  }

  /** 종합 소견. 점검 결과·소견이 없거나 기준에서 껐으면 null. */
  static Finding finding(Sast s, MriCriteria k) {
    if (s == null || s.findings().isEmpty()) {
      return null;
    }
    long high = s.byLevel().getOrDefault("높음", 0L);
    Map<String, String> v = new LinkedHashMap<>();
    v.put("count", String.valueOf(s.findings().size()));
    v.put("files", String.valueOf(s.filesWithFindings()));
    v.put("high", String.valueOf(high));
    v.put("certainty", certainty(s));
    v.put("rules", topRules(s, 3));
    return k.finding(FINDING, high > 0 ? "high" : null, v);
  }

  static String certainty(Sast s) {
    return s.byCertainty().entrySet().stream()
        .filter(e -> e.getValue() > 0)
        .map(e -> t(e.getKey().label()) + " " + e.getValue())
        .collect(Collectors.joining("·"));
  }

  static String topRules(Sast s, int max) {
    Map<SastRule, Long> n = s.byRule();
    String out =
        n.entrySet().stream()
            .sorted(
                Map.Entry.<SastRule, Long>comparingByValue()
                    .reversed()
                    .thenComparing(Map.Entry.comparingByKey()))
            .limit(max)
            .map(e -> e.getKey().title() + " " + e.getValue())
            .collect(Collectors.joining(", "));
    return n.size() > max ? f("{0} 외 {1}종", out, n.size() - max) : out;
  }

  /** 장. 점검 결과가 없으면 null. */
  static Chapter chapter(Sast s, int limit, MriCriteria k, int top) {
    if (s == null) {
      return null;
    }
    List<Block> b = new ArrayList<>();
    String langs =
        s.scanned().entrySet().stream()
            .map(e -> e.getKey() + " " + e.getValue())
            .collect(Collectors.joining("·"));
    if (s.scannedAny()) {
      MriChapters.text(
          b,
          k.text(
              "sast.intro",
              Map.of(
                  "files", String.valueOf(s.files()),
                  "languages", langs,
                  "count", String.valueOf(s.findings().size()))));
    } else {
      MriChapters.text(b, k.text("sast.old"));
    }
    MriChapters.text(b, k.text("sast.certainty"));
    b.add(cards(s));
    if (s.hasTools()) {
      tools(b, s, k);
    }
    if (s.findings().isEmpty()) {
      MriChapters.text(b, k.text("sast.none"));
    } else {
      b.add(new Heading("규칙별 소견"));
      b.add(
          MriChapters.table(
              "보안 규칙별 소견",
              "중요도는 결과서 기준 파일 sast.<규칙>.level 로 바꾼다. 갈래 input = 요청 값이 이어짐.",
              List.of("규칙", "CWE", "중요도", "건수", "확인 수준", "왜 문제인가", "권고"),
              ruleRows(s),
              Integer.MAX_VALUE,
              2));
      b.add(new Heading("소견이 많은 파일"));
      b.add(
          MriChapters.table(
              "보안 소견이 많은 파일",
              "",
              List.of("파일", "소견", "높음", "규칙"),
              fileRows(s),
              Math.min(limit, 20),
              -1));
      b.add(new Heading("코드 보안 소견"));
      String who = f("{0}·거래", t(k.voice().term("screen")));
      List<String> header =
          s.hasTools()
              ? List.of("중요도", "확인 수준", "규칙", "위치", "근거", "입력·조합", "담은 곳", who, "도구")
              : List.of("중요도", "확인 수준", "규칙", "위치", "근거", "입력·조합", "담은 곳", who);
      String note = "근거는 원문 한 줄(주석 제거, 비밀값은 앞 두 글자만). 담은 곳은 그 줄을 담은 메서드·함수·화면·SQL 문장이다.";
      List<List<String>> rows = findingRows(s);
      if (top > 0) {
        b.addAll(MriChapters.brief("코드 보안 소견", note, header, rows, top, 0));
      } else {
        b.add(MriChapters.table("코드 보안 소견", note, header, rows, limit, 0));
      }
    }
    MriChapters.text(b, k.text("sast.limits"));
    return new Chapter(TITLE, b);
  }

  /** 외부 도구 결과(D-144): 도구별 결과·겹침·도구만 표와 안내 한 줄. */
  private static void tools(List<Block> b, Sast s, MriCriteria k) {
    b.add(new Heading("외부 도구 결과"));
    long overlap = s.findings().stream().filter(SastFinding::overlapped).count();
    long only = s.findings().stream().filter(SastFinding::externalOnly).count();
    MriChapters.text(
        b,
        k.text(
            "sast.tools",
            Map.of(
                "tools",
                s.tools().stream().map(SastTool::name).collect(Collectors.joining("·")),
                "overlap",
                String.valueOf(overlap),
                "only",
                String.valueOf(only))));
    List<List<String>> rows = new ArrayList<>();
    for (SastTool t : s.tools()) {
      rows.add(
          List.of(
              t.name() + (t.version().isEmpty() ? "" : " " + t.version()),
              t.source(),
              String.valueOf(t.total()),
              String.valueOf(t.kept()),
              String.valueOf(t.overlap()),
              String.valueOf(t.only()),
              t.skipped() + " · " + t.suppressed(),
              String.valueOf(t.unplaced())));
    }
    b.add(
        MriChapters.table(
            "외부 도구 결과",
            f(
                "겹침 = sys-mri 규칙과 같은 파일·같은 규칙·줄 차이 {0} 안(또는 같은 메서드에 같은 규칙 소견이 하나)이라 한 소견으로 묶은 것. 도구만 = 그 도구 혼자 낸 것. 보안 아님·억제는 싣지 않았다.",
                Sast.NEAR_LINES),
            List.of("도구", "파일", "결과", "보안 소견", "sys-mri 와 겹침", "도구만", "보안 아님 · 억제", "경로 못 찾음"),
            rows,
            Integer.MAX_VALUE,
            -1));
  }

  private static Cards cards(Sast s) {
    Map<String, Long> lv = s.byLevel();
    Map<Certainty, Long> cs = s.byCertainty();
    return new Cards(
        List.of(
            new Metric(
                "보안 소견",
                f("{0}건", s.findings().size()),
                f("파일 {0}개", s.filesWithFindings()),
                "base"),
            new Metric("높음", f("{0}건", lv.get("높음")), "먼저 고칠 것", lv.get("높음") > 0 ? "high" : "low"),
            new Metric("중간", f("{0}건", lv.get("중간")), "현대화 때 함께", lv.get("중간") > 0 ? "mid" : "low"),
            new Metric(
                Certainty.STATEMENT.label(),
                f("{0}건", cs.get(Certainty.STATEMENT)),
                "원문에 있음",
                "base"),
            new Metric(
                Certainty.INFERRED.label(),
                f("{0}건", cs.get(Certainty.INFERRED)),
                "확인 필요",
                "base")));
  }

  private static List<List<String>> ruleRows(Sast s) {
    Map<String, List<SastFinding>> g = new LinkedHashMap<>();
    s.findings()
        .forEach(
            f -> g.computeIfAbsent(f.rule().id() + "|" + f.level(), x -> new ArrayList<>()).add(f));
    List<List<String>> rows = new ArrayList<>();
    g.values().stream()
        .sorted(
            (a, c) -> {
              int r = Integer.compare(Sast.rank(a.get(0).level()), Sast.rank(c.get(0).level()));
              return r != 0 ? r : Integer.compare(c.size(), a.size());
            })
        .forEach(
            fs -> {
              SastRule r = fs.get(0).rule();
              Map<Certainty, Long> by = new LinkedHashMap<>();
              fs.forEach(f -> by.merge(f.certainty(), 1L, Long::sum));
              String c =
                  by.entrySet().stream()
                      .sorted(Map.Entry.comparingByKey())
                      .map(e -> t(e.getKey().label()) + " " + e.getValue())
                      .collect(Collectors.joining("·"));
              rows.add(
                  List.of(
                      r.title(),
                      r.cwe(),
                      fs.get(0).level(),
                      String.valueOf(fs.size()),
                      c,
                      r.why(),
                      r.advice()));
            });
    return rows;
  }

  private static List<List<String>> fileRows(Sast s) {
    Map<String, List<SastFinding>> g = new LinkedHashMap<>();
    s.findings().forEach(f -> g.computeIfAbsent(f.path(), x -> new ArrayList<>()).add(f));
    return g.entrySet().stream()
        .sorted(
            (a, c) -> {
              int r = Long.compare(high(c.getValue()), high(a.getValue()));
              r = r != 0 ? r : Integer.compare(c.getValue().size(), a.getValue().size());
              return r != 0 ? r : a.getKey().compareTo(c.getKey());
            })
        .map(
            e ->
                List.of(
                    e.getKey(),
                    String.valueOf(e.getValue().size()),
                    String.valueOf(high(e.getValue())),
                    e.getValue().stream()
                        .map(f -> f.rule().title())
                        .distinct()
                        .collect(Collectors.joining(", "))))
        .toList();
  }

  private static long high(List<SastFinding> fs) {
    return fs.stream().filter(f -> "높음".equals(f.level())).count();
  }

  private static List<List<String>> findingRows(Sast s) {
    List<List<String>> rows = new ArrayList<>();
    for (SastFinding f : s.findings()) {
      List<String> r =
          new ArrayList<>(
              List.of(
                  f.level(),
                  f.certainty().label(),
                  f.rule().title() + (f.variant().isEmpty() ? "" : "(" + f.variant() + ")"),
                  f.location(),
                  f.evidence(),
                  f.note(),
                  f.owner(),
                  MriSqlChapter.entries(f.entries())));
      if (s.hasTools()) {
        r.add(
            String.join(" + ", f.tools())
                + (f.toolRules().isEmpty() ? "" : " (" + String.join(", ", f.toolRules()) + ")"));
      }
      rows.add(r);
    }
    return rows;
  }
}
