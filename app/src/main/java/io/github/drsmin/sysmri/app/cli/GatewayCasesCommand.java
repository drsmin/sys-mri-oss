package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.agent.GatewayCases;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * {@code sysmri gateway-cases}(D-055): 게이트웨이 업그레이드 판정({@code compare.sh})에 쓸 거래 사례를 거래 표·그래프에서 뽑는다.
 * 값은 특성 케이스와 같은 규칙(시드 값·키 하나씩 바꾸기·업무 케이스 파일).
 */
final class GatewayCasesCommand {

  private final PrintStream out;
  private final PatternCommands.GraphLoader loader;

  GatewayCasesCommand(PrintStream out, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.loader = loader;
  }

  int run(Args a) throws IOException {
    if (a.get("src") == null) {
      throw new CliException("gateway-cases 는 --src <분석 루트> 가 필요하다(백엔드 원문을 읽는다)");
    }
    Path root = Path.of(a.get("src"));
    String module = a.get("module");
    Path db =
        a.get("db-dir") != null
            ? Path.of(a.get("db-dir"))
            : root.resolve(module == null ? "" : module).resolve("db");
    if (!Files.isDirectory(db)) {
      throw new CliException("스키마·시드 폴더가 없다: " + db + " (--db-dir)");
    }
    GatewayCases.Result r = GatewayCases.of(loader.load(a), root, module, db);
    String text = GatewayCases.text(r);
    if (a.get("out") == null) {
      out.print(text);
      return 0;
    }
    Path file = Path.of(a.get("out"));
    if (file.getParent() != null) {
      Files.createDirectories(file.getParent());
    }
    Files.writeString(file, text, StandardCharsets.UTF_8);
    out.println("거래 " + r.routes().size() + "개 · 사례 " + r.caseCount() + "개 → " + file);
    r.notes().forEach(n -> out.println("알림: " + n));
    return 0;
  }
}
