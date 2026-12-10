package io.github.drsmin.sysmri.core.vuln;

/**
 * 좌표·버전 하나에 맞은 공지 하나(D-066).
 *
 * @param advisory 공지
 * @param coord 맞춘 좌표({@code Maven:g:a}·{@code npm:x})
 * @param version 맞춘 버전
 * @param fixed 이 버전에서 가장 가까운 고친 버전(없으면 빈 값)
 * @param exact 좌표가 정확히 맞았나(거짓 = group 없이 artifactId 만으로 추정)
 */
public record VulnMatch(
    Advisory advisory, String coord, String version, String fixed, boolean exact) {}
