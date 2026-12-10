package io.github.drsmin.sysmri.core.fix;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 판단 파일(D-125): 코드 에이전트·사람이 보고한 {@code ID: 오탐 — 이유} 줄을 그대로 모은 것. 다음 분석이 {@code --decisions} 로 받아 그
 * 작업을 "판단 끝남" 으로 내린다(소견은 지우지 않는다 — 결과서·다른 명령에는 그대로 나온다).
 */
public final class FixDecisions {

  /** 받는 판단. 해소·고침은 다시 분석이 정하므로 받지 않는다. */
  public static final String KINDS = "오탐|사람 확인 필요|못 고침|받아들임";

  private static final Pattern LINE =
      Pattern.compile(
          "^\\s*(?:[-*]\\s*)?(?:\\[[ xX]]\\s*)?`?([a-z]+-[A-Za-z0-9_.\\-]+?)`?\\s*[:：]\\s*("
              + KINDS
              + ")\\s*(?:[—–-]+\\s*(.*))?$");

  private FixDecisions() {}

  /** ID → "판단 — 이유". 빈 줄·{@code #} 줄·모양이 다른 줄(보고의 다른 문장)은 건너뛴다. */
  public static Map<String, String> parse(String text) {
    Map<String, String> out = new LinkedHashMap<>();
    for (String line : text.split("\\R")) {
      if (line.isBlank() || line.strip().startsWith("#")) {
        continue;
      }
      Matcher m = LINE.matcher(line);
      if (m.matches()) {
        String why = m.group(3) == null ? "" : m.group(3).strip();
        out.put(m.group(1), m.group(2) + (why.isEmpty() ? "" : " — " + why));
      }
    }
    return out;
  }
}
