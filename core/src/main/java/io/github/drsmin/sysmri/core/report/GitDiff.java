package io.github.drsmin.sysmri.core.report;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.query.Change;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Git diff 입력(FR-100 ①): 두 커밋 사이(또는 커밋과 작업 트리)의 바뀐 파일·줄 → 그래프 노드.
 *
 * <p>줄 → 노드: 그 파일의 메서드·SQL·화면 중 <b>시작 줄이 그 줄 이하인 가장 가까운 것</b>(노드는 시작 줄만 안다). 첫 노드보다 앞(import·필드· 파일
 * 머리)이면 그 파일의 노드 전부로 본다(재현율 우선). 파일 노드도 늘 넣는다 — 전문 레이아웃처럼 {@code change.together} 로 기댄 코드가 있으면 "함께
 * 고칠 코드"가 된다. 그래프는 <b>바뀐 뒤(head)</b> 스냅샷이어야 줄이 맞는다. 지운 파일·메서드는 head 에 없어 경고로만 남는다.
 */
public final class GitDiff {

  private static final Pattern HUNK =
      Pattern.compile("^@@ -\\d+(?:,\\d+)? \\+(\\d+)(?:,(\\d+))? @@");
  private static final Pattern REF = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._/~^@{}:-]*");

  private GitDiff() {}

  /**
   * 바뀐 파일 하나.
   *
   * @param path 저장소 루트 기준 경로(지운 파일이면 지우기 전 경로)
   * @param deleted 지운 파일
   * @param lines head 쪽 바뀐 줄(지우기만 한 자리는 그 앞 줄)
   */
  public record FileChange(String path, boolean deleted, Set<Integer> lines) {

    public FileChange {
      lines = Set.copyOf(lines);
    }
  }

  /** {@code git diff -U0} 출력 읽기. */
  public static List<FileChange> parse(String diff) {
    List<FileChange> out = new ArrayList<>();
    String oldPath = null;
    String newPath = null;
    Set<Integer> lines = new TreeSet<>();
    boolean inFile = false;
    boolean inHunk = false;
    for (String l : diff.split("\r?\n")) {
      if (l.startsWith("diff --git ")) {
        if (inFile) {
          out.add(fileChange(oldPath, newPath, lines));
        }
        inFile = true;
        oldPath = null;
        newPath = null;
        lines = new TreeSet<>();
        inHunk = false;
      } else if (!inHunk && l.startsWith("--- ")) {
        oldPath = path(l.substring(4));
      } else if (!inHunk && l.startsWith("+++ ")) {
        newPath = path(l.substring(4));
      } else {
        inHunk |= hunk(l, lines);
      }
    }
    if (inFile) {
      out.add(fileChange(oldPath, newPath, lines));
    }
    out.removeIf(f -> f.path() == null);
    return out;
  }

  /** {@code @@ -a,b +c,d @@} 이면 head 쪽 줄을 더하고 true. 지우기만 한 자리(d=0)는 그 앞 줄. */
  private static boolean hunk(String line, Set<Integer> lines) {
    Matcher m = HUNK.matcher(line);
    if (!m.find()) {
      return false;
    }
    int start = Integer.parseInt(m.group(1));
    int count = m.group(2) == null ? 1 : Integer.parseInt(m.group(2));
    if (count == 0) {
      lines.add(Math.max(start, 1));
    }
    for (int i = 0; i < count; i++) {
      lines.add(start + i);
    }
    return true;
  }

  private static FileChange fileChange(String oldPath, String newPath, Set<Integer> lines) {
    boolean deleted = newPath == null && oldPath != null;
    return new FileChange(deleted ? oldPath : newPath, deleted, lines);
  }

  private static String path(String raw) {
    String p = raw.strip();
    int tab = p.indexOf('\t');
    if (tab >= 0) {
      p = p.substring(0, tab);
    }
    if (p.equals("/dev/null")) {
      return null;
    }
    if (p.startsWith("\"") && p.endsWith("\"") && p.length() > 1) {
      p = p.substring(1, p.length() - 1);
    }
    return p.startsWith("a/") || p.startsWith("b/") ? p.substring(2) : p;
  }

  /** 바뀐 파일마다 변경요청 하나. */
  public static List<ChangeRequest> toRequests(CodeGraph graph, List<FileChange> files) {
    FileIndex idx = new FileIndex(graph);
    List<ChangeRequest> out = new ArrayList<>();
    for (FileChange f : files) {
      out.add(request(idx, f));
    }
    return out;
  }

  private static ChangeRequest request(FileIndex idx, FileChange f) {
    String spec = "diff:" + f.path();
    if (f.deleted()) {
      return new ChangeRequest(
          spec, ChangeRequest.Kind.DIFF, List.of(), "지운 파일 — 바뀌기 전(base) 스냅샷으로 따로 본다");
    }
    var file = idx.resolve(f.path());
    if (file.isEmpty()) {
      return new ChangeRequest(
          spec, ChangeRequest.Kind.DIFF, List.of(), "분석 대상에 없는 파일(설정·문서·새 언어 등)");
    }
    List<FileIndex.Located> nodes = idx.nodesIn(file.get());
    Set<String> ids = new LinkedHashSet<>();
    idx.container(file.get()).ifPresent(n -> ids.add(n.id()));
    boolean head = false;
    for (int line : f.lines()) {
      FileIndex.Located hit = null;
      for (FileIndex.Located n : nodes) {
        if (n.line() <= line) {
          hit = n;
        }
      }
      if (hit == null) {
        head = !nodes.isEmpty();
      } else {
        ids.add(hit.node().id());
      }
    }
    if (head) {
      nodes.forEach(n -> ids.add(n.node().id()));
    }
    int inner = ids.size() - (idx.container(file.get()).isPresent() ? 1 : 0);
    String note =
        "줄 "
            + ranges(f.lines())
            + (nodes.isEmpty()
                ? " → 파일 노드(안에 메서드·SQL 없음 — 전문 레이아웃·설정 등)"
                : " → 노드 " + inner + "개" + (head ? " (파일 머리 변경이라 파일 전체)" : ""));
    return new ChangeRequest(
        spec, ChangeRequest.Kind.DIFF, ids.stream().map(i -> new Change(i, null)).toList(), note);
  }

  /** {@code 3,5-9,12} 같은 줄 요약. */
  static String ranges(Set<Integer> lines) {
    StringBuilder sb = new StringBuilder();
    Integer start = null;
    Integer prev = null;
    for (int l : new TreeSet<>(lines)) {
      if (prev != null && l == prev + 1) {
        prev = l;
        continue;
      }
      append(sb, start, prev);
      start = l;
      prev = l;
    }
    append(sb, start, prev);
    return sb.length() == 0 ? "-" : sb.toString();
  }

  private static void append(StringBuilder sb, Integer start, Integer end) {
    if (start == null) {
      return;
    }
    if (sb.length() > 0) {
      sb.append(',');
    }
    sb.append(start);
    if (!start.equals(end)) {
      sb.append('-').append(end);
    }
  }

  /**
   * {@code git -C <repo> diff -U0 <base> [<head>]} 를 돌린다. {@code head} 가 null 이면 base 와 작업 트리를
   * 비교한다.
   *
   * @throws IllegalArgumentException 커밋 이름이 이상하다(옵션처럼 보이는 값 등)
   * @throws IOException git 이 없거나 실패했다
   */
  public static String run(Path repo, String base, String head) throws IOException {
    List<String> cmd = new ArrayList<>(List.of("git", "-C", repo.toString(), "diff", "--no-color"));
    cmd.addAll(List.of("--no-renames", "--no-ext-diff", "-U0", ref(base)));
    if (head != null && !head.isBlank()) {
      cmd.add(ref(head));
    }
    cmd.add("--");
    Process p = new ProcessBuilder(cmd).redirectErrorStream(false).start();
    byte[] out;
    byte[] err;
    try (InputStream in = p.getInputStream();
        InputStream es = p.getErrorStream()) {
      ByteArrayOutputStream buf = new ByteArrayOutputStream();
      in.transferTo(buf);
      out = buf.toByteArray();
      err = es.readAllBytes();
    }
    try {
      if (!p.waitFor(60, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        throw new IOException("git diff 가 60초 안에 끝나지 않았다");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("git diff 를 기다리다 끊겼다", e);
    }
    if (p.exitValue() != 0) {
      throw new IOException("git diff 실패: " + new String(err, StandardCharsets.UTF_8).strip());
    }
    return new String(out, StandardCharsets.UTF_8);
  }

  private static String ref(String r) {
    if (r == null || !REF.matcher(r).matches()) {
      throw new IllegalArgumentException("커밋·브랜치 이름이 아니다: " + r);
    }
    return r;
  }
}
