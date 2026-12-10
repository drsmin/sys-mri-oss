package io.github.drsmin.sysmri.core.bench;

import java.util.List;
import java.util.Locale;

/** {@link Scorecard} → 사람이 읽는 Markdown. */
final class ScorecardMarkdown {

  private ScorecardMarkdown() {}

  static String render(Scorecard card) {
    StringBuilder out = new StringBuilder();
    var report = card.report();
    Scorecard.Row total = card.scoredEdges();
    out.append("# 벤치마크 채점\n\n");
    out.append(
        String.format(
            Locale.ROOT,
            "파일 %d개 중 %d개 분석 · 해석 실패 %d · 버린 엣지 %d · 노드 %d · 엣지 %d%n%n",
            report.filesSeen(),
            report.filesAnalyzed(),
            report.failures().size(),
            report.danglingEdges(),
            report.graph().nodes().size(),
            report.graph().edges().size()));
    out.append(
        String.format(
            Locale.ROOT,
            "**채점 범위 엣지: 재현율 %s (%d/%d) · 정밀도 %s · 함정 %d건**%n%n",
            pct(total.recall()),
            total.found(),
            total.expected(),
            pct(total.precision()),
            card.trapHits().size()));
    out.append("## 엣지\n\n| 종류 | 채점 | 정답 | 맞춤 | 정답에 없음 | 재현율 | 정밀도 | 비고 |\n");
    out.append("| --- | --- | ---: | ---: | ---: | ---: | ---: | --- |\n");
    card.edgeRows().forEach(r -> row(out, r, true));
    out.append("\n## 노드\n\n| 종류 | 채점 | 정답 | 찾음 | 재현율 | 비고 |\n");
    out.append("| --- | --- | ---: | ---: | ---: | --- |\n");
    card.nodeRows().forEach(r -> row(out, r, false));
    Scorecard.Flow flow = card.flow();
    out.append("\n## 경로·영향\n\n| 항목 | 정답 | 찾음 | 정답에 없음 | 재현율 | 정밀도 | 함정 | 비고 |\n");
    out.append("| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |\n");
    ChangeScore ch = card.changes();
    for (Scorecard.Row r : List.of(flow.paths(), flow.impact(), flow.impactConfirmed(), ch.row())) {
      boolean impact = r != flow.paths();
      out.append("| ").append(r.kind()).append(" | ").append(r.expected()).append(" | ");
      out.append(r.found()).append(" | ").append(impact ? String.valueOf(r.extra()) : "–");
      out.append(" | ").append(pct(r.recall())).append(" | ");
      out.append(impact ? pct(r.precision()) : "–").append(" | ");
      out.append(impact ? String.valueOf(traps(card, r)) : "–");
      out.append(" | ").append(r.note()).append(" |\n");
    }
    patterns(out, card.patterns());
    stack(out, card.stack());
    difficulty(out, card.difficulty());
    list(out, "해석 실패", report.failures().stream().map(f -> f.path() + " — " + f.reason()).toList());
    list(out, "함정에 걸림 (not-edges.tsv)", card.trapHits());
    list(out, "못 찾음", card.missed());
    list(out, "정답에 없음 (오탐 후보)", card.extra());
    list(out, "위치 다름", card.locationMismatches());
    list(out, "끊긴 경로 (paths.tsv)", flow.missedPaths());
    list(out, "못 찾은 영향 화면 (impact.tsv)", flow.missedImpact());
    list(out, "정답에 없는 영향 화면 (오탐 후보)", flow.extraImpact());
    list(out, "영향 함정에 걸림 (not-impact.tsv)", flow.notImpactHits());
    list(out, "못 찾은 변경 영향 (change-impact.tsv Y)", ch.missed());
    list(out, "변경 영향 함정에 걸림 (change-impact.tsv N)", ch.trapHits());
    list(out, "변경 영향 CRUD 다름", ch.crudMismatches());
    list(out, "후보로만 찾은 변경 영향", ch.candidates());
    list(out, "정답셋에 언급 없는 변경 영향 (참고)", ch.unlisted());
    list(out, "세지 않음 (접근자·생성자 대상, 정답셋 규칙)", card.uncounted());
    return out.toString();
  }

  private static void patterns(StringBuilder out, PatternScore p) {
    out.append("\n## 패턴 분류 (AC-12)\n\n");
    out.append(p.row().found()).append("/").append(p.row().expected()).append(" 일치 · ");
    out.append(p.row().note()).append(" · 규칙 ").append(p.rulesVersion()).append("\n\n");
    out.append("| 진입점 | 기대 | 실제 | 어긋남 | |\n| --- | --- | --- | --- | --- |\n");
    p.lines().forEach(l -> out.append("| ").append(l).append(" |\n"));
    list(out, "패턴 분류 다름 (patterns.tsv)", p.mismatches());
  }

  private static void stack(StringBuilder out, StackScore s) {
    out.append("\n## 기술 스택 (AC-13)\n\n");
    out.append(s.row().found()).append("/").append(s.row().expected()).append(" 근거 일치 · ");
    out.append(s.row().note()).append("\n\n");
    out.append("| 분류 | 항목 | EOL·취약 |\n| --- | --- | --- |\n");
    s.lines().forEach(l -> out.append("| ").append(l).append(" |\n"));
    list(out, "못 찾은 스택 근거 (stack.tsv)", s.missed());
  }

  private static void difficulty(StringBuilder out, DifficultyScore d) {
    out.append("\n## 현대화 난이도 (AC-15)\n\n");
    out.append(d.row().found()).append("/").append(d.row().expected()).append(" 순서쌍 지킴 · ");
    out.append(d.row().note()).append(" · 가중치 ").append(d.weights()).append("\n\n");
    out.append("| 순서 | 진입점 | 총점 | 복잡도 | 비정형 | 의존성 | 기술 부채 |\n");
    out.append("| ---: | --- | ---: | ---: | ---: | ---: | ---: |\n");
    d.lines().forEach(l -> out.append("| ").append(l).append(" |\n"));
    list(out, "난이도 순서 어김 (difficulty-order.tsv)", d.broken());
  }

  /** 행마다의 함정 수: 영향은 not-impact.tsv, 변경 영향은 change-impact.tsv 의 N. */
  private static int traps(Scorecard card, Scorecard.Row r) {
    if (r == card.changes().row()) {
      return r.extra();
    }
    return r == card.flow().impact() ? card.flow().notImpactHits().size() : 0;
  }

  private static void row(StringBuilder out, Scorecard.Row r, boolean edge) {
    out.append("| ").append(r.kind()).append(" | ").append(r.scored() ? "✓" : "미구현");
    out.append(" | ").append(r.expected());
    if (r.scored()) {
      out.append(" | ").append(r.found());
      if (edge) {
        out.append(" | ").append(r.extra());
      }
      out.append(" | ").append(pct(r.recall()));
      if (edge) {
        out.append(" | ").append(pct(r.precision()));
      }
    } else {
      out.append(edge ? " | – | – | – | –" : " | – | –");
    }
    out.append(" | ").append(r.note()).append(" |\n");
  }

  private static void list(StringBuilder out, String title, List<String> items) {
    if (items.isEmpty()) {
      return;
    }
    out.append("\n## ").append(title).append(" (").append(items.size()).append(")\n\n");
    items.forEach(i -> out.append("- `").append(i).append("`\n"));
  }

  private static String pct(double v) {
    return String.format(Locale.ROOT, "%.1f%%", v * 100);
  }
}
