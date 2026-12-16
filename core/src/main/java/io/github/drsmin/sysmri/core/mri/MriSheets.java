package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.mri.MriReport.Bar;
import io.github.drsmin.sysmri.core.mri.MriReport.Bars;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.FlowLine;
import io.github.drsmin.sysmri.core.mri.MriReport.Flows;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.mri.MriReport.Table;
import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 결과서 → 표 묶음(D-063): xlsx·Markdown 내보내기용. 문서 정보·지표·소견이 앞 시트, 그다음 장의 표·막대·흐름을 순서대로 한 시트씩. 시트 이름 앞에 장
 * 번호를 붙여 PDF 와 같은 순서로 읽힌다. 표를 자르지 않으려면 행 상한 없이 만든 결과서를 넘긴다(PDF 의 "전체는 xlsx" 안내가 이것을 가리킨다).
 */
public final class MriSheets {

  private MriSheets() {}

  public static List<Sheet> of(MriReport r) {
    List<Sheet> out = new ArrayList<>();
    List<List<String>> info = new ArrayList<>();
    r.meta().forEach((k, v) -> info.add(List.of(k, v)));
    out.add(new Sheet(t("문서 정보"), r.title(), List.of(t("항목"), t("내용")), info));
    List<List<String>> ms = new ArrayList<>();
    for (Metric m : r.metrics()) {
      ms.add(List.of(m.label(), m.value(), m.note()));
    }
    out.add(new Sheet(t("주요 지표"), "", List.of(t("지표"), t("값"), t("설명")), ms));
    List<List<String>> fs = new ArrayList<>();
    for (Finding f : r.findings()) {
      fs.add(List.of(f.level(), f.area(), f.finding(), f.action()));
    }
    out.add(new Sheet(t("주요 소견"), "", List.of(t("중요도"), t("분야"), t("소견"), t("권고")), fs));
    for (int i = 0; i < r.chapters().size(); i++) {
      Chapter c = r.chapters().get(i);
      List<Block> bs = c.blocks();
      for (int j = 0; j < bs.size(); j++) {
        Block b = bs.get(j);
        if (replaced(b, j + 1 < bs.size() ? bs.get(j + 1) : null)) {
          continue;
        }
        Sheet s = sheet(b);
        if (s != null) {
          out.add(new Sheet((i + 1) + ". " + s.title(), s.note(), s.header(), s.rows()));
        }
      }
    }
    return out;
  }

  /** 바로 뒤 전체 표(D-100)가 대신하는 블록: 잘린 본문 표, 대표 흐름 몇 개. */
  private static boolean replaced(Block b, Block next) {
    if (!(next instanceof MriReport.SheetOnly x)) {
      return false;
    }
    String title = x.sheet().title();
    return (b instanceof Table t && title.equals(t.sheet().title()))
        || (b instanceof Flows && title.equals(t(FLOWS)));
  }

  private static Sheet sheet(Block b) {
    return switch (b) {
      case Table t -> t.sheet();
      case MriReport.SheetOnly x -> x.sheet();
      case Bars bars -> bars(bars);
      case Flows f -> flows(f);
      case MriReport.Diagram d -> d.data();
      default -> null;
    };
  }

  private static Sheet bars(Bars b) {
    List<List<String>> rows = new ArrayList<>();
    for (Bar bar : b.bars()) {
      rows.add(List.of(bar.label(), String.valueOf(bar.value()), bar.note()));
    }
    return new Sheet(b.caption(), "", List.of(t("항목"), t("값"), t("설명")), rows);
  }

  private static final String FLOWS = "거래별 대표 흐름";

  private static Sheet flows(Flows f) {
    return flowSheet(f.lines());
  }

  /** 흐름 줄 → 표("거래별 대표 흐름"). */
  static Sheet flowSheet(List<FlowLine> lines) {
    List<List<String>> rows = new ArrayList<>();
    for (FlowLine l : lines) {
      rows.add(
          List.of(
              l.title(),
              l.sub(),
              l.steps().stream()
                  .map(s -> s.stage() + "(" + s.name() + ")")
                  .collect(Collectors.joining(" → "))));
    }
    return new Sheet(t(FLOWS), "", List.of(t("화면"), t("패턴·경로"), t("단계")), rows);
  }
}
