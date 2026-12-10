package io.github.drsmin.sysmri.core.pattern;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 패턴 단계 하나. 이름이 {@code {TX}} 처럼 중괄호면 노드가 아니라 엣지(채널→백엔드 연결 방식)다.
 *
 * @param name 역할 이름 또는 {@code {커넥터}}
 * @param optional 생략해도 되는 단계(규칙 파일에서 이름 뒤 {@code ?})
 */
public record Stage(String name, boolean optional) {

  /** 커넥터(엣지) 단계인가. */
  public boolean connector() {
    return name.startsWith("{") && name.endsWith("}");
  }

  /** {@code "SCREEN_JSP > CH_CONTROLLER > {TX} > SERVICE? > DAO"} 를 읽는다. */
  public static List<Stage> parseAll(String text) {
    List<Stage> out = new ArrayList<>();
    for (String raw : text.split(">")) {
      String s = raw.trim();
      if (s.isEmpty()) {
        throw new IllegalArgumentException("빈 단계: " + text);
      }
      boolean opt = s.endsWith("?");
      out.add(new Stage(opt ? s.substring(0, s.length() - 1).trim() : s, opt));
    }
    return out;
  }

  /** 규칙 파일 표기로 되돌린다. */
  public static String format(List<Stage> stages) {
    return stages.stream()
        .map(s -> s.optional() ? s.name() + "?" : s.name())
        .collect(Collectors.joining(" > "));
  }
}
