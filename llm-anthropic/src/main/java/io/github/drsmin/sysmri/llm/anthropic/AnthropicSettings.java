package io.github.drsmin.sysmri.llm.anthropic;

import java.util.Map;
import java.util.Set;

/**
 * 어댑터 설정. 키는 여기 없다 — SDK 가 환경({@code ANTHROPIC_API_KEY}·{@code ANTHROPIC_BASE_URL}·{@code ant auth
 * login} 프로필)에서 읽는다.
 *
 * @param model 모델 id(기본 {@value #DEFAULT_MODEL})
 * @param effort 사고 깊이 {@code low}·{@code medium}·{@code high}·{@code xhigh}·{@code max}(기본 {@code
 *     high} — 코드 생성은 깊이가 값을 한다)
 * @param maxTokens 응답 출력 상한(기본 64000, 스트리밍이라 시간 제한 걱정 없음)
 * @param fallbacks 안전 판단 거절 시 서버 측 대체 모델(기본 켬). 베타를 모르는 게이트웨이면 끈다
 */
public record AnthropicSettings(String model, String effort, long maxTokens, boolean fallbacks) {

  public static final String DEFAULT_MODEL = "claude-opus-5-5";
  static final Set<String> EFFORTS = Set.of("low", "medium", "high", "xhigh", "max");

  public AnthropicSettings {
    if (!EFFORTS.contains(effort)) {
      throw new IllegalArgumentException("effort 는 " + EFFORTS + " 중 하나: " + effort);
    }
    if (maxTokens < 1) {
      throw new IllegalArgumentException("max-tokens 는 1 이상: " + maxTokens);
    }
  }

  /**
   * {@code model}·{@code effort}·{@code max-tokens}·{@code fallbacks}({@code on}·{@code off}). 빠진
   * 것은 기본값.
   */
  public static AnthropicSettings of(Map<String, String> s) {
    String fb = s.getOrDefault("fallbacks", "on");
    if (!fb.equals("on") && !fb.equals("off")) {
      throw new IllegalArgumentException("fallbacks 는 on 또는 off: " + fb);
    }
    return new AnthropicSettings(
        s.getOrDefault("model", DEFAULT_MODEL),
        s.getOrDefault("effort", "high"),
        Long.parseLong(s.getOrDefault("max-tokens", "64000")),
        fb.equals("on"));
  }
}
