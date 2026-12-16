package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;
import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Cards;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.privacy.PiiKind;
import io.github.drsmin.sysmri.core.privacy.Privacy;
import io.github.drsmin.sysmri.core.privacy.PrivacyMaps;
import io.github.drsmin.sysmri.core.privacy.PrivacyRule;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 결과서 "개인정보 흐름" 장과 종합 소견 한 줄(D-120). 원문 사실을 주운 그래프이거나 개인정보 컬럼·소견이 있을 때만 싣는다. */
final class MriPrivacyChapter {

  static final String TITLE = "개인정보 흐름";

  static final String FINDING = "privacy";

  private MriPrivacyChapter() {}

  /** 결과서에 실을 점검 결과(없으면 null). */
  static Privacy of(MriInput in) {
    Privacy p = Privacy.of(in.graph(), in.criteria().privacy());
    return p.scannedAny() || !p.empty() ? p : null;
  }

  static Finding finding(Privacy p, MriCriteria k) {
    if (p == null || p.findings().isEmpty()) {
      return null;
    }
    long high = p.byLevel().getOrDefault("높음", 0L);
    Map<String, String> v = new LinkedHashMap<>();
    v.put("columns", String.valueOf(p.columns().size()));
    v.put("kinds", PrivacyMaps.kinds(p.columnsByKind(), 4));
    v.put("count", String.valueOf(p.findings().size()));
    v.put("high", String.valueOf(high));
    v.put("entries", String.valueOf(p.exposures().size()));
    v.put("rules", topRules(p, 3));
    return k.finding(FINDING, high > 0 ? "high" : null, v);
  }

  static String topRules(Privacy p, int max) {
    Map<PrivacyRule, Long> n = p.byRule();
    String out =
        n.entrySet().stream()
            .sorted(
                Map.Entry.<PrivacyRule, Long>comparingByValue()
                    .reversed()
                    .thenComparing(Map.Entry.comparingByKey()))
            .limit(max)
            .map(e -> e.getKey().title() + " " + e.getValue())
            .collect(Collectors.joining(", "));
    return n.size() > max ? f("{0} 외 {1}종", out, n.size() - max) : out;
  }

  static Chapter chapter(Privacy p, int limit, MriCriteria k, int top) {
    if (p == null) {
      return null;
    }
    List<Block> b = new ArrayList<>();
    Map<String, String> vars = new LinkedHashMap<>();
    vars.put("columns", String.valueOf(p.columns().size()));
    vars.put("kinds", PrivacyMaps.kinds(p.columnsByKind(), 11));
    vars.put("count", String.valueOf(p.findings().size()));
    vars.put("entries", String.valueOf(p.exposures().size()));
    vars.put("files", String.valueOf(p.files()));
    MriChapters.text(b, k.text("privacy.intro", vars));
    if (!p.scannedAny()) {
      MriChapters.text(b, k.text("privacy.old"));
    }
    MriChapters.text(b, k.text("privacy.certainty"));
    b.add(cards(p));
    if (!p.columns().isEmpty()) {
      b.add(new Heading("개인정보 지도"));
      b.add(
          MriChapters.table(
              "개인정보 컬럼과 흐름",
              "근거 = 이름 사전·DDL 주석·기준 파일. 저장 보호 = 쓰는 SQL·호출 경로의 암호화 흔적. 표시제한 = 조회 SQL·호출 경로의 마스킹.",
              List.of("테이블.컬럼", "종류", "분류", "근거", "타입", "저장 보호", "조회", "쓰기", "표시제한", "읽는 곳"),
              PrivacyMaps.columnRows(p, 3),
              limit,
              -1));
    }
    if (!p.exposures().isEmpty()) {
      String who = f("{0}·API·거래", t(k.voice().term("screen")));
      b.add(new Heading(f("개인정보를 읽는 {0}", who)));
      b.add(
          MriChapters.table(
              f("개인정보를 읽는 {0}", who),
              "SQL 로 읽은 개인정보 컬럼과 화면 출력 필드. '마스킹 없음' 은 길 위에 표시제한이 보이지 않는 것이 하나라도 있다는 뜻이다.",
              List.of(who, "종류", "컬럼·필드", "마스킹 없음"),
              PrivacyMaps.exposureRows(p),
              limit,
              -1));
    }
    if (p.findings().isEmpty()) {
      MriChapters.text(b, k.text("privacy.none"));
    } else {
      b.add(new Heading("규칙별 소견"));
      b.add(
          MriChapters.table(
              "개인정보 규칙별 소견",
              "중요도는 결과서 기준 파일 privacy.<규칙>.level(.<종류>·.<분류>) 로 바꾼다. 관련 기준은 점검 단서다.",
              List.of("규칙", "중요도", "건수", "확인 수준", "왜 문제인가", "권고", "관련 기준"),
              ruleRows(p),
              Integer.MAX_VALUE,
              2));
      b.add(new Heading("개인정보 흐름 소견"));
      String who = f("{0}·거래", t(k.voice().term("screen")));
      List<String> header = List.of("중요도", "확인 수준", "규칙", "종류", "위치", "근거", "덧붙임", "담은 곳", who);
      List<List<String>> rows = PrivacyMaps.findingRows(p, 3);
      String note = "근거는 원문 한 줄·SQL 조각. 담은 곳은 그 줄을 담은 메서드·화면·SQL 문장이다.";
      if (top > 0) {
        b.addAll(MriChapters.brief("개인정보 흐름 소견", note, header, rows, top, 0));
      } else {
        b.add(MriChapters.table("개인정보 흐름 소견", note, header, rows, limit, 0));
      }
    }
    if (!p.logs().isEmpty()) {
      MriChapters.text(b, k.text("privacy.logs", Map.of("count", String.valueOf(p.logs().size()))));
    }
    MriChapters.text(b, k.text("privacy.limits"));
    return new Chapter(TITLE, b);
  }

  private static Cards cards(Privacy p) {
    Map<String, Long> lv = p.byLevel();
    Map<Certainty, Long> cs = p.byCertainty();
    long bare = p.exposures().stream().filter(Privacy.Exposure::unmasked).count();
    long unique =
        p.columns().stream().filter(c -> c.kind().category() == PiiKind.Category.UNIQUE).count();
    return new Cards(
        List.of(
            new Metric(
                "개인정보 컬럼",
                f("{0}개", p.columns().size()),
                f("고유식별 {0}개", unique),
                unique > 0 ? "mid" : "base"),
            new Metric(
                "읽는 곳",
                f("{0}곳", p.exposures().size()),
                f("마스킹 없음 {0}곳", bare),
                bare > 0 ? "mid" : "low"),
            new Metric(
                "소견",
                f("{0}건", p.findings().size()),
                f("높음 {0}건", lv.get("높음")),
                lv.get("높음") > 0 ? "high" : "base"),
            new Metric(
                Certainty.STATEMENT.label(),
                f("{0}건", cs.get(Certainty.STATEMENT)),
                "원문에 있음",
                "base"),
            new Metric(
                Certainty.INFERRED.label(),
                f("{0}건", cs.get(Certainty.INFERRED)),
                "대조 필요",
                "base")));
  }

  private static List<List<String>> ruleRows(Privacy p) {
    Map<String, List<io.github.drsmin.sysmri.core.privacy.PrivacyFinding>> g =
        new LinkedHashMap<>();
    p.findings()
        .forEach(
            f -> g.computeIfAbsent(f.rule().id() + "|" + f.level(), x -> new ArrayList<>()).add(f));
    List<List<String>> rows = new ArrayList<>();
    g.values().stream()
        .sorted(
            (a, c) -> {
              int r =
                  Integer.compare(Privacy.rank(a.get(0).level()), Privacy.rank(c.get(0).level()));
              return r != 0 ? r : Integer.compare(c.size(), a.size());
            })
        .forEach(
            fs -> {
              PrivacyRule r = fs.get(0).rule();
              Map<Certainty, Long> by = new java.util.TreeMap<>();
              fs.forEach(f -> by.merge(f.certainty(), 1L, Long::sum));
              rows.add(
                  List.of(
                      r.title(),
                      fs.get(0).level(),
                      String.valueOf(fs.size()),
                      by.entrySet().stream()
                          .map(e -> t(e.getKey().label()) + " " + e.getValue())
                          .collect(Collectors.joining("·")),
                      r.why(),
                      r.advice(),
                      r.law()));
            });
    return rows;
  }
}
