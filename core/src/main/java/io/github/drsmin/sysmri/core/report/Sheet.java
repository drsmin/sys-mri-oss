package io.github.drsmin.sysmri.core.report;

import java.util.List;

/**
 * 내보내기용 표 하나(엑셀 시트 하나 = Markdown·HTML 의 절 하나). 세 형식이 같은 표를 쓴다 — 형식마다 내용이 달라지지 않는다.
 *
 * @param title 제목(엑셀 시트 이름)
 * @param note 한 줄 설명(비면 생략)
 * @param header 머리 행
 * @param rows 행(칸 수는 머리와 같다)
 */
public record Sheet(String title, String note, List<String> header, List<List<String>> rows) {

  public Sheet {
    header = List.copyOf(header);
    rows = rows.stream().map(List::copyOf).toList();
  }
}
