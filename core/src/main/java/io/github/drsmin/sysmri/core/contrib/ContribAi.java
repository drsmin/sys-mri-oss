package io.github.drsmin.sysmri.core.contrib;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 도우미 찾기(D-154). 기준 키 {@code contrib.ai.tools} = {@code 이름:정규식; 이름:정규식 …}(대소문자 무시, 낱말 경계)로 커밋
 * 작성자 이름·메일과 커밋 메시지의 단서 줄({@code Co-authored-by}·{@code Assisted-by}·{@code Generated-by} 꼬리말,
 * "Generated with/by …"·🤖 줄)을 본다. 단서 줄은 형상 이력 파일에 그대로 남기고({@link #evidence}) 도구 이름은 분석 때 기준으로
 * 정하므로, 기준만 바꿔 다시 분석해도 된다(git 을 다시 부르지 않는다).
 */
final class ContribAi {

  /** 단서 줄: 꼬리말 값 또는 "Generated with …" 줄. */
  private static final Pattern TRAILER =
      Pattern.compile(
          "(?im)^[ \\t]*(?:co-authored-by|assisted-by|generated-by|ai-assisted-by|made-with)[ \\t]*:[ \\t]*(.+?)[ \\t]*$");

  private static final Pattern MARK =
      Pattern.compile(
          "(?im)^[^\\n]*(?:\\bgenerated (?:with|by)\\b|\\bai[- ]assisted\\b|🤖)[^\\n]*$");

  private static final int MAX = 300;

  private final Map<String, Pattern> tools;

  private ContribAi(Map<String, Pattern> tools) {
    this.tools = tools;
  }

  static ContribAi of(ContribConfig cfg) {
    return parse(cfg.aiTools());
  }

  static ContribAi none() {
    return new ContribAi(Map.of());
  }

  /** {@code 이름:정규식; …} 읽기. 틀린 항목은 건너뛴다. */
  static ContribAi parse(String spec) {
    Map<String, Pattern> m = new LinkedHashMap<>();
    if (spec != null) {
      for (String part : spec.split(";")) {
        int c = part.indexOf(':');
        if (c <= 0 || part.substring(c + 1).isBlank()) {
          continue;
        }
        try {
          m.put(
              part.substring(0, c).strip(),
              Pattern.compile(
                  "(?<![a-z0-9])(?:" + part.substring(c + 1).strip() + ")(?![a-z0-9])",
                  Pattern.CASE_INSENSITIVE));
        } catch (java.util.regex.PatternSyntaxException e) {
          // 틀린 정규식은 그 도구만 뺀다
        }
      }
    }
    return new ContribAi(m);
  }

  boolean empty() {
    return tools.isEmpty();
  }

  /** 글에 맞는 첫 도구 이름(없으면 null). */
  String tool(String text) {
    if (text == null || text.isBlank()) {
      return null;
    }
    for (Map.Entry<String, Pattern> e : tools.entrySet()) {
      if (e.getValue().matcher(text).find()) {
        return e.getKey();
      }
    }
    return null;
  }

  /** 작성자 자체가 AI 도우미(에이전트가 직접 커밋)인가. */
  String author(String name, String email) {
    String t = tool(name);
    return t != null ? t : tool(email);
  }

  /** 단서 문자열(" | " 로 이은 것) → 도구 이름들. */
  Set<String> tools(String evidence) {
    Set<String> out = new LinkedHashSet<>();
    if (evidence != null) {
      for (String e : evidence.split(" \\| ")) {
        String t = tool(e);
        if (t != null) {
          out.add(t);
        }
      }
    }
    return out;
  }

  /** 커밋 메시지에서 단서 줄 모으기(없으면 null). 사람 공동 작성자도 담긴다 — 도구인지는 분석 때 가린다. */
  static String evidence(String body) {
    if (body == null || body.isBlank()) {
      return null;
    }
    List<String> out = new ArrayList<>();
    Matcher m = TRAILER.matcher(body);
    while (m.find()) {
      out.add(m.group(1));
    }
    m = MARK.matcher(body);
    while (m.find()) {
      out.add(m.group().strip());
    }
    if (out.isEmpty()) {
      return null;
    }
    String s = String.join(" | ", new LinkedHashSet<>(out)).replaceAll("[\\t\\r\\n]", " ");
    return s.length() > MAX ? s.substring(0, MAX) : s;
  }
}
