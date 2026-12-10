package io.github.drsmin.sysmri.agent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LLM 응답의 {@code <file path="…">…</file>} 묶음(브리프 생성 규칙)을 파일로 푼다. 블록 안을 마크다운 코드 울타리로 한 번 더 감쌌으면 벗긴다.
 * 경로는 생성 프로젝트 안의 상대 경로만 받는다 — 절대 경로·{@code ..} 는 거절한다(응답을 믿지 않는다).
 */
public final class FileBlocks {

  private static final Pattern BLOCK =
      Pattern.compile("<file\\s+path\\s*=\\s*\"([^\"]+)\"\\s*>(.*?)</file>", Pattern.DOTALL);
  private static final Pattern FENCE =
      Pattern.compile("\\A\\s*```[\\w.+-]*[ \\t]*\\R(.*?)\\R?```\\s*\\z", Pattern.DOTALL);

  private FileBlocks() {}

  /**
   * @return 경로 → 내용(응답 순서, 같은 경로가 또 나오면 뒤의 것)
   * @throws IllegalArgumentException 경로가 프로젝트 밖을 가리킨다
   */
  public static Map<String, String> parse(String reply) {
    Map<String, String> out = new LinkedHashMap<>();
    Matcher m = BLOCK.matcher(reply);
    while (m.find()) {
      String path = m.group(1).strip().replace('\\', '/');
      if (path.startsWith("/")
          || path.matches("^[A-Za-z]:.*")
          || ("/" + path + "/").contains("/../")) {
        throw new IllegalArgumentException("생성 파일 경로는 프로젝트 안 상대 경로여야 한다: " + path);
      }
      out.put(path, body(m.group(2)));
    }
    return out;
  }

  private static String body(String raw) {
    Matcher f = FENCE.matcher(raw);
    String s = f.matches() ? f.group(1) : raw;
    s = s.replaceFirst("\\A\\R", "");
    return s.endsWith("\n") ? s : s + "\n";
  }
}
