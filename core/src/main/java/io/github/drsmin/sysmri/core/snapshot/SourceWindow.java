package io.github.drsmin.sysmri.core.snapshot;

import io.github.drsmin.sysmri.core.analysis.SourceText;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 분석 루트 안의 원문 조각(FR-34). 루트 밖 경로({@code ..}·절대 경로·심볼릭 링크)는 거절한다(FR-44). MCP {@code get_source} 와 웹
 * 원문 보기가 함께 쓴다(FR-45, D-023).
 */
public final class SourceWindow {

  /** 한 번에 돌려주는 원문 최대 줄 수(요구사항 §6). */
  public static final int MAX_LINES = 200;

  private static final Pattern LOCATION = Pattern.compile("^(.*?):(\\d+)(?::\\d+)?$");

  private final Path root;

  SourceWindow(Path root) {
    this.root = root;
  }

  /**
   * {@code location}(파일:줄) 둘레 줄. 결과 키: file·line·from·to·totalLines·text(줄 번호 붙음, 가리킨 줄은 {@code
   * >}).
   *
   * @param contextLines 위아래로 보일 줄 수
   */
  public Map<String, Object> around(String location, int contextLines) {
    Matcher m = LOCATION.matcher(location);
    String file = m.matches() ? m.group(1) : location;
    int line = m.matches() ? Integer.parseInt(m.group(2)) : 1;
    List<String> lines = read(inside(file));
    int from = Math.max(1, line - contextLines);
    int to = Math.min(lines.size(), Math.min(line + contextLines, from + MAX_LINES - 1));
    StringBuilder text = new StringBuilder();
    for (int i = from; i <= to; i++) {
      text.append(String.format("%5d%s %s%n", i, i == line ? ">" : ":", lines.get(i - 1)));
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("file", file);
    out.put("line", line);
    out.put("from", from);
    out.put("to", to);
    out.put("totalLines", lines.size());
    out.put("text", text.toString());
    return out;
  }

  /** 분석 루트 안의 실제 파일. 밖이면 거절. */
  private Path inside(String file) {
    Path real;
    Path p;
    try {
      real = root.toRealPath();
      p = real.resolve(file).normalize();
      if (!p.startsWith(real)) {
        throw outside(file);
      }
      if (!Files.isRegularFile(p)) {
        throw new IllegalArgumentException("파일이 없다: " + file);
      }
      p = p.toRealPath();
    } catch (IOException e) {
      throw new IllegalArgumentException("파일을 열 수 없다: " + file + " (" + e.getMessage() + ")", e);
    }
    if (!p.startsWith(real)) {
      throw outside(file);
    }
    return p;
  }

  private static IllegalArgumentException outside(String file) {
    return new IllegalArgumentException("분석 루트 밖 경로는 열지 않는다: " + file);
  }

  private static List<String> read(Path p) {
    try {
      return SourceText.decode(Files.readAllBytes(p)).lines().toList();
    } catch (IOException e) {
      throw new IllegalArgumentException("파일을 읽을 수 없다: " + p.getFileName(), e);
    }
  }
}
