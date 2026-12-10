package io.github.drsmin.sysmri.agent;

/**
 * 생성기에 주는 것.
 *
 * @param attempt 시도 번호(1부터)
 * @param brief 브리프(markdown): 거래 흐름·원본 소스·SQL·테이블·대상 규칙·특성 케이스
 * @param feedback 지난 시도의 컴파일 오류·불일치 케이스. 첫 시도면 빈 문자열
 */
public record GenerationRequest(int attempt, String brief, String feedback) {}
