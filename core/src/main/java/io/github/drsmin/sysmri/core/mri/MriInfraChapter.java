package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;
import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.infra.Infra;
import io.github.drsmin.sysmri.core.infra.InfraFact;
import io.github.drsmin.sysmri.core.infra.InfraFinding;
import io.github.drsmin.sysmri.core.infra.InfraMaps;
import io.github.drsmin.sysmri.core.infra.InfraRule;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Cards;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** 결과서 "인프라·설정" 장과 종합 소견 한 줄(D-122). 인프라 사실이 하나라도 있을 때만 싣는다. */
final class MriInfraChapter {

  static final String TITLE = "인프라·설정";

  static final String FINDING = "infra";

  private static final Set<String> SETTINGS =
      Set.of(InfraFact.K_SERVER, InfraFact.K_TIMEOUT, InfraFact.K_CONFIG, InfraFact.K_HTTP);

  private MriInfraChapter() {}

  /** 결과서에 실을 분석 결과(사실이 없으면 null). */
  static Infra of(MriInput in) {
    Infra i =
        Infra.of(in.graph(), io.github.drsmin.sysmri.core.infra.InfraConfig.of(in.criteria()));
    return i.empty() ? null : i;
  }

  static Finding finding(Infra i, MriCriteria k) {
    if (i == null || i.findings().isEmpty()) {
      return null;
    }
    long high = i.byLevel().getOrDefault("높음", 0L);
    Map<String, String> v = new LinkedHashMap<>();
    v.put("containers", String.valueOf(i.of(Infra.CONTAINERS).size()));
    v.put("pools", String.valueOf(i.of(InfraFact.K_POOL).size()));
    v.put("count", String.valueOf(i.findings().size()));
    v.put("high", String.valueOf(high));
    v.put("rules", topRules(i, 3));
    return k.finding(FINDING, high > 0 ? "high" : null, v);
  }

  static String topRules(Infra i, int max) {
    Map<InfraRule, Long> n = i.byRule();
    String out =
        n.entrySet().stream()
            .sorted(
                Map.Entry.<InfraRule, Long>comparingByValue()
                    .reversed()
                    .thenComparing(Map.Entry.comparingByKey()))
            .limit(max)
            .map(e -> e.getKey().title() + " " + e.getValue())
            .collect(Collectors.joining(", "));
    return n.size() > max ? f("{0} 외 {1}종", out, n.size() - max) : out;
  }

  static Chapter chapter(Infra i, int limit, MriCriteria k, int top) {
    if (i == null) {
      return null;
    }
    List<Block> blocks = new ArrayList<>();
    Map<String, String> vars = new LinkedHashMap<>();
    vars.put("containers", String.valueOf(i.of(Infra.CONTAINERS).size()));
    vars.put("pools", String.valueOf(i.of(InfraFact.K_POOL).size()));
    vars.put("settings", String.valueOf(i.of(SETTINGS).size()));
    vars.put("count", String.valueOf(i.findings().size()));
    MriChapters.text(blocks, k.text("infra.intro", vars));
    MriChapters.text(blocks, k.text("infra.certainty"));
    blocks.add(cards(i));
    table(
        blocks,
        "컨테이너",
        "Dockerfile·compose·K8s 컨테이너. 사용자 = Dockerfile USER·K8s runAsUser.",
        InfraMaps.CONTAINER_HEADER,
        InfraMaps.containerRows(i),
        limit);
    table(
        blocks,
        "커넥션 풀",
        "대기 (기본) = 설정 없음(구현 기본값). 검증 = query·borrow·idle.",
        InfraMaps.POOL_HEADER,
        InfraMaps.poolRows(i),
        limit);
    table(
        blocks,
        "서버·시간 제한",
        "WAS·내장 서버, 시간 제한 키, 운영 위험 설정, 시간 제한 없이 만든 HTTP 클라이언트.",
        InfraMaps.SETTING_HEADER,
        InfraMaps.settingRows(i),
        limit);
    if (i.findings().isEmpty()) {
      MriChapters.text(blocks, k.text("infra.none"));
    } else {
      blocks.add(new Heading("규칙별 소견"));
      blocks.add(
          MriChapters.table(
              "인프라 규칙별 소견",
              "중요도는 결과서 기준 파일 infra.<규칙>.level(.<갈래>) 로 바꾼다.",
              List.of("규칙", "중요도", "건수", "확인 수준", "왜 문제인가", "권고"),
              ruleRows(i),
              Integer.MAX_VALUE,
              2));
      blocks.add(new Heading("인프라·설정 소견"));
      String note = "근거는 원문 값(비밀값은 가림). 대상 = 종류와 이름.";
      List<List<String>> rows = InfraMaps.findingRows(i);
      if (top > 0) {
        blocks.addAll(MriChapters.brief("인프라·설정 소견", note, InfraMaps.FINDING_HEADER, rows, top, 0));
      } else {
        blocks.add(MriChapters.table("인프라·설정 소견", note, InfraMaps.FINDING_HEADER, rows, limit, 0));
      }
    }
    MriChapters.text(blocks, k.text("infra.limits"));
    return new Chapter(TITLE, blocks);
  }

  private static void table(
      List<Block> blocks,
      String title,
      String note,
      List<String> header,
      List<List<String>> rows,
      int limit) {
    if (rows.isEmpty()) {
      return;
    }
    blocks.add(new Heading(title));
    blocks.add(MriChapters.table(title, note, header, rows, limit, -1));
  }

  private static Cards cards(Infra i) {
    Map<String, Long> lv = i.byLevel();
    Map<Certainty, Long> cs = i.byCertainty();
    return new Cards(
        List.of(
            new Metric(
                "컨테이너", f("{0}개", i.of(Infra.CONTAINERS).size()), "Dockerfile·compose·K8s", "base"),
            new Metric("커넥션 풀", f("{0}개", i.of(InfraFact.K_POOL).size()), "풀 설정", "base"),
            new Metric(
                "소견",
                f("{0}건", i.findings().size()),
                f("높음 {0}건", lv.get("높음")),
                lv.get("높음") > 0 ? "high" : "base"),
            new Metric(
                Certainty.STATEMENT.label(),
                f("{0}건", cs.get(Certainty.STATEMENT)),
                "원문 값",
                "base"),
            new Metric(
                Certainty.INFERRED.label(),
                f("{0}건", cs.get(Certainty.INFERRED)),
                "대조 필요",
                "base")));
  }

  private static List<List<String>> ruleRows(Infra i) {
    Map<String, List<InfraFinding>> g = new LinkedHashMap<>();
    i.findings()
        .forEach(
            f -> g.computeIfAbsent(f.rule().id() + "|" + f.level(), x -> new ArrayList<>()).add(f));
    List<List<String>> rows = new ArrayList<>();
    g.values().stream()
        .sorted(
            (a, c) -> {
              int r = Integer.compare(Infra.rank(a.get(0).level()), Infra.rank(c.get(0).level()));
              return r != 0 ? r : Integer.compare(c.size(), a.size());
            })
        .forEach(
            fs -> {
              InfraRule r = fs.get(0).rule();
              Map<Certainty, Long> by = new TreeMap<>();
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
                      r.advice()));
            });
    return rows;
  }
}
