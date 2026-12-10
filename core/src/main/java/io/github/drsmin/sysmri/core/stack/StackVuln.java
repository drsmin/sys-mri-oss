package io.github.drsmin.sysmri.core.stack;

import io.github.drsmin.sysmri.core.vuln.VulnExceptions;
import io.github.drsmin.sysmri.core.vuln.VulnMatch;

/**
 * 스택 근거 하나에 맞은 취약점 공지 하나(D-066).
 *
 * @param category 스택 분류
 * @param name 스택 이름
 * @param match 번들과 맞은 것(좌표·버전·고친 버전·정확도)
 * @param location 근거 파일:줄
 * @param nodeId 스택 노드 id
 * @param exception 붙은 예외(D-070, 없으면 null). 유효하면 가려지고, 만료면 다시 보이며 만료 사실을 단다
 */
public record StackVuln(
    String category,
    String name,
    VulnMatch match,
    String location,
    String nodeId,
    VulnExceptions.Applied exception) {

  /** 예외 없는 근거. */
  public StackVuln(String category, String name, VulnMatch match, String location, String nodeId) {
    this(category, name, match, location, nodeId, null);
  }

  /** 유효한 예외로 가려졌나. */
  public boolean excepted() {
    return exception != null && exception.active();
  }
}
