package io.github.drsmin.sysmri.core.bench;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.stack.EolStatus;
import io.github.drsmin.sysmri.core.stack.EolTable;
import io.github.drsmin.sysmri.core.stack.StackItem;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 기술 스택 점수(AC-13): {@code stack.tsv} 한 줄마다 같은 분류·이름·버전의 스택 노드가 그 파일:줄에 있어야 한다. 정답에 없는 근거는 세지
 * 않는다(정답셋은 대표 근거만 적는다). 보고서 표는 클래스패스 기본 EOL 목록으로 판정한 항목 전부.
 *
 * @param row 기대 근거 수·찾은 수
 * @param missed 못 찾은 근거
 * @param lines 항목별 줄(보고서 표)
 */
public record StackScore(Scorecard.Row row, List<String> missed, List<String> lines) {

  static StackScore score(CodeGraph graph, List<ExpectedSet.StackRow> expected) {
    List<String> missed = new ArrayList<>();
    for (ExpectedSet.StackRow r : expected) {
      String where = r.file() + ":" + r.line();
      boolean hit =
          graph.nodes().values().stream()
              .filter(TechStack::isStackNode)
              .anyMatch(n -> where.equals(n.location()) && same(n, r));
      if (!hit) {
        missed.add(r.category() + " " + r.name() + " " + r.version() + " @ " + where);
      }
    }
    TechStack stack;
    try {
      stack = TechStack.of(graph, EolTable.bundled(StackScore.class.getClassLoader()));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    List<String> lines = new ArrayList<>();
    for (StackItem i : stack.items()) {
      String eol =
          i.eol().stream()
              .map(EolStatus::status)
              .distinct()
              .reduce((a, b) -> a + ", " + b)
              .orElse("-");
      lines.add(i.category() + " | " + i.label() + " (근거 " + i.evidence().size() + ") | " + eol);
    }
    int n = expected.size();
    String note = "항목 " + stack.items().size() + "개 · EOL·취약 " + stack.flagged().size() + "개";
    return new StackScore(
        new Scorecard.Row("기술 스택(AC-13)", true, n, n - missed.size(), 0, note), missed, lines);
  }

  private static boolean same(CodeNode n, ExpectedSet.StackRow r) {
    var a = n.attributes();
    return r.category().equals(a.get(TechStack.CATEGORY))
        && r.name().equals(a.get(TechStack.NAME))
        && r.version().equals(a.get(TechStack.VERSION));
  }
}
