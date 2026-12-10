package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntFunction;

/** 생성 코드 한 시도: 파일 쓰기 → 컴파일(--release 21) → 같은 케이스로 실행 → 원본 결과와 비교 → 피드백(D-026). */
final class TargetAttempts {

  static final int RELEASE = 21;
  static final int MAX_FEEDBACK_CASES = 5;
  static final int MAX_VALUE_CHARS = 500;

  private final TransactionSlice slice;
  private final String pkg;
  private final List<Path> libs;
  private final List<String> setup;
  private final List<CharacterizationCase> cases;
  private final Map<String, Object> golden;
  private final List<String> tables;
  private final ModernizationAgent.Channel channel;
  private CommonTypes commons = CommonTypes.NONE;

  /**
   * 원본 쪽 기대: 케이스, 원본 결과(골든), 상태를 비교할 테이블.
   *
   * @param tables 거래 뒤 상태를 비교할 테이블(읽기 거래는 빈 목록)
   */
  record Expected(
      List<CharacterizationCase> cases,
      Map<String, Object> golden,
      List<String> tables,
      ModernizationAgent.Channel channel) {}

  TargetAttempts(
      TransactionSlice slice, String pkg, List<Path> libs, List<String> setup, Expected expected) {
    this.slice = slice;
    this.pkg = pkg;
    this.libs = List.copyOf(libs);
    this.setup = List.copyOf(setup);
    this.cases = List.copyOf(expected.cases());
    this.golden = expected.golden();
    this.tables = List.copyOf(expected.tables());
    this.channel = expected.channel();
  }

  /** 이미 모은 프로젝트의 공통 타입(D-062) — 생성 코드가 쓴 것을 원문 그대로 넣고 그 패키지도 스캔한다. */
  TargetAttempts commons(CommonTypes c) {
    this.commons = c == null ? CommonTypes.NONE : c;
    return this;
  }

  AgentReport.Attempt run(int n, GeneratedCode code, Path dir) throws IOException {
    Path src = dir.resolve("generated");
    CommonTypes.Injected inj = commons.inject(code.files());
    if (!inj.foreign().isEmpty()) {
      return failed(
          n,
          "공통 패키지 "
              + commons.pkg()
              + " 에 프로젝트에 없는 타입을 썼다: "
              + inj.foreign()
              + " — 공통 타입은 이미 있는 것만 import 해 쓰고, 새 타입은 base 패키지 "
              + pkg
              + " 에 둔다.");
    }
    write(new GeneratedCode(inj.files(), code.note()), src);
    List<Path> sources = new ArrayList<>(JavaBuild.javaFiles(src));
    if (sources.isEmpty()) {
      return failed(n, "생성 결과에 .java 파일이 없다.");
    }
    sources.add(Probes.write("TargetTxProbe", dir.resolve("probe")));
    Path classes = dir.resolve("classes");
    JavaBuild.Result r = JavaBuild.compile(sources, libs, classes, RELEASE);
    Files.writeString(dir.resolve("compile.log"), r.log(), StandardCharsets.UTF_8);
    if (!r.ok()) {
      return failed(n, "컴파일 실패:\n" + r.log());
    }
    List<Path> cp = new ArrayList<>(List.of(classes, src.resolve("src/main/resources")));
    cp.addAll(libs);
    Map<String, String> config = new LinkedHashMap<>();
    config.put("target.package", pkg);
    if (!inj.used().isEmpty()) {
      config.put("common.package", commons.pkg());
    }
    config.put("service.method", slice.serviceMethod());
    config.put("input.single", slice.inputs().isEmpty() ? "" : slice.inputs().get(0).name());
    Map<String, Object> actual = new LinkedHashMap<>();
    try (TxRunner target =
        new TxRunner("target", cp, TxRunner.TARGET_PROBE, config, setup, tables)
            .reply(MciReply.target(slice.boundary(), channel.known(), channel.loader()))) {
      for (CharacterizationCase c : cases) {
        actual.put(c.id(), target.run(c, ExternalPorts.replies(golden.get(c.id()))));
      }
    } catch (TxRunner.ProbeException e) {
      return failed(n, "새 코드를 띄우지 못했다(생성 규칙 확인): " + e.getMessage());
    }
    Files.writeString(
        dir.resolve("verify.json"),
        ModernizationAgent.casesJson(cases, golden, actual),
        StandardCharsets.UTF_8);
    return judge(n, actual);
  }

  /** 케이스별 비교와 피드백. 같은 원인이 케이스마다 되풀이되는 차이(시각 형식·MCI 응답·외부 호출)는 한 줄로 묶어 뒤에 둔다. */
  private AgentReport.Attempt judge(int n, Map<String, Object> actual) {
    List<String> failed = new ArrayList<>();
    List<CharacterizationCase> replyOnly = new ArrayList<>();
    List<CharacterizationCase> extOnly = new ArrayList<>();
    List<CharacterizationCase> timeOnly = new ArrayList<>();
    StringBuilder fb = new StringBuilder();
    int shown = 0;
    for (CharacterizationCase c : cases) {
      Object want = golden.get(c.id());
      Object got = actual.get(c.id());
      if (Objects.equals(want, got)) {
        continue;
      }
      failed.add(c.id());
      // 외부 호출(ext) 차이는 따로 묶고, 나머지 차이는 ext 를 뗀 값으로 가른다 — 포트를 빠뜨리면 모든 케이스에 붙어 다른 원인을 가린다(D-036)
      if (!Objects.equals(part(want, ExternalPorts.KEY), part(got, ExternalPorts.KEY))) {
        extOnly.add(c);
        want = without(want, ExternalPorts.KEY);
        got = without(got, ExternalPorts.KEY);
        if (Objects.equals(want, got)) {
          continue;
        }
      }
      if (timeFormatDiff(want, got, "") != null) {
        timeOnly.add(c);
      } else if (onlyDiffers(want, got, "mci")) {
        replyOnly.add(c);
      } else if (shown++ < MAX_FEEDBACK_CASES) {
        fb.append(line(c, want, got));
      }
    }
    if (!timeOnly.isEmpty()) {
      // 시각 형식 하나가 모든 케이스에 되풀이되면 값 차이(기본값 누락 등)를 가린다(D-032)
      String id = timeOnly.get(0).id();
      fb.append(group("문자열 속 시각의 형식만 다른 케이스 ", timeOnly, "나머지 값은 같다"))
          .append(' ')
          .append(
              timeFormatDiff(
                  without(golden.get(id), ExternalPorts.KEY),
                  without(actual.get(id), ExternalPorts.KEY),
                  ""))
          .append('\n');
    }
    if (!replyOnly.isEmpty()) {
      // 같은 원인(반환 타입)이 케이스마다 되풀이된다(D-030)
      String id = replyOnly.get(0).id();
      fb.append(group("MCI 응답(`mci`)만 다른 케이스 ", replyOnly, "서비스 경계 값은 같다"))
          .append(":\n  원본:   ")
          .append(clip(((Map<?, ?>) golden.get(id)).get("mci")))
          .append("\n  새 코드: ")
          .append(clip(((Map<?, ?>) actual.get(id)).get("mci")))
          .append('\n');
    }
    if (!extOnly.isEmpty()) {
      // 알림 누락·문구 차이처럼 같은 원인이 케이스마다 되풀이된다(D-034)
      String id = extOnly.get(0).id();
      fb.append(
              group(
                  "외부 연동 포트 호출(`ext`)이 다른 케이스 ",
                  extOnly,
                  "위 목록의 다른 차이는 ext 를 빼고 보였다. 포트 인터페이스를 생성자로 받아 원본과 같은 순간·같은 인자로 부르고, 구현체는 만들지 않는다(받는 값은 하네스가 원본 값을 재생한다)"))
          .append(":\n  원본:   ")
          .append(clip(((Map<?, ?>) golden.get(id)).get(ExternalPorts.KEY)))
          .append("\n  새 코드: ")
          .append(clip(((Map<?, ?>) actual.get(id)).get(ExternalPorts.KEY)))
          .append('\n');
    }
    String feedback =
        failed.isEmpty()
            ? ""
            : "특성 케이스 " + cases.size() + "개 중 " + failed.size() + "개가 원본과 다르다:\n" + fb;
    return new AgentReport.Attempt(n, true, cases.size() - failed.size(), failed, feedback);
  }

  private static String group(String title, List<CharacterizationCase> list, String note) {
    return "- "
        + title
        + list.size()
        + "개("
        + String.join(", ", list.stream().map(CharacterizationCase::id).toList())
        + ") — "
        + note
        + ". 예 "
        + list.get(0).id();
  }

  private static String line(CharacterizationCase c, Object want, Object got) {
    return "- "
        + c.id()
        + " ("
        + c.label()
        + ") 입력 "
        + AgentJson.write(c.input())
        + "\n  원본:   "
        + clip(want)
        + "\n  새 코드: "
        + clip(got)
        + '\n';
  }

  /**
   * 차이가 모두 실행 시각 표지({@code <실행 시각 형식>})가 든 문자열에서만 나는가(D-032). 그렇다면 첫 차이 {@code 경로: 원본 → 새 코드}, 아니면
   * null. 같은 값이면 null.
   */
  static String timeFormatDiff(Object want, Object got, String path) {
    if (want instanceof Map<?, ?> w && got instanceof Map<?, ?> g) {
      if (!w.keySet().equals(g.keySet())) {
        return null;
      }
      List<Object> keys = new ArrayList<>(w.keySet());
      return firstTimeDiff(
          keys.size(),
          i -> w.get(keys.get(i)),
          i -> g.get(keys.get(i)),
          i -> path.isEmpty() ? String.valueOf(keys.get(i)) : path + "." + keys.get(i));
    }
    if (want instanceof List<?> w && got instanceof List<?> g) {
      return w.size() != g.size()
          ? null
          : firstTimeDiff(w.size(), w::get, g::get, i -> path + "[" + i + "]");
    }
    return leafTimeDiff(want, got, path);
  }

  private static String leafTimeDiff(Object want, Object got, String path) {
    if (!(want instanceof String a) || !(got instanceof String b) || a.equals(b)) {
      return null;
    }
    return a.contains(Brief.TIME_TEXT) || b.contains(Brief.TIME_TEXT)
        ? "`" + path + "`: 원본 `" + a + "` → 새 코드 `" + b + "`"
        : null;
  }

  /** 다른 원소가 모두 시각 형식 차이면 첫 것, 하나라도 아니면 null. */
  private static String firstTimeDiff(
      int size, IntFunction<Object> want, IntFunction<Object> got, IntFunction<String> path) {
    String first = null;
    for (int i = 0; i < size; i++) {
      if (Objects.equals(want.apply(i), got.apply(i))) {
        continue;
      }
      String d = timeFormatDiff(want.apply(i), got.apply(i), path.apply(i));
      if (d == null) {
        return null;
      }
      first = first == null ? d : first;
    }
    return first;
  }

  private static Object part(Object v, String key) {
    return v instanceof Map<?, ?> m ? m.get(key) : null;
  }

  private static Object without(Object v, String key) {
    if (!(v instanceof Map<?, ?> m)) {
      return v;
    }
    Map<Object, Object> out = new LinkedHashMap<>(m);
    out.remove(key);
    return out;
  }

  /** 결과 키 하나(MCI 응답 {@code mci}·외부 호출 {@code ext})만 다르고 나머지(errCode·data·db …)는 같은가. */
  static boolean onlyDiffers(Object want, Object got, String key) {
    if (!(want instanceof Map<?, ?> w) || !(got instanceof Map<?, ?> g)) {
      return false;
    }
    if (Objects.equals(w.get(key), g.get(key))) {
      return false;
    }
    Map<Object, Object> a = new LinkedHashMap<>(w);
    Map<Object, Object> b = new LinkedHashMap<>(g);
    a.remove(key);
    b.remove(key);
    return a.equals(b);
  }

  private AgentReport.Attempt failed(int n, String feedback) {
    return new AgentReport.Attempt(
        n, false, 0, cases.stream().map(CharacterizationCase::id).toList(), feedback);
  }

  private static void write(GeneratedCode code, Path dir) throws IOException {
    Path base = dir.toAbsolutePath().normalize();
    for (Map.Entry<String, String> e : code.files().entrySet()) {
      Path f = base.resolve(e.getKey()).normalize();
      if (!f.startsWith(base)) {
        throw new IllegalArgumentException("생성 파일 경로가 폴더 밖을 가리킨다: " + e.getKey());
      }
      Files.createDirectories(f.getParent());
      Files.writeString(f, e.getValue(), StandardCharsets.UTF_8);
    }
  }

  private static String clip(Object v) {
    String s = AgentJson.write(v);
    return s.length() <= MAX_VALUE_CHARS ? s : s.substring(0, MAX_VALUE_CHARS) + " …";
  }
}
