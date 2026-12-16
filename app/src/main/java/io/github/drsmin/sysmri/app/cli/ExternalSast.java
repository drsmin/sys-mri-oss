package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.security.Sast;
import io.github.drsmin.sysmri.core.security.SastImport;
import io.github.drsmin.sysmri.core.security.SastOverlay;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 외부 정적 분석 도구 결과 합치기(D-144). {@code --sarif <파일|폴더,…>}(SARIF·SonarQube JSON·sysmri-ext/1 CSV)와
 * {@code --spotbugs auto|<클래스 폴더·jar,…>}(묶어 둔 SpotBugs + FindSecBugs 를 따로 띄워 SARIF 를 받음)를 그래프에 얹는다.
 * 그래프를 만드는 자리(analyze·--src·--db)에서 한 번 부르면 결과서·웹·MCP·sast·fix-plan 이 같은 소견을 본다.
 */
final class ExternalSast {

  /** 받는 옵션. */
  static final Set<String> OPTIONS =
      Set.of("tool", "sarif", "spotbugs", "spotbugs-aux", "spotbugs-out", "spotbugs-effort");

  private ExternalSast() {}

  /** 스냅샷에 얹을 때 원문 루트({@code --root}, 없으면 null — --spotbugs auto 가 클래스를 찾는 곳). */
  static Path root(Args a) {
    return a.get("root") == null ? null : Path.of(a.get("root"));
  }

  /** 옵션이 없으면 그대로. */
  static CodeGraph apply(CodeGraph g, Args a, PrintStream err, Path root) throws IOException {
    if (a.get("sarif") == null && a.get("spotbugs") == null) {
      return g;
    }
    List<SastImport.Batch> batches = new ArrayList<>();
    if (a.get("sarif") != null) {
      for (Path p : files(a.get("sarif"))) {
        try {
          batches.addAll(SastImport.read(p.toString(), text(p)));
        } catch (IllegalArgumentException e) {
          throw new CliException("--sarif " + p + ": " + e.getMessage());
        }
      }
    }
    if (a.get("spotbugs") != null) {
      Path sarif = new SpotBugsRunner(err).run(a, root);
      batches.addAll(SastImport.read(sarif.toString(), text(sarif)));
    }
    for (SastImport.Batch b : batches) {
      err.println(
          "외부 도구 "
              + b.tool()
              + (b.version().isEmpty() ? "" : " " + b.version())
              + ": 결과 "
              + b.total()
              + " → 보안 소견 "
              + b.results().size()
              + (b.skipped() > 0 ? " · 보안 아님 " + b.skipped() : "")
              + (b.suppressed() > 0 ? " · 억제 " + b.suppressed() : "")
              + " ("
              + Path.of(b.source()).getFileName()
              + ")");
    }
    return SastOverlay.apply(g, batches);
  }

  /** 한 줄 요약: "SpotBugs 12(겹침 3·도구만 9)". */
  static String summary(Sast s) {
    return s.tools().stream()
        .map(
            t ->
                io.github.drsmin.sysmri.core.text.Tr.f(
                    "{0} {1}(겹침 {2}·도구만 {3}{4})",
                    t.name(),
                    t.kept(),
                    t.overlap(),
                    t.only(),
                    t.unplaced() > 0
                        ? io.github.drsmin.sysmri.core.text.Tr.f("·경로 못 찾음 {0}", t.unplaced())
                        : ""))
        .collect(Collectors.joining(", "));
  }

  /** 쉼표로 나눈 파일·폴더 → 파일(폴더는 바로 아래 .sarif·.json·.csv). */
  static List<Path> files(String spec) throws IOException {
    List<Path> out = new ArrayList<>();
    for (String s : spec.split(",")) {
      if (s.isBlank()) {
        continue;
      }
      Path p = Path.of(s.trim());
      if (Files.isDirectory(p)) {
        try (Stream<Path> in = Files.list(p)) {
          in.filter(Files::isRegularFile)
              .filter(
                  f -> {
                    String n = f.getFileName().toString().toLowerCase(Locale.ROOT);
                    return n.endsWith(".sarif") || n.endsWith(".json") || n.endsWith(".csv");
                  })
              .sorted()
              .forEach(out::add);
        }
      } else if (Files.isRegularFile(p)) {
        out.add(p);
      } else {
        throw new CliException("--sarif 파일이 없다: " + p);
      }
    }
    if (out.isEmpty()) {
      throw new CliException("--sarif 에서 읽을 파일(.sarif·.json·.csv)이 없다: " + spec);
    }
    return out;
  }

  /** UTF-8, 아니면 MS949(엑셀에서 저장한 CSV). */
  static String text(Path p) throws IOException {
    byte[] b = Files.readAllBytes(p);
    try {
      return StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(b))
          .toString();
    } catch (CharacterCodingException e) {
      return new String(b, Charset.forName("x-windows-949"));
    }
  }
}
