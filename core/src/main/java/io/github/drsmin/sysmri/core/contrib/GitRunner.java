package io.github.drsmin.sysmri.core.contrib;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 저장소에서 형상 이력(D-127)을 모은다: {@code git log --numstat}(공백만 바뀐 줄 무시·병합 커밋 제외)과 원문 파일마다 {@code git
 * blame --porcelain -w -M}. 대량·포맷 커밋({@link ContribBulk})은 blame 에서 건너뛴다({@code
 * --ignore-revs-file}, 저장소의 {@code .git-blame-ignore-revs} 도 함께). git 은 {@code .mailmap} 을 스스로
 * 적용한다. 원문 루트가 저장소의 하위 폴더면 그 밖은 버린다.
 */
public final class GitRunner {

  /** blame 할 원문 확장자. */
  static final Set<String> SOURCES =
      Set.of(
          "java",
          "kt",
          "groovy",
          "scala",
          "js",
          "jsx",
          "ts",
          "tsx",
          "vue",
          "mjs",
          "cjs",
          "py",
          "xml",
          "jsp",
          "jspf",
          "html",
          "htm",
          "sql",
          "properties",
          "yml",
          "yaml",
          "sh",
          "c",
          "cc",
          "cpp",
          "h",
          "cs",
          "go",
          "rb",
          "php",
          "pc",
          "cbl",
          "cob",
          "gradle",
          "kts");

  private static final int TIMEOUT_SECONDS = 600;

  /**
   * 모으기 옵션.
   *
   * @param since {@code git log --since} 값(비면 전체)
   * @param maxFiles blame 할 파일 최대 수(넘으면 줄 많은 순이 아니라 경로 순 앞에서 자르고 말을 남긴다)
   * @param threads blame 동시 실행 수
   */
  public record Options(String since, int maxFiles, int threads) {
    public static final Options DEFAULT = new Options("", 20000, 4);
  }

  private GitRunner() {}

  public static GitHistory collect(Path src, ContribConfig cfg) throws IOException {
    return collect(src, cfg, Options.DEFAULT);
  }

  public static GitHistory collect(Path src, ContribConfig cfg, Options o) throws IOException {
    Path dir = src.toAbsolutePath().normalize();
    String top = run(dir, List.of("rev-parse", "--show-toplevel")).strip();
    if (top.isEmpty()) {
      throw new IOException("git 저장소가 아니다: " + dir);
    }
    Path root = Path.of(top);
    String prefix = run(dir, List.of("rev-parse", "--show-prefix")).strip();
    String head = run(root, List.of("rev-parse", "HEAD")).strip();
    long headTime = Long.parseLong(run(root, List.of("log", "-1", "--format=%ct", "HEAD")).strip());
    boolean shallow =
        "true".equals(run(root, List.of("rev-parse", "--is-shallow-repository")).strip());
    List<String> log =
        new ArrayList<>(
            List.of(
                "-c",
                "core.quotepath=off",
                "log",
                "--no-merges",
                "--no-renames",
                "-w",
                "--numstat",
                "--format=%x1e%H%x1f%ct%x1f%aN%x1f%aE%x1f%s"));
    if (o.since() != null && !o.since().isBlank()) {
      log.add("--since=" + o.since());
    }
    log.addAll(List.of("HEAD", "--", prefix.isEmpty() ? "." : prefix));
    GitSquash.Result squash =
        GitSquash.run(
            root,
            prefix,
            GitHistory.parseLog(run(root, log), prefix),
            o.since(),
            cfg.bots(),
            ContribAi.of(cfg));
    List<GitHistory.Commit> commits = squash.commits(); // 스쿼시 커밋은 원래 커밋·조각으로(D-140, D-153)
    List<String> notes = new ArrayList<>();
    List<String> ignore = ignoreRevs(commits, cfg);
    List<String> files = files(root, prefix, cfg);
    if (files.size() > o.maxFiles()) {
      notes.add("원문 파일 " + files.size() + "개 중 앞 " + o.maxFiles() + "개만 blame 했다");
      files = files.subList(0, o.maxFiles());
    }
    Path ignoreFile = Files.createTempFile("sysmri-ignore-revs", ".txt");
    try {
      StringBuilder sb = new StringBuilder();
      ignore.forEach(i -> sb.append(i).append('\n'));
      Path repoIgnore = root.resolve(".git-blame-ignore-revs");
      if (Files.isRegularFile(repoIgnore)) {
        for (String l : Files.readAllLines(repoIgnore, StandardCharsets.UTF_8)) {
          if (l.strip().matches("[0-9a-fA-F]{40}")) {
            sb.append(l.strip()).append('\n');
          }
        }
        notes.add(".git-blame-ignore-revs 를 함께 건너뛰었다");
      }
      Files.writeString(ignoreFile, sb.toString(), StandardCharsets.UTF_8);
      Map<String, List<GitHistory.Owned>> blame = blame(root, prefix, files, ignoreFile, o);
      if (blame.size() < files.size()) {
        notes.add("blame 하지 못한 파일 " + (files.size() - blame.size()) + "개는 지금 줄 주인에서 빠졌다");
      }
      return squash.apply(
          new GitHistory(
              head, headTime, shallow, commits, blame, notes, squash.merges(), Map.of(), Map.of()));
    } finally {
      quietDelete(ignoreFile);
    }
  }

  /**
   * 임시 파일 지우기 — 실패해도 분석을 멈추지 않는다. 윈도우에서는 백신·DLP 검사나 아직 안 끝난 자식 프로세스가 잠시 쥐고 있을 수 있어 조금씩 기다리며 몇 번 더 해
   * 보고, 그래도 안 되면 JVM 이 끝날 때 지우게 넘긴다.
   */
  static boolean quietDelete(Path f) {
    long wait = 50;
    for (int i = 0; i < 5; i++) {
      try {
        Files.deleteIfExists(f);
        return true;
      } catch (IOException e) {
        try {
          Thread.sleep(wait);
        } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
          break;
        }
        wait *= 2;
      }
    }
    f.toFile().deleteOnExit();
    return false;
  }

  /** blame 에서 건너뛸 대량 커밋. 조각 커밋({@code <해시>~<n>}, D-153)은 앞 40자로 한 번만. */
  private static List<String> ignoreRevs(List<GitHistory.Commit> commits, ContribConfig cfg) {
    java.util.Set<String> out = new java.util.LinkedHashSet<>();
    for (GitHistory.Commit c : commits) {
      if (ContribBulk.reason(c, cfg) != null) {
        out.add(c.id().length() > 40 ? c.id().substring(0, 40) : c.id());
      }
    }
    return new ArrayList<>(out);
  }

  /** 원문 루트 안의 추적 파일(원문 확장자, 뺄 경로 제외). 원문 루트 기준 경로. */
  static List<String> files(Path root, String prefix, ContribConfig cfg) throws IOException {
    String out =
        run(
            root,
            List.of(
                "-c",
                "core.quotepath=off",
                "ls-files",
                "-z",
                "--",
                prefix.isEmpty() ? "." : prefix));
    List<String> files = new ArrayList<>();
    for (String p : out.split("\0")) {
      if (p.isEmpty()) {
        continue;
      }
      String rel = GitHistory.strip(p, prefix);
      if (rel == null || ContribBulk.skip(rel, cfg)) {
        continue;
      }
      int dot = rel.lastIndexOf('.');
      if (dot > 0 && SOURCES.contains(rel.substring(dot + 1).toLowerCase(Locale.ROOT))) {
        files.add(rel);
      }
    }
    files.sort(null);
    return files;
  }

  private static Map<String, List<GitHistory.Owned>> blame(
      Path root, String prefix, List<String> files, Path ignoreFile, Options o) throws IOException {
    ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, o.threads()));
    try {
      Map<String, Future<String>> jobs = new TreeMap<>();
      for (String f : files) {
        List<String> cmd =
            List.of(
                "blame",
                "--porcelain",
                "-w",
                "-M",
                "--ignore-revs-file",
                ignoreFile.toString(),
                "HEAD",
                "--",
                prefix + f);
        jobs.put(f, pool.submit(() -> run(root, cmd)));
      }
      Map<String, List<GitHistory.Owned>> out = new TreeMap<>();
      for (Map.Entry<String, Future<String>> e : jobs.entrySet()) {
        try {
          out.put(e.getKey(), GitHistory.parseBlame(e.getValue().get()));
        } catch (java.util.concurrent.ExecutionException ex) {
          // 한 파일 실패(이진·너무 큼)는 건너뛴다
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
          throw new IOException("git blame 을 기다리다 끊겼다", ex);
        }
      }
      return out;
    } finally {
      pool.shutdownNow();
    }
  }

  /**
   * {@code git -C dir <args>} 표준 출력(실패면 IOException, git 의 오류 첫 줄을 붙인다).
   *
   * <p>표준 오류는 임시 파일이 아니라 파이프로 받아 따로 도는 스레드가 비운다. 예전엔 {@code sysmri-git*.err} 임시 파일로 돌렸는데, 윈도우에서
   * blame 을 여럿 동시에 띄우면 다른 git 자식이 그 파일 핸들을 물려받아 쥐고 있거나 백신·DLP 가 새 임시 파일을 검사하느라 잠가서, 끝난 뒤 지우기(또는
   * 읽기)가 "다른 프로세스가 파일을 사용 중" 으로 실패하고 그 예외가 이력 모으기 전체를 멈췄다(12-17 사용자 은행 PC). 파이프는 지울 파일이 없다.
   */
  static String run(Path dir, List<String> args) throws IOException {
    // safe.directory: 다른 계정이 만든·복사해 온 저장소(윈도우 USB·공유 폴더)도 읽기만 하니 받아 준다
    List<String> cmd =
        new ArrayList<>(List.of(git(), "-c", "safe.directory=*", "-C", dir.toString()));
    cmd.addAll(args);
    Process p;
    try {
      p = new ProcessBuilder(cmd).start();
    } catch (IOException e) {
      throw new IOException(NOT_FOUND, e);
    }
    try {
      p.getOutputStream().close(); // git 이 표준 입력을 기다리지 않게
    } catch (IOException ignored) {
      // 이미 닫혔으면 그만
    }
    StderrDrain drain = new StderrDrain(p.getErrorStream());
    Thread t = new Thread(drain, "sysmri-git-stderr");
    t.setDaemon(true);
    t.start();
    try {
      byte[] out;
      try (InputStream in = p.getInputStream()) {
        out = in.readAllBytes();
      }
      try {
        if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
          throw new IOException("git " + args.get(0) + " 가 시간 안에 끝나지 않았다");
        }
        t.join(TimeUnit.SECONDS.toMillis(10));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IOException("git 을 기다리다 끊겼다", e);
      }
      if (p.exitValue() != 0) {
        String why = drain.text().lines().findFirst().orElse("").strip();
        throw new IOException(
            "git "
                + String.join(" ", args)
                + " 실패(종료 코드 "
                + p.exitValue()
                + (why.isEmpty() ? "" : ": " + why)
                + ")");
      }
      return new String(out, StandardCharsets.UTF_8);
    } finally {
      if (p.isAlive()) {
        p.destroyForcibly();
      }
    }
  }

  /** 표준 오류를 끝까지 비우되 앞 {@link #KEEP} 바이트만 남긴다(파이프가 차서 git 이 멈추지 않게). */
  static final class StderrDrain implements Runnable {
    static final int KEEP = 8192;
    private final InputStream in;
    private final java.io.ByteArrayOutputStream kept = new java.io.ByteArrayOutputStream();

    StderrDrain(InputStream in) {
      this.in = in;
    }

    @Override
    public void run() {
      byte[] buf = new byte[8192];
      try (in) {
        int n;
        while ((n = in.read(buf)) >= 0) {
          synchronized (kept) {
            int room = KEEP - kept.size();
            if (room > 0) {
              kept.write(buf, 0, Math.min(room, n));
            }
          }
        }
      } catch (IOException ignored) {
        // 프로세스가 끝나며 닫힘 — 모은 만큼만 쓴다
      }
    }

    String text() {
      synchronized (kept) {
        return kept.toString(StandardCharsets.UTF_8);
      }
    }
  }

  /** git 을 못 찾을 때 알릴 말. */
  public static final String NOT_FOUND =
      "git 을 찾지 못했다(PATH 에 git 없음) — Git 을 깔거나 SYSMRI_GIT=<git 실행 파일 경로> 를 주거나, git 있는 PC 에서"
          + " sysmri contrib --src <폴더> --save-history 이력.txt 로 만든 파일을 --git-history 로 준다";

  /**
   * 쓸 git 실행 파일: {@code SYSMRI_GIT}(환경 변수)·{@code sysmri.git}(시스템 속성) → 윈도우에서 PATH 에 없으면 흔한 설치
   * 위치(Git for Windows·사용자 설치) → {@code git}.
   */
  static String git() {
    String v = System.getProperty("sysmri.git");
    if (v == null || v.isBlank()) {
      v = System.getenv("SYSMRI_GIT");
    }
    if (v != null && !v.isBlank()) {
      return v.strip();
    }
    if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")
        && !onPath("git.exe")) {
      for (String base :
          new String[] {
            System.getenv("ProgramFiles"),
            System.getenv("ProgramW6432"),
            System.getenv("LOCALAPPDATA")
          }) {
        if (base == null) {
          continue;
        }
        for (String rel : new String[] {"Git\\cmd\\git.exe", "Programs\\Git\\cmd\\git.exe"}) {
          Path c = Path.of(base, rel);
          if (Files.isRegularFile(c)) {
            return c.toString();
          }
        }
      }
    }
    return "git";
  }

  private static boolean onPath(String exe) {
    String path = System.getenv("PATH");
    if (path == null) {
      return false;
    }
    for (String d : path.split(java.io.File.pathSeparator)) {
      try {
        if (!d.isBlank() && Files.isRegularFile(Path.of(d.strip().replace("\"", ""), exe))) {
          return true;
        }
      } catch (java.nio.file.InvalidPathException e) {
        // 망가진 PATH 항목은 건너뛴다
      }
    }
    return false;
  }
}
