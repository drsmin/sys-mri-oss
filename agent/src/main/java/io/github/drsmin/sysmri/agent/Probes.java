package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 실행기 원문(자원 {@code *.java.txt})을 컴파일할 폴더에 쓴다. */
final class Probes {

  private Probes() {}

  static Path write(String simpleName, Path dir) throws IOException {
    String text;
    try (InputStream in = Probes.class.getResourceAsStream(simpleName + ".java.txt")) {
      if (in == null) {
        throw new UncheckedIOException(new IOException("실행기 자원이 없다: " + simpleName));
      }
      text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
    Path f = dir.resolve("sysmri/probe/" + simpleName + ".java");
    Files.createDirectories(f.getParent());
    Files.writeString(f, text, StandardCharsets.UTF_8);
    return f;
  }
}
