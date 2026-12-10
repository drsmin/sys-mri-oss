package io.github.drsmin.sysmri.core.pattern;

/**
 * 관측한 단계 하나: 경로 위 노드(역할) 또는 엣지(커넥터).
 *
 * @param stage 역할 이름 또는 {@code {커넥터}}
 * @param ref 노드 id, 커넥터면 엣지 출발 노드 id
 * @param location 근거 위치(파일:줄)
 * @param basis 판정 근거(어떤 규칙이 맞았나)
 */
public record Step(String stage, String ref, String location, String basis) {}
