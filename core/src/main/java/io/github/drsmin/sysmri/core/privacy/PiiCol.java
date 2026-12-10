package io.github.drsmin.sysmri.core.privacy;

import java.util.List;
import java.util.TreeSet;

/** 판정 중 모으는 개인정보 컬럼 하나(D-120) — 끝나면 {@link PiiColumn}. */
final class PiiCol {
  final String table;
  final String column;
  final PiiKind kind;
  final String basis;
  final String type;
  String stored = "-";
  String masked = "-";
  int reads;
  int writes;
  final TreeSet<String> entries = new TreeSet<>();

  PiiCol(String table, String column, PiiKind kind, String basis, String type) {
    this.table = table;
    this.column = column;
    this.kind = kind;
    this.basis = basis;
    this.type = type;
  }

  String key() {
    return table + "." + column;
  }

  void stored(String how) {
    stored = merge(stored, how, "일부 없음");
  }

  void mask(String how) {
    masked = merge(masked, how, "일부");
  }

  /** 처음이면 그 값, 같으면 그대로, "없음" 과 섞이면 {@code mixed}, 그 밖은 앞 값. */
  private static String merge(String old, String how, String mixed) {
    if (old.equals("-") || old.equals(how)) {
      return how;
    }
    return old.equals("없음") || how.equals("없음") ? mixed : old;
  }

  PiiColumn done() {
    return new PiiColumn(
        table, column, kind, basis, type, stored, reads, writes, masked, List.copyOf(entries));
  }
}
