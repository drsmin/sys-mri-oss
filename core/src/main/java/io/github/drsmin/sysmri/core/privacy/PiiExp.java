package io.github.drsmin.sysmri.core.privacy;

import java.util.List;
import java.util.TreeSet;

/** 판정 중 모으는 "개인정보를 읽는 곳" 하나(D-120) — 끝나면 {@link Privacy.Exposure}. */
final class PiiExp {
  final String entry;
  final TreeSet<PiiKind> kinds = new TreeSet<>();
  final TreeSet<String> columns = new TreeSet<>();
  boolean unmasked;

  PiiExp(String entry) {
    this.entry = entry;
  }

  void add(PiiKind k, String column, boolean bare) {
    kinds.add(k);
    columns.add(column);
    unmasked |= bare;
  }

  Privacy.Exposure done() {
    return new Privacy.Exposure(entry, List.copyOf(kinds), List.copyOf(columns), unmasked);
  }
}
