package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Cards;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.size.Size;
import io.github.drsmin.sysmri.core.size.SizeConfig;
import io.github.drsmin.sysmri.core.size.SizeCount;
import io.github.drsmin.sysmri.core.size.SizeFact;
import io.github.drsmin.sysmri.core.size.SizeFp;
import io.github.drsmin.sysmri.core.size.SizeMaps;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 결과서 "시스템 규모" 장(D-128)과 개요 표 두 줄. 소스량 사실이 없고 진입점도 없으면 싣지 않는다. */
final class MriSizeChapter {

  static final String TITLE = "시스템 규모";

  private MriSizeChapter() {}

  /** 결과서에 실을 규모(실을 것이 없으면 null). */
  static Size of(MriInput in) {
    Size s = Size.of(in.graph(), SizeConfig.of(in.criteria()));
    return !s.scanned() && s.units().isEmpty() ? null : s;
  }

  /** 개요 "분석 범위" 표에 더할 줄. */
  static void overviewRows(Size s, List<List<String>> rows) {
    if (s == null) {
      return;
    }
    if (s.scanned()) {
      SizeCount c = s.total(SizeFact.MAIN);
      rows.add(
          List.of(
              "소스 규모",
              "업무 파일 "
                  + SizeMaps.formatted(s.files(SizeFact.MAIN))
                  + "개 · 코드 "
                  + SizeMaps.formatted(c.code())
                  + "줄 · 주석 "
                  + SizeMaps.formatted(c.comment())
                  + "줄 (시험 코드 "
                  + SizeMaps.formatted(s.total(SizeFact.TEST).code())
                  + "줄 별도)"));
    }
    rows.add(
        List.of(
            "기능 규모(추정)",
            "처리 단위 "
                + s.units().size()
                + "개 · 테이블 "
                + s.data().size()
                + "개 · 약 "
                + SizeMaps.formatted(s.fp())
                + " FP(간이법 근사, '"
                + TITLE
                + "' 장)"));
  }

  /** 장을 더한다. 요약판(summary)은 개요 표 두 줄만 두고 장은 뺀다. */
  static void add(List<Chapter> out, Size s, int limit, MriCriteria k, MriDetail d) {
    Chapter c = d == MriDetail.SUMMARY ? null : chapter(s, limit, k, d.brief() ? MriDetail.TOP : 0);
    if (c != null) {
      out.add(c);
    }
  }

  static Chapter chapter(Size s, int limit, MriCriteria k, int top) {
    if (s == null) {
      return null;
    }
    List<Block> b = new ArrayList<>();
    SizeCount c = s.total(SizeFact.MAIN);
    Map<String, String> v = new LinkedHashMap<>();
    v.put("files", SizeMaps.formatted(s.files(SizeFact.MAIN)));
    v.put("code", SizeMaps.formatted(c.code()));
    v.put("comment", SizeMaps.formatted(c.comment()));
    v.put("fp", SizeMaps.formatted(s.fp()));
    v.put("units", String.valueOf(s.units().size()));
    v.put("tables", String.valueOf(s.data().size()));
    MriChapters.text(b, k.text("size.intro", v));
    MriChapters.text(b, k.text("size.certainty"));
    b.add(cards(s));
    table(
        b,
        "언어별 소스량",
        "업무 코드(시험·생성·들여온 코드 뺌). 주석 비율 = 주석 / (코드 + 주석).",
        SizeMaps.LANG_HEADER,
        SizeMaps.langRows(s, SizeFact.MAIN),
        limit);
    table(
        b,
        "모듈별 규모",
        "Maven·Gradle 모듈이 아니면 (전체). FP 는 트랜잭션 기능만 나눴다.",
        SizeMaps.MODULE_HEADER,
        SizeMaps.moduleRows(s),
        limit);
    table(b, "기능 수", "그래프 노드로 센 값.", SizeMaps.FEATURE_HEADER, SizeMaps.featureRows(s), limit);
    b.add(new Heading("기능점수(추정)"));
    MriChapters.text(b, k.text("size.fp"));
    b.add(
        MriChapters.table(
            "기능점수(추정)",
            SizeMaps.cost(s),
            SizeMaps.FP_HEADER,
            SizeMaps.fpRows(s),
            Integer.MAX_VALUE,
            -1));
    List<List<String>> units =
        SizeMaps.unitRows(s.units().stream().filter(u -> u.type() != SizeFp.Type.NONE).toList());
    if (!units.isEmpty()) {
      b.add(new Heading("처리 단위"));
      String note = "트랜잭션 기능의 근거. 전체와 데이터 기능(테이블)은 xlsx.";
      if (top > 0) {
        b.addAll(MriChapters.brief("처리 단위", note, SizeMaps.UNIT_HEADER, units, top, 0));
      } else {
        b.add(MriChapters.table("처리 단위", note, SizeMaps.UNIT_HEADER, units, limit, 0));
      }
    }
    b.add(new MriReport.SheetOnly(sheetOnlyData(s)));
    MriChapters.text(b, k.text("size.limits"));
    return new Chapter(TITLE, b);
  }

  private static io.github.drsmin.sysmri.core.report.Sheet sheetOnlyData(Size s) {
    return new io.github.drsmin.sysmri.core.report.Sheet(
        "데이터 기능", "테이블 = 논리 파일로 본 근사", SizeMaps.DATA_HEADER, SizeMaps.dataRows(s));
  }

  private static void table(
      List<Block> b,
      String title,
      String note,
      List<String> header,
      List<List<String>> rows,
      int limit) {
    if (rows.isEmpty()) {
      return;
    }
    b.add(new Heading(title));
    b.add(MriChapters.table(title, note, header, rows, limit, -1));
  }

  private static Cards cards(Size s) {
    SizeCount c = s.total(SizeFact.MAIN);
    Map<SizeFp.Type, Long> by = s.byType();
    List<Metric> ms = new ArrayList<>();
    ms.add(
        new Metric(
            "코드 줄",
            SizeMaps.formatted(c.code()),
            "업무 파일 " + SizeMaps.formatted(s.files(SizeFact.MAIN)) + "개",
            "base"));
    ms.add(
        new Metric(
            "처리 단위",
            String.valueOf(s.units().size()),
            "EI "
                + by.get(SizeFp.Type.EI)
                + " · EO "
                + by.get(SizeFp.Type.EO)
                + " · EQ "
                + by.get(SizeFp.Type.EQ),
            "base"));
    ms.add(
        new Metric(
            "테이블",
            String.valueOf(s.data().size()),
            "ILF " + by.get(SizeFp.Type.ILF) + " · EIF " + by.get(SizeFp.Type.EIF),
            "base"));
    ms.add(new Metric("기능점수(추정)", SizeMaps.formatted(s.fp()) + " FP", "간이법 근사", "base"));
    ms.add(
        new Metric(
            "개발원가 참고",
            Math.round(s.cost() / 1_000_000.0) + "백만 원",
            s.cfg().adjust() == 1.0 ? "보정 전" : "보정 " + s.cfg().adjust(),
            "base"));
    return new Cards(ms);
  }
}
