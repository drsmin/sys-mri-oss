package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.agent.PortAdapters;
import io.github.drsmin.sysmri.agent.UnsupportedTransactionException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * {@code sysmri adapt <포트>}(D-044): 모은 프로젝트(D-043)의 외부 연동 포트에 원본 어댑터(SMS 발송·대외계 실명확인 등)를 옮겨 붙인다. 원본
 * 구현과 새 어댑터를 같은 인자로 불러 견주고, 통과하면 어댑터·JUnit 테스트를 프로젝트에 넣는다. 분석 그래프는 필요 없다 — 원본 모듈은 {@code --src} 에서
 * 포트 원문으로 찾는다.
 */
final class AdaptCommand {

  private final PrintStream out;

  AdaptCommand(PrintStream out) {
    this.out = out;
  }

  int run(Args a) throws IOException {
    if (a.positional.isEmpty()
        || a.get("project") == null
        || a.get("src") == null
        || a.get("out") == null
        || (a.get("generated") == null) == (a.get("llm") == null)) {
      throw new CliException(
          "adapt 는 <포트 이름> --project <모은 프로젝트> --src <원본 루트> --out <산출물> 와, --generated <폴더> 또는 --llm <어댑터> 가 필요하다");
    }
    Path o = Path.of(a.get("out"));
    PortAdapters.Options opts =
        new PortAdapters.Options(
            Path.of(a.get("project")),
            a.positional.get(0),
            Path.of(a.get("src")),
            o,
            ModernizeCommand.classpath(a, "legacy-cp"),
            ModernizeCommand.classpath(a, "target-cp"),
            a.get("junit-cp") == null ? List.of() : ModernizeCommand.classpath(a, "junit-cp"),
            a.get("impl"),
            a.get("max-attempts") == null ? 3 : Integer.parseInt(a.get("max-attempts")));
    try {
      PortAdapters.Report r = PortAdapters.run(opts, ModernizeCommand.generator(a, o));
      out.print(Files.readString(r.out().resolve("report.md"), StandardCharsets.UTF_8));
      out.println("\n산출물: " + r.out());
      return r.passed() && r.junitPassed() ? 0 : 1;
    } catch (UnsupportedTransactionException e) {
      throw new CliException(e.getMessage());
    }
  }
}
