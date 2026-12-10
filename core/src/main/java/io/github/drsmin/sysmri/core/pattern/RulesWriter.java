package io.github.drsmin.sysmri.core.pattern;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 검토 결정을 규칙 파일 끝에 덧붙인다(FR-84). 파일이 없으면 머리를 써서 만들고, 정수 {@code version} 은 쓸 때마다 1 올린다. 쓰기 전에 결과 전체를
 * 다시 읽어 보고(깨진 파일을 남기지 않는다) 임시 파일 → 이동으로 바꾼다. 사람이 쓴 주석·순서는 건드리지 않는다.
 */
public final class RulesWriter {

  private static final Pattern VERSION =
      Pattern.compile("(?m)^version[ \\t]*=[ \\t]*(\\d+)[ \\t]*$");

  private final Path file;

  public RulesWriter(Path file) {
    this.file = file;
  }

  public Path file() {
    return file;
  }

  /** 승인 변형(①). */
  public void variant(String patternId, List<String> stages, String entry, Provenance p)
      throws IOException {
    append(
        "[variant "
            + patternId
            + "]\nstages = "
            + String.join(" > ", stages)
            + "\nentry = "
            + entry
            + "\n"
            + provenance(p));
  }

  /** 새 정식 패턴(②). */
  public void pattern(PatternDef d) throws IOException {
    StringBuilder s = new StringBuilder("[pattern ").append(d.id()).append("]\n");
    s.append("name = ").append(oneLine(d.name())).append('\n');
    if (!d.group().isEmpty()) {
      s.append("group = ").append(oneLine(d.group())).append('\n');
    }
    s.append("stages = ").append(Stage.format(d.stages())).append('\n');
    if (!d.language().isEmpty()) {
      s.append("language = ").append(oneLine(d.language())).append('\n');
    }
    append(s + provenance(d.provenance()));
  }

  /** 예외 표시(③). */
  public void exemption(String entry, Provenance p) throws IOException {
    append("[exception " + entry + "]\n" + provenance(p));
  }

  private static String provenance(Provenance p) {
    return "by = "
        + oneLine(p.by())
        + "\nat = "
        + oneLine(p.at())
        + "\nwhy = "
        + oneLine(p.why())
        + "\n";
  }

  /** 값은 한 줄이어야 하고 " #" 뒤는 주석으로 잘리므로 바꿔 둔다. */
  private static String oneLine(String v) {
    return v.replaceAll("\\s*[\\r\\n]+\\s*", " ").replace(" #", " ＃").strip();
  }

  private void append(String section) throws IOException {
    String text;
    if (Files.exists(file)) {
      text = bump(Files.readString(file, StandardCharsets.UTF_8));
    } else {
      String bundle = file.getFileName().toString().replaceFirst("\\.[^.]*$", "");
      text =
          "# SYS-MRI 패턴 규칙 — 검토 결정(FR-84). sysmri review 명령이 덧붙인다. 사람이 고쳐도 된다.\n"
              + "format = sysmri-patterns/1\nbundle = "
              + bundle
              + "\nversion = 1\n";
    }
    String next = (text.endsWith("\n") ? text : text + "\n") + "\n" + section;
    RulesParser.parse(next, file.toString());
    Path dir = file.toAbsolutePath().getParent();
    Files.createDirectories(dir);
    Path tmp = Files.createTempFile(dir, ".sysmri-rules-", ".tmp");
    Files.writeString(tmp, next, StandardCharsets.UTF_8);
    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
  }

  private static String bump(String text) {
    Matcher m = VERSION.matcher(text);
    if (!m.find()) {
      return text;
    }
    long v = Long.parseLong(m.group(1)) + 1;
    return text.substring(0, m.start()) + "version = " + v + text.substring(m.end());
  }
}
