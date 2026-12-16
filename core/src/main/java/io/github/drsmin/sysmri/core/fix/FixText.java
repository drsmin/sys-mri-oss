package io.github.drsmin.sysmri.core.fix;

import io.github.drsmin.sysmri.core.mri.MriEnglish;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.Map;

/**
 * 작업 지시서 영어 판(D-151): 소견 값(제목·중요도·확인 수준·근거·왜·수정 방향)은 한국어로 두고 쓸 때만 바꾼다 — 거르기·순서·비교가 한국어 값으로 돈다. 영어
 * 범위({@link Tr#direct}) 밖이면 그대로.
 */
final class FixText {

  private FixText() {}

  /** 값 하나. */
  static String v(String ko) {
    return Tr.active() && ko != null && Tr.hangul(ko) ? MriEnglish.exported(ko) : ko;
  }

  /** 분야 이름. */
  static String area(FixArea a) {
    return Tr.t(a.title());
  }

  /** 판단 글 {@code 오탐 — 이유}: 판단 낱말만 바꾸고 이유(사람 글)는 둔다. */
  static String decision(String d) {
    if (!Tr.active() || d.isEmpty()) {
      return d;
    }
    int dash = d.indexOf(" — ");
    String kind = dash < 0 ? d : d.substring(0, dash);
    return Tr.t(kind) + (dash < 0 ? "" : d.substring(dash));
  }

  /** 건수 표의 열쇠(중요도·확인 수준)를 바꾼 사본. */
  static Map<String, Long> keys(Map<String, Long> m) {
    if (!Tr.active()) {
      return m;
    }
    Map<String, Long> out = new java.util.LinkedHashMap<>();
    m.forEach((k, n) -> out.merge(v(k), n, Long::sum));
    return out;
  }
}
