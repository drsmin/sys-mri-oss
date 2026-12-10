package io.github.drsmin.sysmri.core.revision;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 원문 저장소의 브랜치·태그를 읽고 한 리비전을 다른 폴더에 꺼낸다(D-130). 원본 작업 트리·인덱스·{@code .git} 에는 아무것도 쓰지 않는다 — {@code
 * git worktree} 처럼 저장소에 등록하지 않고, 임시 인덱스 파일({@code GIT_INDEX_FILE})로 {@code read-tree} → {@code
 * checkout-index} 한다.
 *
 * <p>사람이 고른 값은 git 에 그대로 넘기지 않는다: 목록에 있는 이름이면 git 이 준 전체 참조 이름({@code refs/…})을, 아니면 16진 커밋 해시만
 * 받는다. 명령은 셸 없이 인자 목록으로 돈다.
 */
public final class GitRevisions {

  /** 커밋 해시(앞부분)로 받는 값. */
  static final Pattern SHA = Pattern.compile("[0-9a-fA-F]{7,64}");

  private static final int TIMEOUT_SECONDS = 600;

  /** 목록 상한(최근 커밋 순). */
  public static final int MAX_REFS = 300;

  private GitRevisions() {}

  /**
   * 원문 루트가 든 저장소.
   *
   * @param top 저장소 맨 위
   * @param gitDir {@code .git} 폴더(절대 경로)
   * @param prefix 원문 루트의 저장소 안 경로({@code a/b/}, 맨 위면 빈 문자열)
   * @param head 지금 체크아웃한 커밋(빈 저장소면 빈 문자열)
   * @param headRef 지금 브랜치 이름(분리된 HEAD 면 빈 문자열)
   */
  public record Repo(Path top, Path gitDir, String prefix, String head, String headRef) {}

  /**
   * 브랜치·태그 하나.
   *
   * @param kind {@code branch}·{@code remote}·{@code tag}
   * @param name 보여 줄 이름(예: {@code feature/x}, {@code origin/main}, {@code v1.0})
   * @param full 전체 참조 이름({@code refs/heads/feature/x})
   * @param sha 가리키는 커밋
   * @param time 커밋 시각(유닉스 초)
   * @param subject 커밋 제목
   */
  public record Ref(String kind, String name, String full, String sha, long time, String subject) {}

  /**
   * 고른 리비전.
   *
   * @param input 사람이 고른 값
   * @param label 보여 줄 이름(참조 이름 또는 짧은 해시)
   * @param kind {@code branch}·{@code remote}·{@code tag}·{@code commit}
   * @param sha 커밋 전체 해시
   */
  public record Resolved(String input, String label, String kind, String sha) {}

  /** 원문 루트가 든 저장소를 연다. git 저장소가 아니면 {@link IOException}. */
  public static Repo open(Path sourceRoot) throws IOException {
    Path dir = sourceRoot.toAbsolutePath().normalize();
    if (!Files.isDirectory(dir)) {
      throw new IOException("원문 루트가 폴더가 아니다: " + dir);
    }
    String top;
    try {
      top = run(dir, List.of("rev-parse", "--show-toplevel"), Map.of()).strip();
    } catch (IOException e) {
      throw new IOException("원문 루트가 git 저장소가 아니다: " + dir + " (" + e.getMessage() + ")", e);
    }
    String gitDir = run(dir, List.of("rev-parse", "--absolute-git-dir"), Map.of()).strip();
    String prefix = run(dir, List.of("rev-parse", "--show-prefix"), Map.of()).strip();
    String head = quiet(dir, List.of("rev-parse", "--verify", "--quiet", "HEAD^{commit}"));
    String headRef = quiet(dir, List.of("symbolic-ref", "--quiet", "--short", "HEAD"));
    return new Repo(Path.of(top), Path.of(gitDir), prefix, head, headRef);
  }

  /** 브랜치(로컬·원격)와 태그. 최근 커밋 순, 최대 {@link #MAX_REFS}. 원격의 {@code HEAD} 가리킴은 뺀다. */
  public static List<Ref> refs(Repo repo) throws IOException {
    String out =
        run(
            repo.top(),
            List.of(
                "for-each-ref",
                "--sort=-committerdate",
                "--count=" + MAX_REFS,
                "--format=%(refname)%00%(objectname)%00%(*objectname)%00%(committerdate:unix)"
                    + "%00%(*committerdate:unix)%00%(subject)",
                "refs/heads",
                "refs/remotes",
                "refs/tags"),
            Map.of());
    List<Ref> refs = new ArrayList<>();
    for (String line : out.split("\n")) {
      Ref r = parseRef(line);
      if (r != null) {
        refs.add(r);
      }
    }
    return refs;
  }

  /** {@code for-each-ref} 한 줄. 못 읽거나 뺄 줄이면 null. */
  static Ref parseRef(String line) {
    String[] f = line.split("\0", -1);
    if (f.length < 6 || f[0].isEmpty()) {
      return null;
    }
    String full = f[0];
    String kind;
    String name;
    if (full.startsWith("refs/heads/")) {
      kind = "branch";
      name = full.substring("refs/heads/".length());
    } else if (full.startsWith("refs/remotes/")) {
      kind = "remote";
      name = full.substring("refs/remotes/".length());
      if (name.endsWith("/HEAD")) {
        return null;
      }
    } else if (full.startsWith("refs/tags/")) {
      kind = "tag";
      name = full.substring("refs/tags/".length());
    } else {
      return null;
    }
    // 주석 달린 태그는 태그 객체가 아니라 그것이 가리키는 커밋을 보인다
    String sha = f[2].isEmpty() ? f[1] : f[2];
    String time = f[4].isEmpty() ? f[3] : f[4];
    long t;
    try {
      t = time.isEmpty() ? 0 : Long.parseLong(time.strip());
    } catch (NumberFormatException e) {
      t = 0;
    }
    return new Ref(kind, name, full, sha, t, f[5].strip());
  }

  /**
   * 고른 값을 커밋으로 푼다: 목록의 이름(또는 전체 참조 이름)과 똑같으면 그 참조, 아니면 16진 커밋 해시. 둘 다 아니면 {@link
   * IllegalArgumentException} — 사람이 친 문자열은 git 에 닿지 않는다.
   */
  public static Resolved resolve(Repo repo, List<Ref> refs, String input) throws IOException {
    String rev = input == null ? "" : input.strip();
    if (rev.isEmpty()) {
      throw new IllegalArgumentException("브랜치·태그·커밋을 고른다");
    }
    Ref hit = null;
    for (Ref r : refs) {
      if (r.name().equals(rev) || r.full().equals(rev)) {
        // 같은 이름이 브랜치·원격·태그에 다 있으면 로컬 브랜치 → 태그 → 원격 순(목록 첫째가 아니라 종류로 고른다)
        if (hit == null || rank(r) < rank(hit)) {
          hit = r;
        }
      }
    }
    if (hit != null) {
      String sha = verify(repo, hit.full() + "^{commit}");
      return new Resolved(rev, hit.name(), hit.kind(), sha);
    }
    if (!SHA.matcher(rev).matches()) {
      throw new IllegalArgumentException("목록에 없는 브랜치·태그다(커밋은 16진 해시 7자 이상으로): " + abbreviate(rev));
    }
    String sha = verify(repo, rev.toLowerCase(java.util.Locale.ROOT) + "^{commit}");
    return new Resolved(rev, sha.substring(0, 10), "commit", sha);
  }

  private static int rank(Ref r) {
    return switch (r.kind()) {
      case "branch" -> 0;
      case "tag" -> 1;
      default -> 2;
    };
  }

  private static String verify(Repo repo, String spec) throws IOException {
    String sha = quiet(repo.top(), List.of("rev-parse", "--verify", "--quiet", spec));
    if (sha.isEmpty()) {
      throw new IllegalArgumentException(
          "저장소에 그런 커밋이 없다: " + abbreviate(spec.replace("^{commit}", "")));
    }
    return sha;
  }

  /**
   * 커밋 하나를 {@code tree} 폴더에 꺼낸다(추적 파일만). 저장소에는 쓰지 않는다 — 인덱스는 {@code index} 임시 파일.
   *
   * @param tree 비어 있거나 없는 폴더
   * @param index 임시 인덱스 파일 경로(tree 밖)
   */
  public static void checkout(Repo repo, String sha, Path tree, Path index) throws IOException {
    if (!SHA.matcher(sha).matches()) {
      throw new IllegalArgumentException("커밋 해시가 아니다: " + abbreviate(sha));
    }
    Files.createDirectories(tree);
    Map<String, String> env = Map.of("GIT_INDEX_FILE", index.toAbsolutePath().toString());
    List<String> base =
        List.of("--git-dir=" + repo.gitDir(), "--work-tree=" + tree.toAbsolutePath());
    List<String> read = new ArrayList<>(base);
    read.addAll(List.of("read-tree", sha));
    run(tree, read, env);
    List<String> co = new ArrayList<>(base);
    co.addAll(List.of("checkout-index", "--all", "--force"));
    run(tree, co, env);
  }

  private static String abbreviate(String s) {
    String t = s.replaceAll("\\p{Cntrl}", "?");
    return t.length() > 80 ? t.substring(0, 80) + "…" : t;
  }

  /** 실패해도 빈 문자열. */
  private static String quiet(Path dir, List<String> args) {
    try {
      return run(dir, args, Map.of()).strip();
    } catch (IOException e) {
      return "";
    }
  }

  /** git 을 셸 없이 돌린다. 실패하면 표준오류 앞부분을 담은 {@link IOException}. */
  static String run(Path dir, List<String> args, Map<String, String> env) throws IOException {
    List<String> cmd = new ArrayList<>(List.of("git", "-c", "core.quotepath=off"));
    cmd.addAll(args);
    ProcessBuilder pb = new ProcessBuilder(cmd).directory(dir.toFile());
    pb.environment().put("GIT_TERMINAL_PROMPT", "0");
    pb.environment().put("LC_ALL", "C");
    pb.environment().putAll(env);
    Process p = pb.start();
    CompletableFuture<byte[]> err = CompletableFuture.supplyAsync(() -> drain(p.getErrorStream()));
    byte[] out = drain(p.getInputStream());
    try {
      if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        throw new IOException("git " + command(args) + " 가 시간 안에 끝나지 않았다");
      }
    } catch (InterruptedException e) {
      p.destroyForcibly();
      Thread.currentThread().interrupt();
      throw new IOException("git 을 기다리다 끊겼다", e);
    }
    if (p.exitValue() != 0) {
      String msg = new String(err.join(), StandardCharsets.UTF_8).strip();
      throw new IOException(
          "git "
              + command(args)
              + " 실패(종료 코드 "
              + p.exitValue()
              + ")"
              + (msg.isEmpty() ? "" : ": " + abbreviate(msg.lines().findFirst().orElse(""))));
    }
    return new String(out, StandardCharsets.UTF_8);
  }

  /** 오류 문장용 명령 이름(옵션·경로는 빼고 하위 명령만). */
  private static String command(List<String> args) {
    for (String a : args) {
      if (!a.startsWith("-")) {
        return a;
      }
    }
    return "";
  }

  private static byte[] drain(InputStream in) {
    try (in;
        ByteArrayOutputStream b = new ByteArrayOutputStream()) {
      in.transferTo(b);
      return b.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
