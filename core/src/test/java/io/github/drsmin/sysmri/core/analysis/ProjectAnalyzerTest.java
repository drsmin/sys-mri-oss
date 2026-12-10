package io.github.drsmin.sysmri.core.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectAnalyzerTest {

  /** 한 줄 = 노드 하나, {@code ->x} 줄 = x 로 가는 엣지. "boom" 이 있으면 실패. */
  static final class LineAnalyzer implements LanguageAnalyzer {
    final Set<String> threads = ConcurrentHashMap.newKeySet();

    @Override
    public String id() {
      return "t";
    }

    @Override
    public boolean supports(Path file) {
      return file.toString().endsWith(".t");
    }

    @Override
    public Pipeline<SourceFile> pipeline() {
      return new Pipeline<>() {
        @Override
        public SourceFile parse(SourceFile file) {
          threads.add(Thread.currentThread().isVirtual() ? "virtual" : "platform");
          if (file.content().contains("boom")) {
            throw new IllegalArgumentException("문법 오류");
          }
          return file;
        }

        @Override
        public Result link(List<SourceFile> files) {
          List<CodeNode> nodes = new ArrayList<>();
          List<CodeEdge> edges = new ArrayList<>();
          for (SourceFile f : files) {
            String id = "t:" + f.path();
            nodes.add(new CodeNode(id, NodeKind.FUNCTION, "t", f.path(), f.location(1), Map.of()));
            for (String line : f.content().lines().toList()) {
              if (line.startsWith("->")) {
                edges.add(new CodeEdge(id, "t:" + line.substring(2), EdgeKind.CALLS));
              }
            }
          }
          return new Result(nodes, edges);
        }
      };
    }
  }

  @Test
  void 파일마다_가상_스레드로_해석하고_마지막에_잇는다(@TempDir Path root) throws IOException {
    Files.createDirectories(root.resolve("a/build"));
    Files.writeString(root.resolve("a/x.t"), "->a/y.t\n->missing.t");
    Files.writeString(root.resolve("a/y.t"), "");
    Files.writeString(root.resolve("a/bad.t"), "boom");
    Files.writeString(root.resolve("a/build/skip.t"), "");
    Files.writeString(root.resolve("readme.md"), "");
    LineAnalyzer analyzer = new LineAnalyzer();

    AnalysisReport report = new ProjectAnalyzer(List.of(analyzer)).analyze(root);

    assertThat(analyzer.threads).containsExactly("virtual");
    assertThat(report.filesSeen()).isEqualTo(4);
    assertThat(report.filesAnalyzed()).isEqualTo(3);
    assertThat(report.failures()).extracting(FileFailure::path).containsExactly("a/bad.t");
    assertThat(report.graph().nodes()).containsOnlyKeys("t:a/x.t", "t:a/y.t");
    assertThat(report.graph().edges()).extracting(CodeEdge::to).containsExactly("t:a/y.t");
    assertThat(report.danglingEdges()).isEqualTo(1);
  }

  @Test
  void vendor_아래_소스는_빼고_jar_는_남긴다(@TempDir Path root) throws IOException { // D-126
    Files.createDirectories(root.resolve("vendor/skills/docx"));
    Files.writeString(root.resolve("vendor/skills/docx/comment.py"), "x = 1");
    Files.writeString(root.resolve("vendor/skills/docx/lib.jar"), "");
    Files.writeString(root.resolve("a.t"), "");

    AnalysisReport report = new ProjectAnalyzer(List.of(new LineAnalyzer())).analyze(root);

    assertThat(report.filesSeen()).isEqualTo(2); // a.t·lib.jar
  }

  @Test
  void UTF_8_이_아니면_MS949_로_읽는다() {
    String korean = "// 계좌 조회";
    Charset ms949 = Charset.forName("x-windows-949");
    assertThat(SourceText.decode(korean.getBytes(ms949))).isEqualTo(korean);
    assertThat(SourceText.decode(korean.getBytes(StandardCharsets.UTF_8))).isEqualTo(korean);
  }
}
