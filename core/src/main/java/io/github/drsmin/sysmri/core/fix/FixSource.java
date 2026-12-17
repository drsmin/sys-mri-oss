package io.github.drsmin.sysmri.core.fix;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 작업 카드에 붙일 원문 몇 줄(D-125). 원문 폴더가 없으면(스냅샷 .db 만) 아무것도 안 붙인다. 비밀값 소견은 원문을 싣지 않고, 다른 줄도 {@code
 * password=…} 류 값은 가린다 — 지시서가 외부 LLM 에 넘어가도 비밀값이 따라가지 않게.
 */
public final class FixSource {

  /** 카드에 보일 앞뒤 줄 수. */
  static final int AROUND = 3;

  private static final int MAX_LINE = 200;

  private static final Pattern SECRET_VALUE =
      Pattern.compile(
          "(?i)((?:pass(?:word|wd)?|pwd|secret|token|api[_-]?key|private[_-]?key|credential)"
              + "[\\w.\\-]*\\s*[:=]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s,;)]+)");

  private final Path root;
  private final Map<String, List<String>> cache = new HashMap<>();

  private FixSource(Path root) {
    this.root = root;
  }

  public static FixSource of(Path root) {
    return new FixSource(root);
  }

  public static FixSource none() {
    return new FixSource(null);
  }

  public boolean available() {
    return root != null;
  }

  /** 소견 줄 글자(앞뒤 공백 뺌, 값 가림). 줄이 밀렸을 때 찾을 실마리. 없으면 빈 값. */
  public String anchor(FixTask t) {
    List<String> lines = lines(t);
    if (lines.isEmpty() || t.line() < 1 || t.line() > lines.size()) {
      return "";
    }
    return clip(mask(lines.get(t.line() - 1).strip()));
  }

  /** 소견 줄 앞뒤 {@link #AROUND} 줄, {@code >} 가 소견 줄. 없으면 빈 목록. */
  public List<String> snippet(FixTask t) {
    List<String> lines = lines(t);
    if (lines.isEmpty() || t.line() < 1 || t.line() > lines.size()) {
      return List.of();
    }
    int from = Math.max(1, t.line() - AROUND);
    int to = Math.min(lines.size(), t.line() + AROUND);
    int width = String.valueOf(to).length();
    List<String> out = new ArrayList<>();
    for (int i = from; i <= to; i++) {
      String no = String.format("%" + width + "d", i);
      out.add((i == t.line() ? ">" : " ") + " " + no + " | " + clip(mask(lines.get(i - 1))));
    }
    return out;
  }

  /** 원문 파일 줄 전부(D-156 현대화 브리프 — 줄 값은 {@link #masked} 로 가려 싣는다). 없거나 읽지 못하면 빈 목록. */
  public List<String> file(String path) {
    if (root == null || path == null || path.isEmpty()) {
      return List.of();
    }
    return cache.computeIfAbsent(path, this::read);
  }

  /** 비밀값 류 값 가림(카드와 같은 규칙). */
  public static String masked(String line) {
    return mask(line);
  }

  /** 비밀값 규칙(sast secret.hardcoded·infra secret.env 등)은 원문을 싣지 않는다. */
  static boolean hidden(FixTask t) {
    return t.rule().contains("secret");
  }

  static String mask(String line) {
    return SECRET_VALUE.matcher(line).replaceAll("$1***");
  }

  private static String clip(String s) {
    return s.length() <= MAX_LINE ? s : s.substring(0, MAX_LINE) + " …";
  }

  private List<String> lines(FixTask t) {
    if (root == null || hidden(t) || t.path().isEmpty()) {
      return List.of();
    }
    return cache.computeIfAbsent(t.path(), this::read);
  }

  private List<String> read(String path) {
    try {
      Path p = root.resolve(path).normalize();
      if (!p.startsWith(root.normalize()) || !Files.isRegularFile(p)) {
        return List.of();
      }
      return decode(Files.readAllBytes(p));
    } catch (IOException | RuntimeException e) {
      return List.of();
    }
  }

  private static List<String> decode(byte[] b) {
    for (Charset cs : List.of(StandardCharsets.UTF_8, Charset.forName("MS949"))) {
      try {
        String s =
            cs.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(b))
                .toString();
        return s.lines().toList();
      } catch (CharacterCodingException e) {
        // 다음 문자셋
      }
    }
    return new String(b, StandardCharsets.ISO_8859_1).lines().toList();
  }
}
