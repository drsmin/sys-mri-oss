package io.github.drsmin.sysmri.core.mri;

import java.util.List;

/**
 * 결과서 그림 하나(D-073): 좌표가 이미 정해진 상자·연결선·띠. 배치는 {@link MriDiagrams} 가 결정론으로 계산하고, {@link MriSvg} 가 SVG
 * 로 쓴다 — 브라우저는 그 SVG 를 그대로, PDF 는 report-pdf 의 작은 SVG 그리개가 같은 SVG 를 그린다(외부 SVG 라이브러리 없음). 단위는 CSS
 * px.
 *
 * @param width 그림 폭
 * @param height 그림 높이
 * @param lanes 바탕 띠(층·열 구분)
 * @param links 연결선(상자 아래에 그린다)
 * @param boxes 상자
 * @param marks 화살촉 없는 선·점·글(D-077 추이 그림). 구조도·흐름도는 비어 있다 — 비면 SVG 가 D-073 그대로다
 */
public record MriFigure(
    int width, int height, List<Lane> lanes, List<Link> links, List<Box> boxes, List<Mark> marks) {

  public MriFigure {
    lanes = List.copyOf(lanes);
    links = List.copyOf(links);
    boxes = List.copyOf(boxes);
    marks = List.copyOf(marks);
  }

  /** 구조도·흐름도(D-073): 표시 없이. */
  public MriFigure(int width, int height, List<Lane> lanes, List<Link> links, List<Box> boxes) {
    this(width, height, lanes, links, boxes, List.of());
  }

  /**
   * 표시(D-077): 상자 위에 그린다. {@code tone} = {@code series}(값 선·점)·{@code now}(이번 회차 점)·{@code rule}(규칙
   * 판 바뀜)·{@code axis}(눈금)·{@code text}·{@code muted}·{@code up}·{@code down}.
   */
  public sealed interface Mark permits Line, Dot, Label {}

  /** 화살촉 없는 꺾은선. */
  public record Line(List<Pt> points, String tone, double width, boolean dashed) implements Mark {

    public Line {
      points = List.copyOf(points);
    }
  }

  /** 점(지름 {@code size}). */
  public record Dot(int x, int y, int size, String tone) implements Mark {}

  /** 글. {@code anchor} = start·middle·end. */
  public record Label(
      int x, int y, String text, double size, String anchor, boolean bold, String tone)
      implements Mark {}

  /** 점. */
  public record Pt(int x, int y) {}

  /** 바탕 띠: 왼쪽 위에 제목. */
  public record Lane(int x, int y, int w, int h, String title) {}

  /**
   * 상자.
   *
   * @param title 첫 줄(굵게)
   * @param sub 둘째 줄(작게). 비면 한 줄
   * @param tone {@code base}·{@code high}·{@code mid}·{@code low}·{@code db}·{@code ext}·{@code
   *     more}(접은 묶음)
   */
  public record Box(int x, int y, int w, int h, String title, String sub, String tone) {}

  /**
   * 연결선: 꺾은선, 끝에 화살촉.
   *
   * @param points 지나는 점(두 개 이상, 마지막이 화살촉)
   * @param label 선 위 작은 글(비면 없음)
   * @param at 글 자리(가운데)
   * @param weight 굵기 1~3(연결 수가 많을수록)
   * @param dashed 후보(낮은 신뢰도)만 있는 연결
   */
  public record Link(List<Pt> points, String label, Pt at, int weight, boolean dashed) {

    public Link {
      points = List.copyOf(points);
    }
  }

  /**
   * 글 폭 어림(px): 한글·한자 1em, 영문 대문자·숫자 0.62em, 소문자 0.52em, 공백·기호 0.33em. 글꼴을 모르는 core 가 상자에 맞춰 자를 때
   * 쓴다 — 실제보다 조금 넓게 잡아 넘치지 않게 한다.
   */
  static double textWidth(String s, double size) {
    double w = 0;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c >= 0x1100) {
        w += 1.0;
      } else if (Character.isUpperCase(c) || Character.isDigit(c)) {
        w += 0.62;
      } else if (Character.isLowerCase(c)) {
        w += 0.52;
      } else {
        w += 0.33;
      }
    }
    return w * size;
  }

  /** 폭에 넘치면 " · " 로 나뉜 뒤 조각부터 빼고, 그래도 넘치면 뒤를 잘라 … 를 붙인다. */
  static String fit(String s, double size, double max) {
    if (textWidth(s, size) <= max) {
      return s;
    }
    int cut = s.lastIndexOf(" · ");
    if (cut > 0) {
      return fit(s.substring(0, cut), size, max);
    }
    String t = s;
    while (!t.isEmpty() && textWidth(t + "…", size) > max) {
      t = t.substring(0, t.length() - 1);
    }
    return t + "…";
  }
}
