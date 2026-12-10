package io.github.drsmin.sysmri.core.stack;

/**
 * 버전 하나에 맞은 EOL·취약 목록 줄(FR-94).
 *
 * @param version 판정한 버전
 * @param status {@code EOL}(지원 종료)·{@code VULNERABLE}(알려진 취약)·{@code LEGACY}(구식, 대체 권장)
 * @param since 그 상태가 된 때(모르면 {@code -})
 * @param note 이유·대체 버전
 */
public record EolStatus(String version, String status, String since, String note) {}
