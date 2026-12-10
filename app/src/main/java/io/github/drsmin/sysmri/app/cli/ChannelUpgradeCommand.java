package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.agent.ChannelRepair;
import io.github.drsmin.sysmri.agent.ChannelUpgrade;
import io.github.drsmin.sysmri.agent.ChatModelProvider;
import io.github.drsmin.sysmri.agent.CodeGenerator;
import io.github.drsmin.sysmri.agent.DirectoryGenerator;
import io.github.drsmin.sysmri.agent.LlmGenerator;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code sysmri channel-upgrade}(D-049): OpenRewrite 를 돌린 채널 모듈을 Spring Boot 앱으로 바꾼다(D-047 의 손 보정
 * ②③④). 분석 그래프는 필요 없다 — 모듈의 web.xml·pom.xml·XML 빈 정의만 읽는다. {@code --check <판정 명령>} 이면 출력 폴더에서 판정(전후
 * 응답 차등)을 돌리고, 다르면 {@code --generated}·{@code --llm} 생성기가 차이를 보고 고친 파일로 다시 판정한다(D-052).
 */
final class ChannelUpgradeCommand {

  private final PrintStream out;

  ChannelUpgradeCommand(PrintStream out) {
    this.out = out;
  }

  int run(Args a) throws IOException {
    if (a.get("module") == null || a.get("out") == null) {
      throw new CliException("channel-upgrade 는 --module <채널 모듈> 과 --out <새 폴더> 가 필요하다");
    }
    ChannelUpgrade.Result r =
        ChannelUpgrade.upgrade(
            Path.of(a.get("module")), Path.of(a.get("out")), a.get("boot"), a.get("package"));
    out.println("실행 클래스: " + r.application());
    out.println("@ImportResource: " + String.join(", ", r.imported()));
    out.println("DispatcherServlet 매핑: " + String.join(" ", r.mappings()));
    if (!r.jndi().isEmpty()) {
      out.println("JNDI 데이터소스: " + String.join(", ", r.jndi()));
    }
    r.jsonCharset().forEach(x -> out.println("JSON charset 보정: " + x));
    r.notes().forEach(n -> out.println("사람이 볼 것: " + n));
    if (a.get("check") == null) {
      if (a.get("generated") != null || a.get("llm") != null) {
        throw new CliException("--generated·--llm 은 --check <판정 명령> 과 함께 쓴다 — 차이가 있어야 고친다");
      }
      out.println("→ " + r.out() + " (" + ChannelUpgrade.NOTES + ", mvn package 후 전후 응답 차등)");
      return 0;
    }
    ChannelRepair.Result fix =
        ChannelRepair.run(r, a.get("check"), generator(a, r.out()), a.intValue("max-attempts", 3));
    for (ChannelRepair.Check c : fix.checks()) {
      out.println(
          (c.n() == 0 ? "판정(틀 그대로)" : "판정(시도 " + c.n() + ", 덮어 씀 " + c.changed().size() + ")")
              + ": 같음 "
              + c.same().size()
              + " · 다름 "
              + c.different().size()
              + (c.different().isEmpty() ? "" : " " + c.different())
              + (c.exitCode() == 0 ? "" : " · 종료 코드 " + c.exitCode()));
    }
    out.println("결과: " + ChannelRepair.label(fix.status()) + " → " + fix.report());
    return fix.status() == ChannelRepair.Status.PASSED ? 0 : 2;
  }

  /**
   * 보정 생성기: {@code --generated} 녹화 폴더 또는 {@code --llm} 어댑터(응답은 {@code sysmri-repair/llm} 에 녹화). 없으면
   * 판정만.
   */
  private static CodeGenerator generator(Args a, Path out) {
    if (a.get("generated") != null && a.get("llm") != null) {
      throw new CliException("--generated 와 --llm 중 하나만 준다");
    }
    if (a.get("generated") != null) {
      return new DirectoryGenerator(Path.of(a.get("generated")));
    }
    if (a.get("llm") == null) {
      return null;
    }
    Map<String, String> settings = new LinkedHashMap<>();
    for (String k : List.of("model", "effort", "max-tokens", "fallbacks")) {
      if (a.get("llm-" + k) != null) {
        settings.put(k, a.get("llm-" + k));
      }
    }
    try {
      return new LlmGenerator(
          ChatModelProvider.open(a.get("llm"), settings),
          out.resolve(ChannelRepair.DIR).resolve("llm"),
          ChannelRepair.SYSTEM);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }
}
