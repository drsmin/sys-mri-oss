package io.github.drsmin.sysmri.core.stack;

import java.util.List;

/**
 * 같은 분류·이름의 근거를 묶은 기술 스택 항목.
 *
 * @param category 분류(예 {@code LANGUAGE}·{@code FRAMEWORK}·{@code DBMS})
 * @param name 이름(예 {@code Spring Framework})
 * @param versions 근거에 나온 버전(모름 {@code -} 은 뺀다, 정렬)
 * @param evidence 근거(위치 순)
 * @param eol 버전별 EOL·취약 판정(목록에 있는 것만, 번들 취약점은 버전마다 한 줄로 요약해 더한다)
 * @param vulns 오프라인 취약점 번들과 맞은 공지(D-066, 심각도 높은 순)
 */
public record StackItem(
    String category,
    String name,
    List<String> versions,
    List<StackEvidence> evidence,
    List<EolStatus> eol,
    List<StackVuln> vulns) {

  public StackItem {
    versions = List.copyOf(versions);
    evidence = List.copyOf(evidence);
    eol = List.copyOf(eol);
    vulns = List.copyOf(vulns);
  }

  /** {@code 이름 버전,버전} — 요약 한 줄. */
  public String label() {
    return versions.isEmpty() ? name : name + " " + String.join(", ", versions);
  }
}
