package io.github.drsmin.sysmri.core.analysis;

/**
 * 해석에 실패한 파일.
 *
 * @param path 루트 기준 상대 경로
 * @param reason 예외 종류와 메시지
 */
public record FileFailure(String path, String reason) {}
