package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.text.Tr;
import java.util.List;
import java.util.Map;

/** 현대화 브리프 묶음(D-156)의 목차 README: 쓰는 법·첫 거래 추천·거래 표(현대화 순서). */
final class BriefIndex {

  private BriefIndex() {}

  static String write(Map<String, String> meta, List<ModernBrief.Brief> bs, int total) {
    StringBuilder sb = new StringBuilder();
    sb.append("# ").append(Tr.t("거래별 현대화 브리프")).append("\n\n");
    sb.append(
            Tr.f(
                "시스템 {0} · {1} · 브리프 {2}개 / 거래 {3}개 · 대상 {4} — SYS-MRI 가 분석 결과로 만들었다.",
                meta.getOrDefault("system", "default"),
                meta.getOrDefault("date", ""),
                bs.size(),
                total,
                BriefCode.TARGET))
        .append("\n\n");
    sb.append(
            Tr.t(
                "자동 변환이 아니다. 거래마다 지금 구조, 바꿀 것, 목표 구조, 이 거래 원문으로 만든 전후 예시, 옮기는 순서, 완료 기준을 담은 지침서다 — 사람이 따라 옮기거나 코드 에이전트에 맡기고 사람이 검토한다."))
        .append("\n\n");
    sb.append("## ").append(Tr.t("쓰는 법")).append("\n\n");
    sb.append(Tr.t("1. 아래 표 순서(난이도 낮은 것부터)로 거래 하나를 고른다.")).append('\n');
    sb.append(Tr.t("2. 브리프의 첫 단계대로 AS-IS 회귀 테스트로 지금 동작부터 고정한다 — 없으면 sysmri asis-tests 로 만든다."))
        .append('\n');
    sb.append(
            Tr.t(
                "3. 순서대로 옮긴다. 코드 에이전트에 맡길 때는 저장소 루트에 AGENTS.md(sysmri agent-guide)를 두고 브리프 파일을 통째로 붙여 넣는다."))
        .append('\n');
    sb.append(Tr.t("4. AS-IS 기록으로 만든 TO-BE 테스트(sysmri tobe-tests)가 모두 통과해야 그 거래가 끝난다."))
        .append("\n\n");
    first(sb, bs);
    if (!bs.isEmpty()) {
      sb.append("## ").append(Tr.t("거래")).append("\n\n");
      sb.append(Tr.t("| 순서 | 파일 | 거래 | 난이도 | 쓰기 | SQL 층 | 바꿀 것 | AS-IS 회귀 테스트 | 소견 |"))
          .append('\n');
      sb.append("| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n");
      for (ModernBrief.Brief b : bs) {
        sb.append("| ")
            .append(b.rank() > 0 ? String.valueOf(b.rank()) : "—")
            .append(" | [")
            .append(b.file())
            .append("](")
            .append(b.file())
            .append(") | ")
            .append(b.title().replace("|", "\\|"))
            .append(" | ")
            .append(b.score() < 0 ? "—" : b.score() + (b.quickWin() ? Tr.t(" (빠른 성과)") : ""))
            .append(" | ")
            .append(b.write() ? Tr.t("쓰기") : Tr.t("읽기"))
            .append(" | ")
            .append(b.persistence().equals("mybatis") ? "MyBatis 3" : "JdbcClient")
            .append(" | ")
            .append(b.shifts().size())
            .append(" | ")
            .append(b.asis().isEmpty() ? Tr.t("없음") : String.valueOf(b.asis().size()))
            .append(" | ")
            .append(b.tasks().size())
            .append(" |\n");
      }
      sb.append('\n');
    } else {
      sb.append(Tr.t("옮길 거래가 없다.")).append('\n');
    }
    return sb.toString();
  }

  /** 첫 거래 추천: 읽기 → 회귀 테스트 있음 → 빠른 성과 → 순서. */
  private static void first(StringBuilder sb, List<ModernBrief.Brief> bs) {
    ModernBrief.Brief best = null;
    int bestScore = Integer.MIN_VALUE;
    for (ModernBrief.Brief b : bs) {
      int s = (b.write() ? 0 : 4) + (b.asis().isEmpty() ? 0 : 2) + (b.quickWin() ? 1 : 0);
      if (s > bestScore) {
        best = b;
        bestScore = s;
      }
    }
    if (best == null) {
      return;
    }
    sb.append("## ").append(Tr.t("첫 거래 추천")).append("\n\n");
    sb.append(
            Tr.f(
                "[{0}]({1}) — {2}. 방법을 한 거래로 먼저 굳힌 뒤 같은 틀로 넓힌다.",
                best.title(),
                best.file(),
                String.join(
                    ", ",
                    List.of(
                        best.write() ? Tr.t("쓰기 거래") : Tr.t("읽기 거래"),
                        best.asis().isEmpty() ? Tr.t("회귀 테스트는 먼저 만든다") : Tr.t("회귀 테스트 있음"),
                        best.score() < 0 ? Tr.t("난이도 없음") : Tr.f("난이도 {0}", best.score())))))
        .append("\n\n");
  }
}
