package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 시스템 분석(MRI) 결과서 한 권(D-063). 기존 분석(기술 스택·패턴·CRUD·난이도)을 장·절로 묶은 문서 모델이고, HTML·PDF·xlsx·md 가 모두 이것
 * 하나를 그린다 — 형식마다 내용이 달라지지 않는다.
 *
 * @param title 표지 제목
 * @param meta 표지·개요의 머리 정보(순서 유지)
 * @param metrics 종합 소견 첫머리 지표 카드
 * @param findings 주요 소견(심각도 순)
 * @param chapters 본문 장(번호는 순서대로 붙인다)
 * @param criteria 만든 기준(D-076, 점수 칸 색·등급 이름 색에 쓴다)
 */
public record MriReport(
    String title,
    Map<String, String> meta,
    List<Metric> metrics,
    List<Finding> findings,
    List<Chapter> chapters,
    MriCriteria criteria) {

  public MriReport {
    meta = Collections.unmodifiableMap(new LinkedHashMap<>(meta));
    criteria = criteria == null ? MriCriteria.defaults() : criteria;
    metrics = List.copyOf(metrics);
    findings = List.copyOf(findings);
    chapters = List.copyOf(chapters);
  }

  /** 기본 기준으로. */
  public MriReport(
      String title,
      Map<String, String> meta,
      List<Metric> metrics,
      List<Finding> findings,
      List<Chapter> chapters) {
    this(title, meta, metrics, findings, chapters, null);
  }

  /** 지표 카드 하나. {@code tone} = {@code high}·{@code mid}·{@code low}·{@code base}. */
  public record Metric(String label, String value, String note, String tone) {}

  /**
   * 주요 소견 하나.
   *
   * @param level 높음·중간·참고
   * @param area 분야(기술 스택·거래 구조·데이터·현대화·분석 신뢰도)
   * @param finding 관찰
   * @param action 권고
   * @param key 소견 규칙 이름(지난 분석과 짝지을 때 쓴다, D-074). 문장이 아니라 규칙이 같으면 같은 소견이다
   */
  public record Finding(String level, String area, String finding, String action, String key) {}

  /** 장 하나. */
  public record Chapter(String title, List<Block> blocks) {

    public Chapter {
      blocks = List.copyOf(blocks);
    }
  }

  /** 장 안의 내용 조각. */
  public sealed interface Block
      permits Heading, Text, Table, Bars, Flows, Cards, Diagram, SheetOnly {}

  /** 절 제목. */
  public record Heading(String text) implements Block {}

  /** 문단. */
  public record Text(String text) implements Block {}

  /**
   * 표. {@code total} 이 행 수보다 크면 잘린 것이다(나머지는 xlsx 부록).
   *
   * @param sheet 표(제목은 캡션, note 는 표 아래 설명)
   * @param total 자르기 전 행 수
   * @param toneColumn 칸 값(높음·중간·낮음 또는 점수)을 색으로 칠할 칸 번호. 없으면 -1
   */
  public record Table(Sheet sheet, int total, int toneColumn) implements Block {}

  /**
   * xlsx·md 에만 싣는 전체 표(D-100). 간추린 결과서(STANDARD·SUMMARY)가 본문에서 줄이거나 뺀 거래별 목록이다 — HTML·PDF 는 그리지
   * 않는다. 같은 캡션의 잘린 {@link Table} 이 바로 앞에 있으면 xlsx·md 는 그 표 대신 이것을 싣는다.
   */
  public record SheetOnly(Sheet sheet) implements Block {}

  /** 가로 막대 묶음. */
  public record Bars(String caption, List<Bar> bars) implements Block {

    public Bars {
      bars = List.copyOf(bars);
    }
  }

  /** 막대 하나. {@code tone} 은 {@link Metric} 과 같다. */
  public record Bar(String label, int value, int max, String note, String tone) {}

  /** 거래 흐름도 묶음. */
  public record Flows(List<FlowLine> lines) implements Block {

    public Flows {
      lines = List.copyOf(lines);
    }
  }

  /** 거래 하나의 대표 흐름: 단계 상자를 화살표로 잇는다. */
  public record FlowLine(String title, String sub, List<FlowStep> steps) {

    public FlowLine {
      steps = List.copyOf(steps);
    }
  }

  /** 흐름 단계 상자. */
  public record FlowStep(String stage, String name) {}

  /**
   * 그림(D-073): 구조도·흐름도. 그림에 다 못 넣어 접거나 뺀 것은 {@code note} 에 적고, 전체 연결은 {@code data} 표로 xlsx·md 에
   * 남긴다.
   *
   * @param caption 그림 제목
   * @param note 그림 아래 설명(묶기·생략 규칙)
   * @param figure 좌표가 정해진 그림
   * @param data 그림의 전체 연결 표(행 상한 없음)
   */
  public record Diagram(String caption, String note, MriFigure figure, Sheet data)
      implements Block {}

  /** 지표 카드 묶음(장 안). */
  public record Cards(List<Metric> metrics) implements Block {

    public Cards {
      metrics = List.copyOf(metrics);
    }
  }
}
