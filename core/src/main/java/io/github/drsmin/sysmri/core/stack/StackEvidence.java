package io.github.drsmin.sysmri.core.stack;

/**
 * 기술 스택 근거 하나 = 그래프의 스택 노드 하나(FR-90~93).
 *
 * @param version 이 근거가 말하는 버전({@code -} = 모름)
 * @param location 근거 파일:줄
 * @param snippet 그 줄 원문(잘라 둔 것)
 * @param basis 근거 종류(예 {@code pom}·{@code jar}·{@code properties}·{@code dialect}·{@code syntax})
 * @param nodeId 스택 노드 id
 * @param coords 패키지 좌표(D-066, {@code Maven:g:a}·{@code npm:x}, 없으면 빈 목록)
 * @param sha1 jar 의 SHA-1(D-069, jar 근거만, 없으면 빈 값)
 */
public record StackEvidence(
    String version,
    String location,
    String snippet,
    String basis,
    String nodeId,
    java.util.List<String> coords,
    String sha1) {

  public StackEvidence {
    coords = java.util.List.copyOf(coords);
    sha1 = sha1 == null ? "" : sha1;
  }

  /** groupId 없이 artifactId 만 아는 좌표가 있나({@code Maven::a}). 해시 대응표로 풀 대상. */
  public boolean guessed() {
    return coords.stream().anyMatch(c -> c.startsWith("Maven::"));
  }
}
