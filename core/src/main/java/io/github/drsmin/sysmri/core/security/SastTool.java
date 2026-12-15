package io.github.drsmin.sysmri.core.security;

/**
 * 외부 도구 하나의 가져온 결과 요약(D-144).
 *
 * @param name 도구 이름(SARIF driver·SonarQube·CSV tool 칸)
 * @param version 판(모르면 빈 문자열)
 * @param source 읽은 파일 이름들
 * @param total 파일에 든 결과 수
 * @param kept 보안 소견으로 얹은 수
 * @param skipped 보안과 상관없어 버린 수(코드 냄새·버그)
 * @param suppressed 도구에서 억제·해결 처리돼 버린 수
 * @param unplaced 파일 경로를 그래프에서 못 찾은 수(그대로 싣는다)
 * @param overlap sys-mri 규칙 소견과 같은 곳·같은 규칙이라 합친 수
 * @param only 이 도구만 낸 소견 수(sys-mri 규칙이 못 잡은 것)
 */
public record SastTool(
    String name,
    String version,
    String source,
    int total,
    int kept,
    int skipped,
    int suppressed,
    int unplaced,
    int overlap,
    int only) {}
