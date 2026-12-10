package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 폴더에 이미 있는 코드를 생성 결과로 쓴다: 시도 n 은 {@code <dir>/attempt-n/}, 그 폴더가 없고 첫 시도면 {@code <dir>} 자체. 사람·외부
 * 에이전트(예: MCP 로 그래프를 읽은 Claude Code)가 브리프를 보고 쓴 코드를 같은 기준으로 검증하거나, 녹화한 LLM 응답을 다시 돌릴 때 쓴다. 폐쇄망
 * 기본(LLM 꺼짐, Q-2)에서도 에이전트가 돈다.
 */
public final class DirectoryGenerator implements CodeGenerator {

  private final Path dir;

  public DirectoryGenerator(Path dir) {
    this.dir = dir;
  }

  @Override
  public Optional<GeneratedCode> generate(GenerationRequest request) throws IOException {
    Path attempt = dir.resolve("attempt-" + request.attempt());
    Path from = Files.isDirectory(attempt) ? attempt : request.attempt() == 1 ? dir : null;
    if (from == null || !Files.isDirectory(from)) {
      return Optional.empty();
    }
    Map<String, String> files = new LinkedHashMap<>();
    try (Stream<Path> s = Files.walk(from)) {
      for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
        String rel = from.relativize(p).toString().replace('\\', '/');
        if (!rel.startsWith("attempt-")) {
          files.put(rel, Files.readString(p, StandardCharsets.UTF_8));
        }
      }
    }
    return Optional.of(new GeneratedCode(files, "폴더 " + from.getFileName()));
  }

  @Override
  public String name() {
    return "directory:" + dir.getFileName();
  }
}
