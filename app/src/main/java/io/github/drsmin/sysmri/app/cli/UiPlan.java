package io.github.drsmin.sysmri.app.cli;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 실행 화면(D-139)에서 고른 것 → 차례로 돌릴 {@code sysmri} 명령들. 화면의 체크 하나가 명령줄 옵션 하나에 그대로 대응해, 각 단계는 같은 명령을
 * 터미널에서 친 것과 똑같다(화면에 그 명령을 보여 준다). 고른 것은 {@code run.json} 에 남겨 다시 띄워도 같은 옵션으로 연다.
 *
 * @param id 시스템 id(스냅샷 저장소 키)
 * @param name 보일 이름
 * @param src 소스 폴더
 * @param snapshot 이번 스냅샷 id
 * @param context 서버 문맥·결과서·소견 명령에 함께 주는 옵션(원문·기준·번들 등)
 * @param steps 차례로 돌릴 단계
 * @param choice 화면이 보낸 선택(LLM 키는 뺀 것 — 다음 실행 기본값)
 */
record UiPlan(
    String id,
    String name,
    Path src,
    String snapshot,
    List<String> context,
    List<Step> steps,
    Map<String, Object> choice) {

  /**
   * 단계 하나.
   *
   * @param key 화면이 번역해 보일 단계 열쇠(analyze·contrib·report·소견 세트 이름·llm)
   * @param label 한국어 설명
   * @param argv {@code sysmri} 다음 인자
   * @param stdout 표준 출력을 담을 파일(null 이면 로그로)
   * @param optional 실패해도 다음 단계로 간다(경고)
   * @param env 이 단계에만 줄 환경 변수(LLM 키 — 화면·기록에는 가린다)
   */
  record Step(
      String key,
      String label,
      List<String> argv,
      Path stdout,
      boolean optional,
      Map<String, String> env) {}

  /** 영어 화면에서 맡기면 단계마다 SYSMRI_LANG=en — 결과 파일·진행 줄이 영어(D-151). */
  private static List<Step> lang(Map<String, Object> req, List<Step> steps) {
    if (!"en".equals(text(req, "lang"))) {
      return steps;
    }
    List<Step> out = new ArrayList<>();
    for (Step s : steps) {
      Map<String, String> env = new LinkedHashMap<>(s.env());
      env.put("SYSMRI_LANG", "en");
      out.add(new Step(s.key(), s.label(), s.argv(), s.stdout(), s.optional(), Map.copyOf(env)));
    }
    return out;
  }

  /** 결과서 형식. */
  static final List<String> FORMATS = List.of("pdf", "xlsx", "html", "md");

  /** 소견 세트 → 결과 파일 이름. */
  static final Map<String, String> SETS = sets();

  private static final Set<String> DETAIL = Set.of("auto", "summary", "standard", "full");
  private static final Set<String> LLM = Set.of("openrouter", "openai");
  private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

  /** 파일 경로 입력 → 명령줄 옵션. */
  private static final Map<String, String> FILE_OPTIONS = fileOptions();

  private static Map<String, String> sets() {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("vulns", "vulns.txt");
    m.put("sast", "sast.xlsx");
    m.put("privacy", "privacy.xlsx");
    m.put("sql-tuning", "sql-tuning.xlsx");
    m.put("batch", "batch.xlsx");
    m.put("infra", "infra.xlsx");
    m.put("quality", "quality.xlsx");
    m.put("size", "size.xlsx");
    m.put("fix-plan", "fix-plan.md");
    return m;
  }

  private static Map<String, String> fileOptions() {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("criteria", "criteria");
    m.put("groupNames", "group-names");
    m.put("vuln", "vuln");
    m.put("vulnExceptions", "vuln-exceptions");
    m.put("sqlStats", "sql-stats");
    m.put("ddl", "ddl");
    m.put("coverage", "coverage");
    m.put("batchHistory", "batch-history");
    m.put("authors", "authors"); // 작성자 별칭 표(D-127)
    m.put("commitAuthors", "commit-authors"); // MR 스쿼시 작성자 바로잡기(D-140)
    return m;
  }

  /** 폴더 이름에서 시스템 id 후보(영숫자·._- 만, 없으면 system). */
  static String idFrom(Path src) {
    Path n = src.getFileName();
    String s = n == null ? "" : n.toString().replaceAll("[^A-Za-z0-9._-]+", "-");
    s = s.replaceAll("^[^A-Za-z0-9]+", "").replaceAll("-+$", "");
    if (s.isEmpty()) {
      return "system";
    }
    return s.length() > 64 ? s.substring(0, 64) : s;
  }

  /** 이번 스냅샷 id: {@code r20261209-091530}. */
  static String snapshotId(LocalDateTime now) {
    return "r" + now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT));
  }

  /**
   * 화면이 보낸 선택으로 계획을 짠다.
   *
   * @param prevSnapshot 같은 시스템의 지난 스냅샷(같은 저장소, 없으면 null) — 결과서·화면 "지난 분석 대비"
   * @throws IllegalArgumentException 폴더·파일이 없거나 값이 틀리다
   */
  static UiPlan of(Map<String, Object> req, UiWorkspace ws, String snapshot, String prevSnapshot) {
    Path src = folder(text(req, "src"));
    String id = text(req, "system");
    id = id == null ? idFrom(src) : id;
    if (!ID.matcher(id).matches()) {
      throw new IllegalArgumentException("시스템 id 는 영문·숫자로 시작하고 영문·숫자·._- 만 쓴다(최대 64자): " + id);
    }
    String name = text(req, "name");
    Map<String, Object> choice = new LinkedHashMap<>(req);
    choice.remove("llmKey");
    choice.put("system", id);
    List<String> ctx = context(req, src, prevSnapshot);
    Path db = ws.db(id);
    Path out = ws.resultsDir(id, snapshot);
    List<String> at = List.of("--db", db.toString(), "--system", id, "--snapshot", snapshot);
    List<Step> steps = new ArrayList<>();
    List<String> analyze =
        new ArrayList<>(
            List.of(
                "analyze",
                src.toString(),
                "--out",
                db.toString(),
                "--system",
                id,
                "--snapshot",
                snapshot));
    analyze.addAll(external(req));
    steps.add(new Step("analyze", "소스 분석·스냅샷 저장", analyze, null, false, Map.of()));
    if (flag(req, "git", true) && ContribCommand.insideGit(src)) {
      List<String> a = new ArrayList<>(List.of("contrib"));
      a.addAll(at);
      a.addAll(List.of("--root", src.toString(), "--git", src.toString()));
      a.addAll(List.of("--save-history", history(ws, id, snapshot).toString()));
      if (flag(req, "anonymize", false)) {
        a.add("--anonymize");
      }
      a.addAll(authorFiles(req));
      a.addAll(List.of("--out", out.resolve("contrib.xlsx").toString()));
      steps.add(new Step("contrib", "형상(git) 이력 모으기·기여도", a, null, true, Map.of()));
    }
    List<String> rctx = new ArrayList<>(ctx);
    if (steps.stream().anyMatch(st -> st.key().equals("contrib"))) {
      // 결과서도 contrib 단계가 남긴 이력으로(git 을 다시 부르지 않고, 작성자 표까지 얹힌 것, D-141)
      rctx.addAll(List.of("--git-history", history(ws, id, snapshot).toString()));
    }
    reports(req, name, at, rctx, out, steps);
    for (String set : list(req, "sets")) {
      String file = SETS.get(set);
      if (file == null) {
        throw new IllegalArgumentException("모르는 분석 세트: " + set + " (" + SETS.keySet() + ")");
      }
      List<String> a = new ArrayList<>(List.of(set));
      a.addAll(at);
      a.addAll(ctx);
      boolean toStdout = "vulns".equals(set);
      if (!toStdout) {
        a.addAll(List.of("--out", out.resolve(file).toString()));
      }
      steps.add(new Step(set, file, a, toStdout ? out.resolve(file) : null, true, Map.of()));
    }
    llm(req, at, ctx, out, steps);
    return new UiPlan(id, name == null ? id : name, src, snapshot, ctx, lang(req, steps), choice);
  }

  /** 기여도 단계의 작성자 별칭 표·커밋 작성자 표(D-140). */
  private static List<String> authorFiles(Map<String, Object> req) {
    List<String> a = new ArrayList<>();
    for (String k : List.of("authors", "commitAuthors")) {
      if (text(req, k) != null) {
        a.addAll(List.of("--" + FILE_OPTIONS.get(k), text(req, k)));
      }
    }
    return a;
  }

  /** 외부 도구 결과(D-144): 분석 단계에서 한 번 얹어 스냅샷에 남긴다(다음 단계는 스냅샷만 읽는다). */
  private static List<String> external(Map<String, Object> req) {
    List<String> a = new ArrayList<>();
    String sarif = text(req, "sarif");
    if (sarif != null) {
      for (String one : sarif.split(",")) {
        if (!one.isBlank() && !Files.exists(Path.of(one.trim()))) {
          throw new IllegalArgumentException("파일이 없다(sarif): " + one.trim());
        }
      }
      a.addAll(List.of("--sarif", sarif));
    }
    if (flag(req, "spotbugs", false)) {
      a.addAll(List.of("--spotbugs", "auto"));
    }
    return a;
  }

  /** contrib 단계가 남긴 이력 파일(다음 문맥이 git 을 다시 부르지 않게). */
  static Path history(UiWorkspace ws, String id, String snapshot) {
    return ws.systemDir(id).resolve("git-history-" + snapshot + ".txt");
  }

  private static void reports(
      Map<String, Object> req,
      String name,
      List<String> at,
      List<String> ctx,
      Path out,
      List<Step> steps) {
    String detail = text(req, "detail");
    if (detail != null && !DETAIL.contains(detail)) {
      throw new IllegalArgumentException("결과서 분량은 " + DETAIL + " 중 하나: " + detail);
    }
    for (String f : list(req, "formats")) {
      if (!FORMATS.contains(f)) {
        throw new IllegalArgumentException("결과서 형식은 " + FORMATS + " 중: " + f);
      }
      List<String> a = new ArrayList<>(List.of("mri-report"));
      a.addAll(at);
      a.addAll(ctx);
      a.addAll(List.of("--out", out.resolve("mri-report." + f).toString()));
      if (detail != null) {
        a.addAll(List.of("--detail", detail));
      }
      boolean en = "en".equals(text(req, "lang"));
      if (en) {
        a.addAll(List.of("--lang", "en"));
      }
      if (name != null) {
        a.addAll(
            List.of("--title", name + (en ? " System Analysis (MRI) Report" : " 시스템 분석(MRI) 결과서")));
      }
      String org = text(req, "org");
      if (org != null) {
        a.addAll(List.of("--org", org));
      }
      if (!"pdf".equals(f)) {
        a.add("--no-digest");
      }
      steps.add(new Step("report-" + f, "mri-report." + f, a, null, true, Map.of()));
    }
  }

  /** LLM 으로 SQL 개선 제안(D-104). 키는 이 단계 환경 변수로만 — 기록에 남기지 않는다. */
  private static void llm(
      Map<String, Object> req, List<String> at, List<String> ctx, Path out, List<Step> steps) {
    String provider = text(req, "llm");
    if (provider == null) {
      return;
    }
    if (!LLM.contains(provider)) {
      throw new IllegalArgumentException("LLM 은 " + LLM + " 중 하나: " + provider);
    }
    String model = text(req, "llmModel");
    if (model == null) {
      throw new IllegalArgumentException("LLM 모델 이름이 필요하다(예: baidu/ernie-5.5-flash-preview:free)");
    }
    String base = text(req, "llmBaseUrl");
    String key = text(req, "llmKey");
    Map<String, String> env = new LinkedHashMap<>();
    String prefix = "openai".equals(provider) ? "OPENAI" : "OPENROUTER";
    if (base != null) {
      env.put(prefix + "_BASE_URL", base);
    }
    if (key != null) {
      env.put(prefix + "_API_KEY", key);
    }
    List<String> a = new ArrayList<>(List.of("sql-tuning"));
    a.addAll(at);
    a.addAll(ctx);
    a.addAll(List.of("--llm", provider, "--llm-model", model));
    a.addAll(List.of("--out", out.resolve("sql-llm-suggestions.md").toString()));
    steps.add(new Step("llm", "SQL 개선 제안(LLM, 검증 전)", a, null, true, env));
  }

  /** 서버 문맥·결과서·소견이 함께 받는 옵션. git 은 contrib 단계가 남긴 이력으로 따로 잇는다. */
  private static List<String> context(Map<String, Object> req, Path src, String prevSnapshot) {
    List<String> c = new ArrayList<>(List.of("--root", src.toString()));
    for (Map.Entry<String, String> e : FILE_OPTIONS.entrySet()) {
      String v = text(req, e.getKey());
      if (v != null) {
        if (!Files.exists(Path.of(v))) {
          throw new IllegalArgumentException("파일이 없다(" + e.getValue() + "): " + v);
        }
        c.addAll(List.of("--" + e.getValue(), v));
      }
    }
    if (flag(req, "anonymize", false)) {
      c.add("--anonymize");
    }
    if (prevSnapshot != null && flag(req, "compare", true)) {
      c.addAll(List.of("--prev-snapshot", prevSnapshot));
    }
    return c;
  }

  private static Path folder(String v) {
    if (v == null) {
      throw new IllegalArgumentException("소스 폴더를 고른다");
    }
    Path p = Path.of(v).toAbsolutePath().normalize();
    if (!Files.isDirectory(p)) {
      throw new IllegalArgumentException("폴더가 없다: " + p);
    }
    return p;
  }

  static String text(Map<String, Object> req, String k) {
    Object v = req.get(k);
    return v == null || String.valueOf(v).isBlank() ? null : String.valueOf(v).strip();
  }

  static boolean flag(Map<String, Object> req, String k, boolean dflt) {
    Object v = req.get(k);
    return v == null ? dflt : Boolean.TRUE.equals(v) || "true".equals(String.valueOf(v));
  }

  static List<String> list(Map<String, Object> req, String k) {
    Object v = req.get(k);
    if (v instanceof List<?> l) {
      return l.stream().map(String::valueOf).toList();
    }
    return List.of();
  }

  /** 화면에 보일 명령 한 줄(띄어쓰기 있으면 따옴표). */
  static String commandLine(List<String> argv) {
    StringBuilder b = new StringBuilder("sysmri");
    for (String s : argv) {
      b.append(' ').append(s.isEmpty() || s.matches(".*[\\s\"&|<>^()].*") ? "\"" + s + "\"" : s);
    }
    return b.toString();
  }
}
