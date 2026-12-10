package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 채널 업그레이드가 원본과 다를 때 차이를 근거로 고치는 루프(D-052, {@code sysmri channel-upgrade --check}). 결정적 틀({@link
 * ChannelUpgrade}, D-049)을 쓴 뒤 판정 명령(전후 응답 차등, D-047 ⑤)을 출력 폴더에서 돌리고, 다르면 그 차이를 피드백으로 생성기({@link
 * CodeGenerator} — 녹화 폴더 또는 LLM, 거래 현대화와 같은 SPI)에 준다. 생성기가 낸 파일을 출력 폴더에 덮어 쓰고 다시 판정한다 — 통과 판정은 생성기가
 * 아니라 판정 명령이 한다.
 *
 * <p>판정 명령 규약: 출력 폴더에서 {@code bash -c} 로 돌고(빌드부터 다시 한다), 요청마다 {@code 같음 <이름>} 또는 {@code 다름 <이름>} 과
 * 그 아래 차이(diff) 줄을 낸다. 종료 코드가 0 이고 {@code 다름} 줄이 없으면 통과. {@code
 * docs/verification/channel-boot3/check.sh} 가 그 예다. 기록: {@code <출력>/sysmri-repair/} 에 판정 로그·시도별 덮어
 * 쓴 파일·보고서.
 */
public final class ChannelRepair {

  /** 기록 폴더(출력 폴더 기준). war 에 들어가지 않는다. */
  public static final String DIR = "sysmri-repair";

  /** LLM 생성기 시스템 지시(거래 현대화 지시와 다르다). */
  public static final String SYSTEM =
      String.join(
          "\n",
          "당신은 교살자로 남는 레거시 Spring 채널을 Spring Boot 3 로 올린 결과를 보정하는 개발자다.",
          "판정은 업그레이드 전(원본 그대로)과 후를 같은 흉내 백엔드에 붙여 같은 요청의 상태·Content-Type·본문·백엔드가 받은 요청을 견준다. 원본 동작이 정답이다 — 원본에 있던 버그(원본도 404 등)도 그대로 둔다.",
          "업무 코드(컨트롤러·JSP 내용)는 되도록 건드리지 않고 빌드·실행 클래스·설정·XML 빈 정의로 맞춘다. 같음인 요청을 깨뜨리지 않는다.",
          "응답은 파일 블록만 낸다. 출력 폴더 기준 경로로 <file path=\"src/main/webapp/WEB-INF/…\"> 와 </file> 로 감싸고 파일 전체를 낸다. 블록 밖에는 원인 추정을 한두 줄만.",
          "피드백을 받으면 지난 시도가 왜 틀렸는지 보고 고친 파일만 다시 낸다(같은 경로는 덮어 쓴다).");

  static final int MAX_FEEDBACK_LINES = 160;
  static final int MAX_FILE_CHARS = 20_000;
  private static final Pattern DIFFERENT = Pattern.compile("^다름\\s");
  private static final Pattern SAME = Pattern.compile("^같음\\s");

  private ChannelRepair() {}

  /** 결과. */
  public enum Status {
    /** 판정 통과(보정 없이 또는 보정 뒤). */
    PASSED,
    /** 시도를 다 써도 다르다. */
    FAILED,
    /** 생성기가 더 낼 것이 없다(녹화 폴더 끝 등). */
    NO_MORE_CODE,
    /** 생성기 없이 판정만 했고 다르다. */
    DIFFERENT
  }

  /**
   * 판정 한 번.
   *
   * @param n 몇 번째(0 = 틀 그대로)
   * @param exitCode 판정 명령 종료 코드
   * @param same 같음인 요청 이름
   * @param different 다름인 요청 이름
   * @param changed 이번 시도에 덮어 쓴 파일(0 이면 빈 목록)
   * @param feedback 생성기에 줄 차이(통과면 빈 문자열)
   */
  public record Check(
      int n,
      int exitCode,
      List<String> same,
      List<String> different,
      List<String> changed,
      String feedback) {

    public Check {
      same = List.copyOf(same);
      different = List.copyOf(different);
      changed = List.copyOf(changed);
    }

    public boolean passed() {
      return exitCode == 0 && different.isEmpty() && !same.isEmpty();
    }
  }

  /**
   * @param status 결과
   * @param checks 판정마다(0 = 틀 그대로)
   * @param generator 생성기 이름(없으면 빈 문자열)
   * @param report 보고서 파일
   */
  public record Result(Status status, List<Check> checks, String generator, Path report) {

    public Result {
      checks = List.copyOf(checks);
    }
  }

  /**
   * @param up {@link ChannelUpgrade#upgrade} 결과(출력 폴더에 틀이 있다)
   * @param check 판정 명령(출력 폴더에서 {@code bash -c})
   * @param generator 보정 생성기. null 이면 판정만
   * @param maxAttempts 보정 시도 상한
   */
  public static Result run(
      ChannelUpgrade.Result up, String check, CodeGenerator generator, int maxAttempts)
      throws IOException {
    Path out = up.out();
    Path dir = out.resolve(DIR);
    Files.createDirectories(dir);
    List<Check> checks = new ArrayList<>();
    Check last = check(out, check, 0, List.of());
    checks.add(last);
    Status status =
        last.passed() ? Status.PASSED : generator == null ? Status.DIFFERENT : Status.FAILED;
    if (!last.passed() && generator != null) {
      String brief = brief(up, last);
      Files.writeString(dir.resolve("brief.md"), brief, StandardCharsets.UTF_8);
      for (int n = 1; n <= maxAttempts; n++) {
        Optional<GeneratedCode> code =
            generator.generate(new GenerationRequest(n, brief, n == 1 ? "" : last.feedback()));
        if (code.isEmpty()) {
          status = Status.NO_MORE_CODE;
          break;
        }
        List<String> changed = apply(out, code.get().files(), dir.resolve("attempt-" + n));
        last = check(out, check, n, changed);
        checks.add(last);
        if (last.passed()) {
          status = Status.PASSED;
          break;
        }
      }
    }
    Path report = dir.resolve("report.md");
    Result r = new Result(status, checks, generator == null ? "" : generator.name(), report);
    Files.writeString(report, report(r, check), StandardCharsets.UTF_8);
    return r;
  }

  /** 판정 명령을 돌려 같음·다름과 피드백을 읽는다. */
  static Check check(Path out, String command, int n, List<String> changed) throws IOException {
    Path log = out.resolve(DIR).resolve("check-" + n + ".log");
    BuildCheck.Result r = BuildCheck.run(List.of("bash", "-c", command), out, log);
    return parse(n, r.exitCode(), Files.readString(log, StandardCharsets.UTF_8), changed);
  }

  /** 판정 출력 → 같음·다름 이름과 피드백(다름 줄과 그 아래 차이, 줄 수 상한). */
  static Check parse(int n, int exitCode, String output, List<String> changed) {
    List<String> same = new ArrayList<>();
    List<String> different = new ArrayList<>();
    List<String> fb = new ArrayList<>();
    boolean inDiff = false;
    for (String line : output.split("\\R")) {
      if (SAME.matcher(line).find()) {
        same.add(name(line));
        inDiff = false;
      } else if (DIFFERENT.matcher(line).find()) {
        different.add(name(line));
        fb.add(line);
        inDiff = true;
      } else if (inDiff) {
        fb.add("    " + line);
      }
    }
    if (fb.size() > MAX_FEEDBACK_LINES) {
      int more = fb.size() - MAX_FEEDBACK_LINES;
      fb = new ArrayList<>(fb.subList(0, MAX_FEEDBACK_LINES));
      fb.add("… 차이 " + more + "줄 더");
    }
    StringBuilder sb = new StringBuilder();
    if (!different.isEmpty()) {
      sb.append("## 원본과 다른 요청 ").append(different.size()).append("개\n\n```\n");
      sb.append(String.join("\n", fb)).append("\n```\n\n");
    }
    if (exitCode != 0) {
      List<String> lines = List.of(output.split("\\R"));
      sb.append("## 판정 명령이 실패했다(종료 코드 ")
          .append(exitCode)
          .append(") — 빌드·기동 오류부터 고친다. 출력 끝:\n\n```\n")
          .append(String.join("\n", lines.subList(Math.max(0, lines.size() - 60), lines.size())))
          .append("\n```\n\n");
    } else if (different.isEmpty() && same.isEmpty()) {
      sb.append("## 판정 출력에 같음·다름 줄이 없다 — 판정 명령을 확인한다\n\n");
    }
    if (!same.isEmpty() && sb.length() > 0) {
      sb.append("같음(깨뜨리지 않는다): ").append(String.join(", ", same)).append('\n');
    }
    return new Check(n, exitCode, same, different, changed, sb.toString());
  }

  private static String name(String line) {
    String rest = line.substring(2).strip();
    int sp = rest.indexOf(' ');
    return sp < 0 ? rest : rest.substring(0, sp);
  }

  /** 생성 파일을 출력 폴더에 덮어 쓰고 시도 폴더에 사본. 폴더 밖·빌드 산출물·기록 폴더는 거절. */
  static List<String> apply(Path out, Map<String, String> files, Path attempt) throws IOException {
    List<String> changed = new ArrayList<>();
    for (Map.Entry<String, String> e : files.entrySet()) {
      String rel = e.getKey().replace('\\', '/');
      Path p = out.resolve(rel).normalize();
      if (!p.startsWith(out.normalize())
          || rel.startsWith("target/")
          || rel.startsWith(DIR + "/")
          || rel.startsWith(".git/")) {
        throw new IllegalArgumentException("보정 파일 경로가 출력 폴더의 소스 밖이다: " + rel);
      }
      String before = Files.isRegularFile(p) ? Files.readString(p, StandardCharsets.UTF_8) : null;
      if (e.getValue().equals(before)) {
        continue;
      }
      Files.createDirectories(p.getParent());
      Files.writeString(p, e.getValue(), StandardCharsets.UTF_8);
      Path copy = attempt.resolve(rel);
      Files.createDirectories(copy.getParent());
      Files.writeString(copy, e.getValue(), StandardCharsets.UTF_8);
      changed.add(rel);
    }
    return changed;
  }

  /** 생성기에 주는 브리프: 무엇을 했나·규칙·파일 목록·주요 파일 원문·첫 판정 차이. */
  static String brief(ChannelUpgrade.Result up, Check first) throws IOException {
    Path out = up.out();
    StringBuilder sb = new StringBuilder("# 채널 Boot 3 업그레이드 보정\n\n");
    sb.append(
            "OpenRewrite `UpgradeSpringBoot_3_4` 로 기계 변환한 채널을 `sysmri channel-upgrade` 가 Boot 앱으로 바꿨다(빌드·실행 클래스·설정·JSON charset). ")
        .append(
            "판정 명령이 업그레이드 전(원본 그대로, 외부 Tomcat 9·Spring 4.3)과 후를 같은 흉내 백엔드에 붙여 견줬더니 아래 요청이 다르다. ")
        .append("원인을 찾아 출력 폴더의 파일을 고친다. 파일 경로는 출력 폴더 기준이다.\n\n");
    sb.append(first.feedback()).append('\n');
    Path notes = out.resolve(ChannelUpgrade.NOTES);
    if (Files.isRegularFile(notes)) {
      sb.append("## channel-upgrade 안내(").append(ChannelUpgrade.NOTES).append(")\n\n");
      sb.append(Files.readString(notes, StandardCharsets.UTF_8).strip()).append("\n\n");
    }
    sb.append("## 출력 폴더 파일\n\n```\n");
    for (String f : files(out)) {
      sb.append(f).append('\n');
    }
    sb.append("```\n\n## 주요 파일 원문\n\n");
    for (Map.Entry<String, String> e : keyFiles(up).entrySet()) {
      sb.append("### `")
          .append(e.getKey())
          .append("`\n\n```\n")
          .append(e.getValue().strip())
          .append("\n```\n\n");
    }
    sb.append(
            "## 생성 규칙\n\n- 고친 파일 전체를 `<file path=\"출력 폴더 기준 경로\">` 블록으로 낸다. 지울 수는 없다 — 내용을 비우거나 원래대로 둔다.\n")
        .append("- 업그레이드 전 동작이 정답이다. 판정이 상태·Content-Type(소문자로 견줌)·본문·백엔드 수신을 본다.\n");
    return sb.toString();
  }

  /** pom·실행 클래스·application.properties·가져온 XML. */
  private static Map<String, String> keyFiles(ChannelUpgrade.Result up) throws IOException {
    Path out = up.out();
    List<String> rels = new ArrayList<>();
    rels.add("pom.xml");
    rels.add("src/main/java/" + up.application().replace('.', '/') + ".java");
    rels.add("src/main/resources/application.properties");
    for (String f : files(out)) {
      if (f.startsWith("src/main/webapp/WEB-INF/") && f.endsWith(".xml")
          || f.startsWith("src/main/resources/") && f.endsWith(".xml")) {
        rels.add(f);
      }
    }
    Map<String, String> m = new LinkedHashMap<>();
    for (String r : rels) {
      Path p = out.resolve(r);
      if (Files.isRegularFile(p) && !m.containsKey(r)) {
        String t = Files.readString(p, StandardCharsets.UTF_8);
        m.put(r, t.length() > MAX_FILE_CHARS ? t.substring(0, MAX_FILE_CHARS) + "\n… (잘림)" : t);
      }
    }
    return m;
  }

  private static List<String> files(Path out) throws IOException {
    try (Stream<Path> s = Files.walk(out)) {
      return s.filter(Files::isRegularFile)
          .map(p -> out.relativize(p).toString().replace('\\', '/'))
          .filter(
              r -> !r.startsWith("target/") && !r.startsWith(DIR + "/") && !r.startsWith(".git/"))
          .sorted()
          .toList();
    }
  }

  static String report(Result r, String command) {
    StringBuilder sb = new StringBuilder("# 채널 업그레이드 판정·보정 (D-052)\n\n");
    sb.append("- 결과: **").append(label(r.status())).append("**\n");
    sb.append("- 판정 명령: `").append(command).append("`\n");
    if (!r.generator().isEmpty()) {
      sb.append("- 보정 생성기: ").append(r.generator()).append('\n');
    }
    sb.append("\n| 판정 | 덮어 쓴 파일 | 같음 | 다름 | 종료 코드 |\n| --- | --- | --- | --- | --- |\n");
    for (Check c : r.checks()) {
      sb.append("| ")
          .append(c.n() == 0 ? "틀 그대로" : "시도 " + c.n())
          .append(" | ")
          .append(c.changed().isEmpty() ? "—" : String.join("<br>", c.changed()))
          .append(" | ")
          .append(c.same().size())
          .append(" | ")
          .append(
              c.different().isEmpty()
                  ? "0"
                  : c.different().size() + " (" + String.join(", ", c.different()) + ")")
          .append(" | ")
          .append(c.exitCode())
          .append(" |\n");
    }
    sb.append("\n판정 로그 `check-<n>.log`, 시도별 덮어 쓴 파일 `attempt-<n>/`, 생성기 브리프 `brief.md`.\n");
    if (r.status() == Status.PASSED && r.checks().size() > 1) {
      sb.append("\n보정은 사람이 검토한다: 판정이 보는 요청 밖의 동작은 이 루프가 보증하지 않는다.\n");
    }
    return sb.toString();
  }

  public static String label(Status s) {
    return switch (s) {
      case PASSED -> "통과";
      case FAILED -> "시도를 다 써도 다름";
      case NO_MORE_CODE -> "생성기가 더 낼 것이 없음 — 다름";
      case DIFFERENT -> "다름(보정 생성기 없음)";
    };
  }
}
