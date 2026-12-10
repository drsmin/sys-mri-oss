package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * 원본 메시지 묶음을 새 코드 자원으로 그대로 옮긴다(D-095). 문구는 코드가 아니라 데이터다 — 생성기가 옮겨 적으면 키를 지어내거나 글자를 깨뜨린다(실제 시험에서 영어
 * 묶음에 원본에 없는 키를 더해 로캘 대체가 달라졌다). XML 속성 파일은 Boot 기본 {@code MessageSource} 가 읽는 UTF-8 {@code
 * .properties} 로 바꾼다.
 */
final class ApiMessages {

  private ApiMessages() {}

  /** {@code to} 아래 생성기가 쓴 {@code message*} 묶음을 지우고 원본 묶음을 같은 상대 경로에 쓴다. 옮긴 파일 수. */
  static int copy(Path from, List<Path> files, Path to) throws IOException {
    if (files.isEmpty()) {
      return 0;
    }
    if (Files.isDirectory(to)) {
      try (Stream<Path> st = Files.walk(to)) {
        for (Path p : st.filter(Files::isRegularFile).toList()) {
          String name = p.getFileName().toString();
          if (name.startsWith("message") && name.matches(".*\\.(properties|xml)")) {
            Files.delete(p);
          }
        }
      }
    }
    for (Path f : files) {
      String rel = from.relativize(f).toString().replace('\\', '/');
      Path out = to.resolve(rel.replaceAll("\\.xml$", ".properties"));
      Files.createDirectories(out.getParent());
      Files.writeString(out, properties(f), StandardCharsets.UTF_8);
    }
    return files.size();
  }

  /** 키 순서대로 UTF-8 원문(한글을 {@code \\u} 로 바꾸지 않는다). */
  static String properties(Path f) throws IOException {
    Properties p = new Properties();
    if (f.toString().endsWith(".xml")) {
      try (InputStream in = Files.newInputStream(f)) {
        p.loadFromXML(in);
      }
    } else {
      p.load(Files.newBufferedReader(f, StandardCharsets.UTF_8));
    }
    StringBuilder sb = new StringBuilder("# SYS-MRI: 원본 ").append(f.getFileName()).append(" 그대로\n");
    for (var e : new TreeMap<>(p).entrySet()) {
      sb.append(escape(String.valueOf(e.getKey()), true))
          .append('=')
          .append(escape(String.valueOf(e.getValue()), false))
          .append('\n');
    }
    return sb.toString();
  }

  private static String escape(String s, boolean key) {
    StringWriter w = new StringWriter();
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '\\' -> w.write("\\\\");
        case '\n' -> w.write("\\n");
        case '\r' -> w.write("\\r");
        case '\t' -> w.write("\\t");
        case '=', ':', '#', '!' -> w.write(key ? "\\" + c : String.valueOf(c));
        case ' ' -> w.write(key || i == 0 ? "\\ " : " ");
        default -> w.write(c);
      }
    }
    return w.toString();
  }
}
