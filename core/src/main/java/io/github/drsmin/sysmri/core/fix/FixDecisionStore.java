package io.github.drsmin.sysmri.core.fix;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 판단 파일 쓰기(D-152, 웹 "에이전트 작업" 화면): CLI {@code --decisions} 와 같은 글 파일({@code ID: 오탐 — 이유})에 한 줄을 넣거나
 * 바꾸거나 지운다. 줄마다 바로 위에 {@code # 날짜 변경자} 주석을 남긴다(읽을 때 건너뛴다). 판 = 내용 해시 — 화면이 본 판과 다르면 거절해 남의 변경을 덮지
 * 않는다.
 */
public final class FixDecisionStore {

  /** 화면이 고를 수 있는 판단. */
  public static final Set<String> KINDS = Set.of("오탐", "받아들임", "사람 확인 필요", "못 고침");

  private final Path file;

  public FixDecisionStore(Path file) {
    this.file = file;
  }

  public Path file() {
    return file;
  }

  /** 판이 화면이 본 것과 다르다. */
  public static final class Conflict extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public Conflict(String message) {
      super(message);
    }
  }

  /** 지금 판(내용 해시 앞 8자, 파일이 없으면 {@code none}). */
  public synchronized String version() throws IOException {
    return Files.isRegularFile(file) ? FixTask.hash(read()) : "none";
  }

  /** ID → "판단 — 이유". 파일이 없으면 빈 것. */
  public synchronized Map<String, String> decisions() throws IOException {
    return Files.isRegularFile(file) ? FixDecisions.parse(read()) : Map.of();
  }

  /**
   * 판단 하나를 적는다(같은 ID 줄은 바꾼다). {@code kind} 가 비면 지운다.
   *
   * @param seen 화면이 본 판. 다르면 {@link Conflict}
   */
  public synchronized String put(String id, String kind, String reason, String by, String seen)
      throws IOException {
    check(id, kind);
    String now = version();
    if (seen != null && !seen.isBlank() && !seen.equals(now)) {
      throw new Conflict("그사이 판단 파일이 바뀌었다(본 판 " + seen + ", 지금 " + now + ") — 새로 불러와 다시");
    }
    List<String> lines =
        new ArrayList<>(Files.isRegularFile(file) ? read().lines().toList() : List.of(header()));
    remove(lines, id);
    if (kind != null && !kind.isBlank()) {
      String why = oneLine(reason);
      lines.add(
          "# " + LocalDate.now() + " · " + (by == null || by.isBlank() ? "web" : oneLine(by)));
      lines.add(id + ": " + kind + (why.isEmpty() ? "" : " — " + why));
    }
    write(String.join("\n", lines) + "\n");
    return version();
  }

  private static String header() {
    return "# sys-mri 판단 파일(fix-plan --decisions): 'ID: 오탐|받아들임|사람 확인 필요|못 고침 — 이유'";
  }

  private static void check(String id, String kind) {
    if (id == null || !id.matches("[a-z]+-[A-Za-z0-9_.\\-]+")) {
      throw new IllegalArgumentException("작업 ID 모양이 아니다: " + id);
    }
    if (kind != null && !kind.isBlank() && !KINDS.contains(kind)) {
      throw new IllegalArgumentException("판단은 오탐·받아들임·사람 확인 필요·못 고침 중 하나: " + kind);
    }
  }

  /** 같은 ID 줄과 그 위 "# 날짜 · 누구" 주석 줄을 뺀다. */
  private static void remove(List<String> lines, String id) {
    int at = find(lines, id);
    if (at < 0) {
      return;
    }
    lines.remove(at);
    if (at > 0 && lines.get(at - 1).startsWith("# ") && lines.get(at - 1).contains(" · ")) {
      lines.remove(at - 1);
    }
  }

  private static int find(List<String> lines, String id) {
    for (int i = 0; i < lines.size(); i++) {
      Map<String, String> one = FixDecisions.parse(lines.get(i));
      if (one.containsKey(id)) {
        return i;
      }
    }
    return -1;
  }

  private static String oneLine(String s) {
    return s == null ? "" : s.replaceAll("[\\r\\n]+", " ").strip();
  }

  private String read() throws IOException {
    return Files.readString(file, StandardCharsets.UTF_8);
  }

  private void write(String text) throws IOException {
    Path dir = file.toAbsolutePath().getParent();
    if (dir != null) {
      Files.createDirectories(dir);
    }
    Path tmp = Files.createTempFile(dir, ".decisions", ".tmp");
    Files.writeString(tmp, text, StandardCharsets.UTF_8);
    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
  }
}
