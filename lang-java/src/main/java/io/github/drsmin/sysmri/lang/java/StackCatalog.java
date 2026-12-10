package io.github.drsmin.sysmri.lang.java;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 기술 스택 판정 목록 {@code META-INF/sysmri/stack-catalog.tsv}(D-022). 코드에 라이브러리 이름을 박지 않고 데이터로 둔다 — 은행 고유
 * 설정 키·화면 제품은 이 파일을 고쳐 맞춘다. 형식은 파일 머리 주석.
 */
final class StackCatalog {

  static final String RESOURCE = "META-INF/sysmri/stack-catalog.tsv";

  /** 이름 판정 결과. */
  record Label(String category, String name) {}

  /** 줄 규칙: 파일 이름 글롭에 맞는 파일에서 정규식이 처음 맞는 줄. */
  record LineRule(
      List<Pattern> files, Pattern regex, String category, String name, String version) {

    boolean appliesTo(String fileName) {
      return files.stream().anyMatch(p -> p.matcher(fileName).matches());
    }
  }

  private record Glob(Pattern match, String category, String name) {}

  private static final StackCatalog BUNDLED = load();

  private final List<Glob> artifacts = new ArrayList<>();
  private final List<Glob> scripts = new ArrayList<>();
  private final List<Glob> files = new ArrayList<>();
  private final List<LineRule> lines = new ArrayList<>();

  static StackCatalog bundled() {
    return BUNDLED;
  }

  /** artifactId(또는 groupId:artifactId)의 분류·이름. 목록에 없으면 LIBRARY {@code artifactId}. */
  Label artifact(String group, String artifact) {
    String withGroup = (group == null ? "" : group) + ":" + artifact;
    for (Glob g : artifacts) {
      if (g.match().matcher(artifact).matches() || g.match().matcher(withGroup).matches()) {
        return new Label(g.category(), g.name().replace("{artifact}", artifact));
      }
    }
    return new Label("LIBRARY", artifact);
  }

  /** JS 라이브러리 기본 이름. 목록에 없으면 비어 있다(앱 자체 스크립트일 수 있다). */
  Optional<Label> script(String base) {
    return first(scripts, base.toLowerCase(Locale.ROOT));
  }

  /** WAS 설정 파일 등 파일 이름 규칙. */
  Optional<Label> file(String fileName) {
    return first(files, fileName);
  }

  List<LineRule> lineRules() {
    return lines;
  }

  private static Optional<Label> first(List<Glob> globs, String value) {
    for (Glob g : globs) {
      if (g.match().matcher(value).matches()) {
        return Optional.of(new Label(g.category(), g.name()));
      }
    }
    return Optional.empty();
  }

  private static StackCatalog load() {
    try (InputStream in = StackCatalog.class.getClassLoader().getResourceAsStream(RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException(RESOURCE + " 이 클래스패스에 없다");
      }
      return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static StackCatalog parse(String text) {
    StackCatalog c = new StackCatalog();
    int no = 0;
    for (String line : text.split("\r?\n")) {
      no++;
      if (line.isBlank() || line.startsWith("#")) {
        continue;
      }
      String[] f = line.split("\t", -1);
      if (f.length < 5) {
        throw new IllegalArgumentException(RESOURCE + ":" + no + " 칸이 모자란다: " + line);
      }
      c.add(f, no);
    }
    return c;
  }

  private void add(String[] f, int no) {
    String type = f[0].strip();
    switch (type) {
      case "artifact" -> artifacts.add(new Glob(glob(f[1]), f[3], f[4]));
      case "script" -> scripts.add(new Glob(glob(f[1]), f[3], f[4]));
      case "file" -> files.add(new Glob(glob(f[1]), f[3], f[4]));
      case "line" -> {
        List<Pattern> on = new ArrayList<>();
        for (String g : f[2].split(",")) {
          on.add(glob(g.strip()));
        }
        String version = f.length > 5 ? f[5].strip() : "$1";
        lines.add(new LineRule(List.copyOf(on), Pattern.compile(f[1]), f[3], f[4], version));
      }
      default -> throw new IllegalArgumentException(RESOURCE + ":" + no + " 모르는 종류: " + type);
    }
  }

  /** {@code *}·{@code ?} 글롭 → 대소문자 무시 정규식. */
  static Pattern glob(String glob) {
    StringBuilder re = new StringBuilder();
    for (char ch : glob.toCharArray()) {
      switch (ch) {
        case '*' -> re.append(".*");
        case '?' -> re.append('.');
        default -> re.append(Pattern.quote(String.valueOf(ch)));
      }
    }
    return Pattern.compile(re.toString(), Pattern.CASE_INSENSITIVE);
  }
}
