package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.agent.ChannelRequests;
import java.io.IOException;
import java.io.PrintStream;
import java.io.Reader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * {@code sysmri channel-requests}(D-053): 채널 업그레이드 판정({@code compare.sh})에 쓸 화면 요청 목록을 분석 그래프에서
 * 뽑는다. 값 표는 properties(UTF-8, 파라미터 이름 = 값).
 */
final class ChannelRequestsCommand {

  private final PrintStream out;
  private final PatternCommands.GraphLoader loader;

  ChannelRequestsCommand(PrintStream out, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.loader = loader;
  }

  int run(Args a) throws IOException {
    Map<String, String> values = new LinkedHashMap<>();
    if (a.get("values") != null) {
      Properties p = new Properties();
      try (Reader r = Files.newBufferedReader(Path.of(a.get("values")), StandardCharsets.UTF_8)) {
        p.load(r);
      }
      p.stringPropertyNames().forEach(k -> values.put(k, p.getProperty(k)));
    }
    Charset cs = Charset.forName(a.get("charset") == null ? "UTF-8" : a.get("charset"));
    ChannelRequests.Result r = ChannelRequests.of(loader.load(a), a.get("module"), values, cs);
    String tsv = ChannelRequests.tsv(r);
    if (a.get("out") == null) {
      out.print(tsv);
      return 0;
    }
    Path file = Path.of(a.get("out"));
    if (file.getParent() != null) {
      Files.createDirectories(file.getParent());
    }
    Files.writeString(file, tsv, StandardCharsets.UTF_8);
    out.println("요청 " + r.requests().size() + "개 → " + file);
    r.notes().forEach(n -> out.println("알림: " + n));
    return 0;
  }
}
