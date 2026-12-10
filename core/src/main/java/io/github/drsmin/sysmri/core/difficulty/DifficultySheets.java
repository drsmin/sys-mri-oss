package io.github.drsmin.sysmri.core.difficulty;

import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 난이도 결과 → 내보내기 표(D-024 {@code SheetWriters} 가 Markdown·HTML·xlsx·CSV 로 쓴다). */
public final class DifficultySheets {

  private DifficultySheets() {}

  public static List<Sheet> of(DifficultyResult r) {
    return List.of(ranking(r), modules(r), factors(r), weights(r));
  }

  /** 순위표(현대화 순서). */
  public static Sheet ranking(DifficultyResult r) {
    List<String> header = new ArrayList<>(List.of("순서", "진입점", "이름", "총점"));
    for (Component c : Component.values()) {
      header.add(c.label());
    }
    header.addAll(List.of("패턴", "일치율", "모듈", "빠른 성과"));
    List<List<String>> rows = new ArrayList<>();
    for (TransactionScore t : r.transactions()) {
      List<String> row = new ArrayList<>();
      row.add(String.valueOf(t.rank()));
      row.add(t.entry());
      row.add(t.name());
      row.add(String.valueOf(t.score()));
      for (Component c : Component.values()) {
        row.add(String.valueOf(t.component(c)));
      }
      row.add(t.pattern() == null ? "미분류" : t.pattern() + " " + t.match());
      row.add(t.rate() + "%");
      row.add(String.join(", ", t.modules()));
      row.add(t.quickWin() ? "Y" : "");
      rows.add(row);
    }
    String note =
        "시스템 점수 "
            + r.score()
            + " · 가중치 "
            + r.weights().version()
            + " · 규칙 "
            + r.rules()
            + " — 점수 낮은 것부터 현대화(FR-113)";
    return new Sheet("현대화 순서", note, header, rows);
  }

  private static Sheet modules(DifficultyResult r) {
    List<String> header = new ArrayList<>(List.of("모듈", "점수"));
    for (Component c : Component.values()) {
      header.add(c.label());
    }
    header.addAll(List.of("거래 수", "최저", "최고", "공유"));
    List<List<String>> rows = new ArrayList<>();
    for (ModuleScore m : r.modules()) {
      List<String> row = new ArrayList<>(List.of(m.module(), String.valueOf(m.score())));
      for (Component c : Component.values()) {
        row.add(String.valueOf(m.components().getOrDefault(c, 0)));
      }
      row.add(String.valueOf(m.transactions()));
      row.add(String.valueOf(m.min()));
      row.add(String.valueOf(m.max()));
      row.add(m.shared() ? "공유 — 영향 큼" : "");
      rows.add(row);
    }
    return new Sheet("모듈", "거래 점수의 가중 평균(가중치 = 그 모듈에 있는 노드 수)", header, rows);
  }

  private static Sheet factors(DifficultyResult r) {
    List<List<String>> rows = new ArrayList<>();
    for (TransactionScore t : r.transactions()) {
      for (Factor f : t.factors()) {
        if (f.count() == 0) {
          continue;
        }
        rows.add(
            List.of(
                t.entry(),
                f.component().label(),
                f.label(),
                String.valueOf(f.count()),
                String.valueOf(f.points()),
                String.join(", ", f.detail())));
      }
    }
    return new Sheet(
        "근거", "항목 점수 = min(개수 × 단위, 상한)", List.of("진입점", "구성 요소", "항목", "개수", "점수", "내용"), rows);
  }

  private static Sheet weights(DifficultyResult r) {
    List<List<String>> rows = new ArrayList<>();
    Map<String, String> s = r.weights().asMap();
    s.forEach((k, v) -> rows.add(List.of(k, v, DifficultyWeights.label(k))));
    return new Sheet(
        "가중치",
        String.valueOf(DifficultyMaps.formula(r.weights()).get("total")),
        List.of("키", "값", "뜻"),
        rows);
  }
}
