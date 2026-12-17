package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;

import io.github.drsmin.sysmri.core.contrib.Contrib;
import io.github.drsmin.sysmri.core.contrib.ContribConfig;
import io.github.drsmin.sysmri.core.contrib.ContribMaps;
import io.github.drsmin.sysmri.core.contrib.ContribRule;
import io.github.drsmin.sysmri.core.difficulty.ModuleScore;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Cards;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.text.EnglishTexts;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 결과서 "담당자·지식 분포" 장과 종합 소견 한 줄(D-127). 형상 이력이 붙었을 때만 싣는다. 업무 묶음은 결과서의 묶음(D-100·업무명 D-101)을 그대로 쓴다 —
 * CLI {@code contrib}·MCP·웹도 이 입구로 같은 값을 받는다.
 */
public final class MriContrib {

  static final String TITLE = "담당자·지식 분포";

  static final String FINDING = "contrib";

  private static final int HOT_ROWS = 15;

  private MriContrib() {}

  /** 결과서 입력 그대로 계산(이력이 없으면 빈 결과). */
  public static Contrib of(MriInput in) {
    MriGroups groups = MriGroups.of(in);
    return Contrib.of(
        in.graph(),
        in.contrib().history(),
        in.contrib().config(ContribConfig.of(in.criteria())),
        in.contrib().authors(),
        new Contrib.Scope(
            groups::of,
            in.difficulty().modules().stream().map(ModuleScore::module).toList(),
            in.contrib().period()));
  }

  /** 결과서에 실을 것(이력이 없으면 null). */
  static Contrib ofReport(MriInput in) {
    if (in.contrib().empty() && in.contrib().history().notes().isEmpty()) {
      return null; // 이력을 붙이지 않았다
    }
    Contrib c = of(in);
    return c.empty() && c.notes().isEmpty() ? null : c;
  }

  static Finding finding(Contrib c, MriCriteria k) {
    if (c == null || c.findings().isEmpty()) {
      return null;
    }
    long high = c.byLevel().getOrDefault("높음", 0L);
    Map<String, String> v = new LinkedHashMap<>();
    v.put("people", String.valueOf(c.summary().people()));
    v.put("active", String.valueOf(c.summary().active()));
    v.put("bus", String.valueOf(c.summary().busFactor()));
    v.put("count", String.valueOf(c.findings().size()));
    v.put("high", String.valueOf(high));
    v.put("rules", Tr.both(() -> topRules(c, 3)));
    return k.finding(FINDING, high > 0 ? "high" : null, v);
  }

  static String topRules(Contrib c, int max) {
    Map<ContribRule, Long> n = c.byRule();
    String out =
        n.entrySet().stream()
            .sorted(
                Map.Entry.<ContribRule, Long>comparingByValue()
                    .reversed()
                    .thenComparing(Map.Entry.comparingByKey()))
            .limit(max)
            .map(e -> title("contrib", e.getKey().id(), e.getKey().title()) + " " + e.getValue())
            .collect(Collectors.joining(", "));
    return n.size() > max ? f("{0} 외 {1}종", out, n.size() - max) : out;
  }

  static Chapter chapter(Contrib c, int limit, MriCriteria k, int top) {
    if (c == null) {
      return null;
    }
    List<Block> blocks = new ArrayList<>();
    if (c.empty()) { // 모으려 했지만 못 모았다(git 없음·거부 등, D-141) — 까닭을 남겨 빠진 줄 모르지 않게
      MriChapters.text(blocks, "형상(git) 이력을 모으지 못해 이 장을 채우지 못했다.");
      c.notes().forEach(n -> MriChapters.text(blocks, "※ " + n));
      return new Chapter(TITLE, blocks);
    }
    Contrib.Summary s = c.summary();
    Map<String, String> vars = new LinkedHashMap<>();
    vars.put("commits", String.valueOf(s.commits()));
    vars.put("people", String.valueOf(s.people()));
    vars.put("active", String.valueOf(s.active()));
    vars.put("files", String.valueOf(s.files()));
    vars.put("lines", String.valueOf(s.lines()));
    vars.put("from", s.from());
    vars.put("to", s.to());
    vars.put("count", String.valueOf(c.findings().size()));
    MriChapters.text(blocks, k.text("contrib.intro", vars));
    MriChapters.text(blocks, k.text("contrib.limits"));
    MriChapters.text(blocks, k.text("contrib.certainty"));
    c.notes().forEach(n -> MriChapters.text(blocks, "※ " + n));
    blocks.add(cards(c));
    table(
        blocks,
        "업무 묶음별 담당",
        "지금 줄 = 지금 코드 중 그 묶음 거래가 닿는 파일의 줄(여러 묶음이 함께 쓰는 공통 파일 제외). 버스 팩터 = 그 줄 절반을 덮는 최소 인원.",
        ContribMaps.UNIT_HEADER,
        ContribMaps.unitRows(c.groups()),
        limit);
    table(
        blocks,
        "모듈별 담당",
        "모듈 뿌리 폴더 아래 지금 줄.",
        ContribMaps.UNIT_HEADER,
        ContribMaps.unitRows(c.modules()),
        limit);
    table(
        blocks,
        "사람별 지식 분포",
        "순위표가 아니다 — 누가 어느 업무를 아는지 보려는 표. 줄·커밋 수는 실력·성과가 아니다.",
        ContribMaps.PEOPLE_HEADER,
        ContribMaps.peopleRows(c),
        limit);
    review(blocks, c, limit);
    table(
        blocks,
        "자주 바뀐 파일",
        "최근 커밋 많은 순. 최대 복잡도 = 파일 안 메서드의 순환 복잡도 최댓값(코드 품질 장과 같은 값).",
        ContribMaps.HOT_HEADER,
        ContribMaps.hotRows(c).stream().limit(HOT_ROWS).toList(),
        limit);
    table(
        blocks,
        "기여로 세지 않은 커밋",
        "대량·포맷·이관 커밋. 이 커밋에 남은 줄은 주인 모름으로 셌다.",
        ContribMaps.EXCLUDED_HEADER,
        ContribMaps.excludedRows(c),
        limit);
    findings(blocks, c, k, limit, top);
    return new Chapter(TITLE, blocks);
  }

  /** 사람별 기여 요약(D-138)과 AI 도우미 기여(D-154). */
  private static void review(List<Block> blocks, Contrib c, int limit) {
    if (!c.review().people().isEmpty()) {
      // 본문은 간추린 9열, xlsx·md 는 바로 뒤 전체 18열(같은 제목이면 본문 표를 대신한다)
      table(
          blocks,
          "사람별 기여 요약",
          ContribMaps.reviewNote(c) + " 본문은 간추린 열 — 전체 열(지운 줄·기간 첫/마지막 커밋·주 모듈·손댄 거래 등)은 xlsx.",
          ContribMaps.REVIEW_BRIEF_HEADER,
          ContribMaps.reviewBriefRows(c),
          limit);
      blocks.add(
          MriChapters.sheetOnly(
              "사람별 기여 요약",
              ContribMaps.reviewNote(c),
              ContribMaps.REVIEW_HEADER,
              ContribMaps.reviewRows(c)));
    }
    table(
        blocks,
        "AI 도우미 기여",
        ContribMaps.AI_NOTE,
        ContribMaps.AI_HEADER,
        ContribMaps.aiRows(c),
        limit);
  }

  private static void findings(List<Block> blocks, Contrib c, MriCriteria k, int limit, int top) {
    if (c.findings().isEmpty()) {
      MriChapters.text(blocks, k.text("contrib.none"));
      return;
    }
    blocks.add(new Heading("담당 소견"));
    List<List<String>> rules = new ArrayList<>();
    Map<ContribRule, Long> by = c.byRule();
    for (ContribRule r : ContribRule.values()) {
      if (by.containsKey(r)) {
        rules.add(
            List.of(
                r.title(), String.valueOf(by.get(r)), r.certainty().label(), r.why(), r.advice()));
      }
    }
    blocks.add(
        MriChapters.table(
            "담당 규칙별 소견",
            "중요도는 결과서 기준 파일 contrib.<규칙>.level(.<갈래>) 로 바꾼다.",
            List.of("규칙", "건수", "확인 수준", "왜 문제인가", "권고"),
            rules,
            Integer.MAX_VALUE,
            1));
    String note = "대상 = 시스템·업무 묶음·모듈·파일.";
    List<List<String>> rows = ContribMaps.findingRows(c);
    if (top > 0) {
      blocks.addAll(MriChapters.brief("담당 소견", note, ContribMaps.FINDING_HEADER, rows, top, 0));
    } else {
      blocks.add(MriChapters.table("담당 소견", note, ContribMaps.FINDING_HEADER, rows, limit, 0));
    }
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

  private static Cards cards(Contrib c) {
    Contrib.Summary s = c.summary();
    long single =
        c.findings().stream().filter(f -> f.rule() == ContribRule.KNOWLEDGE_SINGLE).count();
    long gone = c.findings().stream().filter(f -> f.rule() == ContribRule.KNOWLEDGE_GONE).count();
    List<Metric> ms = new ArrayList<>();
    ms.add(
        new Metric(
            "버스 팩터",
            String.valueOf(s.busFactor()),
            "지금 줄 절반을 덮는 최소 인원",
            s.busFactor() <= 1 ? "high" : "base"));
    ms.add(new Metric("사람", s.active() + "/" + s.people(), "최근 활동 / 전체", "base"));
    ms.add(
        new Metric(
            "활동 중인 사람의 줄",
            Math.round(s.activeShare() * 100) + "%",
            "주인 아는 줄 " + s.knownLines() + " 중",
            s.activeShare() < 0.5 ? "high" : "base"));
    ms.add(
        new Metric(
            "쏠림·떠남",
            single + "·" + gone,
            "한 사람만 아는 · 떠난 사람의 묶음",
            single + gone > 0 ? "high" : "base"));
    ms.add(new Metric("커밋", String.valueOf(s.counted()), "뺀 대량 커밋 " + s.bulk(), "base"));
    return new Cards(ms);
  }

  /** 규칙 제목(영어 판이면 rules-en 의 제목). */
  private static String title(String area, String id, String ko) {
    return Tr.pair(ko, EnglishTexts.get(area + "." + id + ".title").orElse(null));
  }
}
