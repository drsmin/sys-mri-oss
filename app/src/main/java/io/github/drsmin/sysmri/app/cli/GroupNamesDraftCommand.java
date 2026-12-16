package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.mri.MriGroupNames;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.text.Tr;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code sysmri group-names-draft}(D-101): 업무명 대응표 <b>초안</b>. 폴더 묶음마다 원문에서 단서를 모아 후보 업무명 하나와 근거를
 * 주석으로 적는다. 초안은 {@code status = 초안} 이 붙어 결과서 부록에 "확인 전 초안" 으로 밝혀진다 — 사람이 확인·고친 뒤 그 줄을 지운다.
 *
 * <p>후보 순서(앞이 이긴다): ① 폴더의 {@code package-info.java} 설명 ② Swagger
 * {@code @Api(tags)}·{@code @Tag(name)} ③ 약어 사전 (폴더 이름 낱말: 내장 사전 + {@code --dict 표준단어.csv}) ④ 화면
 * {@code <title>} ⑤ 묶음 원문 주석·문자열에 자주 나온 한글 낱말(3번 이상) ⑥ 폴더 이름 그대로. 근거로 클래스 설명(javadoc)·클래스 이름 풀이·주소
 * 앞부분·화면 제목·자주 나온 낱말을 함께 적는다. 같은 입력 → 같은 초안.
 */
final class GroupNamesDraftCommand {

  private static final Pattern JAVADOC = Pattern.compile("/\\*\\*([\\s\\S]*?)\\*/");
  private static final Pattern COMMENT =
      Pattern.compile("//([^\\n]*)|/\\*([\\s\\S]*?)\\*/|\"((?:[^\"\\\\\\n]|\\\\.)*)\"");

  /** 문자열 잇기({@code "[" + API_DIV.인증 + "] 인증 API"})까지 받는 식. */
  private static final String EXPR = "((?:\"[^\"\\n]*\"|[\\w가-힣]+(?:\\.[\\w가-힣]+)*|\\s|\\+)+)";

  private static final Pattern API_TAG =
      Pattern.compile(
          "@(?:Api\\s*\\(\\s*(?:tags\\s*=\\s*)?\\{?|Tag\\s*\\(\\s*name\\s*=)\\s*" + EXPR);
  private static final Pattern OPERATION =
      Pattern.compile(
          "@(?:ApiOperation\\s*\\(\\s*(?:value\\s*=)?|Operation\\s*\\(\\s*summary\\s*=)\\s*"
              + EXPR);
  private static final Pattern PIECE = Pattern.compile("\"([^\"]*)\"|[\\w가-힣]+(?:\\.[\\w가-힣]+)*");
  private static final Pattern MAPPING =
      Pattern.compile(
          "@(?:Request|Get|Post|Put|Delete|Patch)Mapping\\s*\\(\\s*(?:(?:value|path)\\s*=\\s*)?\\{?\\s*\"([^\"]+)\"");
  private static final Pattern TITLE =
      Pattern.compile("<title>\\s*([^<]+?)\\s*</title>", Pattern.CASE_INSENSITIVE);
  private static final Pattern HANGUL = Pattern.compile("[가-힣]{2,}");
  private static final Pattern CAMEL = Pattern.compile("[A-Z]?[a-z0-9]+|[A-Z]+(?![a-z])");
  private static final List<String> JOSA =
      List.of(
          "으로", "에서", "에게", "까지", "부터", "을", "를", "이", "가", "은", "는", "의", "에", "로", "와", "과", "도");
  private static final Set<String> STOP =
      Set.of(
          "있습니다", "없습니다", "합니다", "됩니다", "입니다", "바랍니다", "하였습니다", "실패하였습니다", "확인해보시기", "해당", "경우",
          "다시", "결과값", "설정", "임시", "파일", "정보", "처리", "조회", "저장", "삭제", "수정", "등록", "목록", "결과", "오류",
          "에러", "패스", "없음", "필수", "확인", "여부", "또는", "있어서", "에서", "사용할", "그리고", "하는", "위한", "때문");
  private static final List<String> CLASS_SUFFIX =
      List.of("Controller", "Ctrl", "Action", "Servlet", "Resource", "Endpoint", "Impl", "Api");

  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;

  GroupNamesDraftCommand(PrintStream err, PatternCommands.GraphLoader loader) {
    this.err = err;
    this.loader = loader;
  }

  int run(Args a, PrintStream out) throws IOException {
    MriInput in = MriReportCommand.input(a, loader.load(a), Map.of());
    String rootArg = a.get("src") != null ? a.get("src") : a.get("root");
    Path root = rootArg == null ? null : Path.of(rootArg);
    Map<String, String> dict = dictionary(a.get("dict"));
    boolean en = CliLang.english(a);
    String date = a.get("date", today());
    String text = CliLang.in(en, () -> draft(MriGroupNames.folders(in), root, dict, date));
    text = en ? english(text) : text;

    String file = a.get("out");
    if (file == null) {
      out.print(text);
    } else {
      Files.writeString(Path.of(file), text, StandardCharsets.UTF_8);
      err.println(
          CliLang.text(en, "저장: " + file + " (초안 — 확인·고친 뒤 status 줄을 지우고 --group-names 로 준다)"));
    }
    if (root == null) {
      err.println(
          CliLang.text(en, "주의: --src 또는 --root 가 없어 원문 단서(주석·Swagger·화면 제목) 없이 사전·폴더 이름만 썼다"));
    }
    return 0;
  }

  /**
   * 영어 판(D-151): 주석과 줄 끝 주석만 영어로 바꾸고 {@code 폴더 = 업무명} 값(원문 단서)은 둔다. 초안 표시는 {@code draft}(읽을 때 초안과
   * 같다).
   */
  static String english(String text) {
    StringBuilder out = new StringBuilder();
    for (String line : text.split("\n", -1)) {
      if (line.startsWith("# ") && !line.startsWith("# ──")) {
        line = "# " + CliLang.text(true, line.substring(2)); // 머리 설명(단서 줄은 이미 영어 낱말 + 원문)
      } else if (line.startsWith("version = " + MriGroupNames.DRAFT + "@")) {
        line = "version = draft@" + line.substring(line.indexOf('@') + 1);
      } else if (line.equals("status = " + MriGroupNames.DRAFT)) {
        line = "status = draft";
      }
      out.append(line).append('\n');
    }
    return out.substring(0, out.length() - 1);
  }

  private static String today() {
    return LocalDate.now().toString();
  }

  /** 초안 본문. */
  static String draft(
      List<MriGroupNames.Folder> folders, Path root, Map<String, String> dict, String date) {
    StringBuilder s = new StringBuilder();
    s.append("# SYS-MRI 업무명 대응표 초안(D-101) — 사람이 확인·고친 뒤 쓴다.\n");
    s.append("# 줄마다 `폴더 = 업무명`. 표에 없는 묶음은 결과서에 폴더 이름 그대로 나온다. 같은 업무명을 여러 폴더에 주면 한 묶음으로 합친다.\n");
    s.append("# 값은 단서에서 고른 후보일 뿐이다(추정). 확인했으면 아래 status 줄을 지우거나 `확정` 으로 바꾼다 —\n");
    s.append(
        "# 그대로 두면 결과서 부록에 \"확인 전 초안\" 으로 밝힌다. 쓰는 법: sysmri mri-report … --group-names <이 파일>\n");
    s.append("format = ").append(MriGroupNames.FORMAT).append('\n');
    s.append("version = 초안@").append(date).append('\n');
    s.append("status = ").append(MriGroupNames.DRAFT).append('\n');
    for (MriGroupNames.Folder f : folders) {
      Evidence e = evidence(f, root, dict);
      s.append('\n');
      s.append("# ── ")
          .append(
              Tr.f(
                  "{0} · 거래 {1} · {2}",
                  f.name(), f.transactions(), f.folder().isEmpty() ? Tr.t("(폴더 없음)") : f.folder()))
          .append(" ──\n");
      for (String c : e.clues) {
        s.append("#   ").append(c).append('\n');
      }
      String key = f.name().contains(" ") ? f.folder() : f.name();
      s.append(key)
          .append(" = ")
          .append(e.candidate)
          .append("   # ")
          .append(Tr.f("후보 근거: {0}", e.why))
          .append('\n');
    }
    return s.toString();
  }

  private record Evidence(String candidate, String why, List<String> clues) {}

  /** 한 묶음 원문에서 모은 단서. */
  private static final class Scan {
    final Map<String, Integer> words = new TreeMap<>();
    final Map<String, Integer> tags = new TreeMap<>();
    final Map<String, Integer> prefixes = new TreeMap<>();
    final Set<String> docs = new LinkedHashSet<>();
    final Set<String> ops = new LinkedHashSet<>();
    final Set<String> titles = new LinkedHashSet<>();
    final Set<Path> dirs = new LinkedHashSet<>();
    String pkgInfo;

    void file(String file, Path p) {
      if (p.getParent() != null) {
        dirs.add(p.getParent());
      }
      String src = read(p);
      if (file.endsWith(".java")) {
        java(file, src, src.replaceAll("(?m)^\\s*//.*$", ""));
      } else {
        Matcher t = TITLE.matcher(src);
        if (t.find()) {
          titles.add(t.group(1).trim());
        }
      }
      words(src);
    }

    private void java(String file, String src, String code) {
      String doc = classDoc(src);
      if (doc != null) {
        docs.add(stem(file) + ": " + doc);
      }
      Matcher tm = API_TAG.matcher(code);
      while (tm.find()) {
        String t = tagName(expr(tm.group(1)));
        if (!t.isEmpty()) {
          tags.merge(t, 1, Integer::sum);
        }
      }
      Matcher m = OPERATION.matcher(code);
      while (m.find() && ops.size() < 6) {
        String o = expr(m.group(1));
        if (!o.isEmpty()) {
          ops.add(o);
        }
      }
      Matcher mm = MAPPING.matcher(code);
      while (mm.find()) {
        prefixes.merge(prefix(mm.group(1)), 1, Integer::sum);
      }
    }

    private void words(String src) {
      Matcher c = COMMENT.matcher(src);
      while (c.find()) {
        String body =
            c.group(1) != null ? c.group(1) : c.group(2) != null ? c.group(2) : c.group(3);
        Matcher h = HANGUL.matcher(body);
        while (h.find()) {
          String w = noJosa(h.group());
          if (w.length() >= 2 && !STOP.contains(w) && !w.endsWith("니다")) {
            words.merge(w, 1, Integer::sum);
          }
        }
      }
    }

    void packageInfo() {
      for (Path d : dirs) {
        Path info = d.resolve("package-info.java");
        if (pkgInfo == null && Files.isRegularFile(info)) {
          pkgInfo = classDoc(read(info));
        }
      }
    }
  }

  private static Evidence evidence(MriGroupNames.Folder f, Path root, Map<String, String> dict) {
    Scan s = new Scan();
    for (String file : f.files()) {
      Path p = root == null ? null : root.resolve(file);
      if (p != null && Files.isRegularFile(p)) {
        s.file(file, p);
      }
    }
    s.packageInfo();
    String leaf = f.name().substring(f.name().lastIndexOf('/') + 1);
    String folderWord = expand(leaf, dict);
    List<String> clues = clues(f, s, leaf, folderWord, dict);
    return choose(s, leaf, folderWord, clues);
  }

  private static List<String> clues(
      MriGroupNames.Folder f, Scan s, String leaf, String folderWord, Map<String, String> dict) {
    List<String> classes = new ArrayList<>();
    for (String file : f.files()) {
      if (file.endsWith(".java") && classes.size() < 6) {
        String st = stem(file);
        String ex = expand(trimSuffix(st), dict);
        classes.add(ex == null ? st : st + "(" + ex + ")");
      }
    }
    List<String> clues = new ArrayList<>();
    add(clues, "package-info: ", s.pkgInfo);
    add(clues, Tr.t("Swagger 태그: "), s.tags.isEmpty() ? null : top(s.tags, 3));
    add(clues, Tr.t("약어 사전: "), folderWord == null ? null : leaf + " → " + folderWord);
    add(
        clues,
        Tr.t("클래스: "),
        classes.isEmpty() ? null : String.join(", ", classes) + (f.files().size() > 6 ? " …" : ""));
    s.docs.stream().limit(4).forEach(d -> clues.add(Tr.t("설명: ") + d));
    add(clues, Tr.t("API 설명: "), joined(s.ops));
    add(clues, Tr.t("주소: "), s.prefixes.isEmpty() ? null : top(s.prefixes, 3));
    add(clues, Tr.t("화면 제목: "), joined(s.titles));
    add(clues, Tr.t("자주 나온 낱말: "), s.words.isEmpty() ? null : top(s.words, 6));
    return clues;
  }

  private static void add(List<String> clues, String label, String value) {
    if (value != null) {
      clues.add(label + value);
    }
  }

  private static String joined(Set<String> values) {
    return values.isEmpty() ? null : String.join(" · ", values.stream().limit(4).toList());
  }

  private static Evidence choose(Scan s, String leaf, String folderWord, List<String> clues) {
    if (s.pkgInfo != null) {
      return new Evidence(clean(s.pkgInfo), Tr.t("package-info 설명"), clues);
    }
    if (!s.tags.isEmpty()) {
      return new Evidence(topKey(s.tags), Tr.t("Swagger 태그"), clues);
    }
    if (folderWord != null) {
      return new Evidence(folderWord, Tr.t("약어 사전"), clues);
    }
    if (!s.titles.isEmpty()) {
      return new Evidence(s.titles.iterator().next(), Tr.t("화면 제목"), clues);
    }
    String best = topKey(s.words);
    if (best != null && s.words.get(best) >= 3) {
      return new Evidence(best, Tr.f("자주 나온 낱말({0}번)", s.words.get(best)), clues);
    }
    clues.add(Tr.t("단서 없음 — 업무명을 직접 적는다"));
    return new Evidence(leaf, Tr.t("없음(폴더 이름 그대로)"), clues);
  }

  /** 클래스(또는 package-info) 설명의 첫 문장. */
  static String classDoc(String src) {
    int cls = indexOfDecl(src);
    String last = null;
    Matcher m = JAVADOC.matcher(src);
    while (m.find()) {
      if (cls >= 0 && m.start() > cls) {
        break;
      }
      last = m.group(1);
    }
    return last == null ? null : firstSentence(last);
  }

  private static String firstSentence(String javadoc) {
    StringBuilder b = new StringBuilder();
    for (String line : javadoc.split("\n")) {
      String l = line.strip().replaceFirst("^\\*+\\s*", "");
      if (l.startsWith("@")) {
        break;
      }
      if (!l.isEmpty()) {
        b.append(b.isEmpty() ? "" : " ").append(l);
      }
    }
    String t = b.toString().replaceAll("<[^>]+>", "").strip();
    int dot = t.indexOf(". ");
    t = dot > 0 ? t.substring(0, dot) : t;
    t = t.endsWith(".") ? t.substring(0, t.length() - 1) : t;
    if (t.isEmpty()) {
      return null;
    }
    return t.length() > 80 ? t.substring(0, 80) + "…" : t;
  }

  private static int indexOfDecl(String src) {
    Matcher m = Pattern.compile("\\b(class|interface|enum|record|package)\\s+\\w").matcher(src);
    int at = -1;
    while (m.find()) {
      if (!m.group(1).equals("package")) {
        return m.start();
      }
      at = src.length();
    }
    return at;
  }

  /** package-info 설명에서 "패키지" 같은 꼬리를 뗀 후보. */
  private static String clean(String doc) {
    String t = doc.replaceAll("\\s*(관련\\s*)?(패키지|package|모듈)\\s*$", "").strip();
    return t.isEmpty() ? doc : t;
  }

  private static String prefix(String path) {
    String[] parts = path.replaceAll("^/+", "").split("/");
    return parts.length >= 2 ? "/" + parts[0] + "/" + parts[1] : "/" + parts[0];
  }

  private static String noJosa(String w) {
    for (String j : JOSA) {
      if (w.length() > j.length() + 1 && w.endsWith(j)) {
        return w.substring(0, w.length() - j.length());
      }
    }
    return w;
  }

  /** 문자열 잇기 식을 글로: 문자열은 그대로, 상수는 마지막 이름({@code API_DIV.인증} → 인증). */
  static String expr(String e) {
    StringBuilder b = new StringBuilder();
    Matcher m = PIECE.matcher(e);
    while (m.find()) {
      if (m.group(1) != null) {
        b.append(m.group(1));
      } else {
        String id = m.group();
        b.append(id.substring(id.lastIndexOf('.') + 1));
      }
    }
    return b.toString().strip();
  }

  /** 태그에서 {@code [분류]} 머리·{@code API} 꼬리를 뗀다. */
  static String tagName(String t) {
    String s = t.replaceAll("^\\[[^\\]]*\\]\\s*", "").replaceAll("(?i)\\s*api$", "").strip();
    return s.isEmpty() ? t.strip() : s;
  }

  private static String top(Map<String, Integer> m, int n) {
    return String.join(
        ", ", sorted(m).stream().limit(n).map(e -> e.getKey() + "(" + e.getValue() + ")").toList());
  }

  private static String topKey(Map<String, Integer> m) {
    List<Map.Entry<String, Integer>> s = sorted(m);
    return s.isEmpty() ? null : s.get(0).getKey();
  }

  private static List<Map.Entry<String, Integer>> sorted(Map<String, Integer> m) {
    List<Map.Entry<String, Integer>> s = new ArrayList<>(m.entrySet());
    s.sort(
        Comparator.<Map.Entry<String, Integer>>comparingInt(e -> -e.getValue())
            .thenComparing(Map.Entry::getKey));
    return s;
  }

  private static String stem(String file) {
    String n = file.substring(file.lastIndexOf('/') + 1);
    int dot = n.lastIndexOf('.');
    return dot > 0 ? n.substring(0, dot) : n;
  }

  private static String trimSuffix(String cls) {
    for (String s : CLASS_SUFFIX) {
      if (cls.endsWith(s) && cls.length() > s.length()) {
        return cls.substring(0, cls.length() - s.length());
      }
    }
    return cls;
  }

  /** 이름 낱말(camelCase·_·-)을 사전으로 풀어 잇는다. 하나라도 모르면 null. */
  static String expand(String name, Map<String, String> dict) {
    String whole = dict.get(name.toLowerCase(Locale.ROOT));
    if (whole != null) {
      return whole;
    }
    List<String> out = new ArrayList<>();
    for (String part : name.split("[_\\-]")) {
      Matcher m = CAMEL.matcher(part);
      while (m.find()) {
        String w = dict.get(m.group().toLowerCase(Locale.ROOT));
        if (w == null) {
          return null;
        }
        out.add(w);
      }
    }
    return out.isEmpty() ? null : String.join(" ", out);
  }

  /** 내장 약어 사전 위에 {@code --dict} 파일(뒤가 이긴다). 줄 = {@code 약어 = 한글} 또는 CSV 두 칸(어느 쪽이 한글이든). */
  static Map<String, String> dictionary(String files) throws IOException {
    Map<String, String> d = new LinkedHashMap<>();
    try (InputStream s = GroupNamesDraftCommand.class.getResourceAsStream("group-words.txt")) {
      if (s != null) {
        parseDict(new String(s.readAllBytes(), StandardCharsets.UTF_8), d);
      }
    }
    if (files != null) {
      for (String f : files.split(",")) {
        if (f.isBlank()) {
          continue;
        }
        Path p = Path.of(f.trim());
        if (!Files.isRegularFile(p)) {
          throw new CliException("약어 사전 파일이 없다: " + p);
        }
        parseDict(Files.readString(p, StandardCharsets.UTF_8), d);
      }
    }
    return d;
  }

  static void parseDict(String text, Map<String, String> d) {
    for (String raw : text.split("\r?\n")) {
      String line = raw.strip();
      if (line.isEmpty() || line.startsWith("#")) {
        continue;
      }
      String[] kv = line.contains("=") ? line.split("=", 2) : line.split("[,\t]");
      if (kv.length < 2) {
        continue;
      }
      String x = kv[0].strip().replace("\"", "");
      String y = kv[1].strip().replace("\"", "");
      if (HANGUL.matcher(x).find() && !HANGUL.matcher(y).find()) {
        String t = x;
        x = y;
        y = t;
      }
      if (!x.isEmpty() && !y.isEmpty() && !HANGUL.matcher(x).find()) {
        d.put(x.toLowerCase(Locale.ROOT), y);
      }
    }
  }

  private static String read(Path p) {
    try {
      byte[] b = Files.readAllBytes(p);
      String s = new String(b, StandardCharsets.UTF_8);
      return s.indexOf('\uFFFD') >= 0
          ? new String(b, java.nio.charset.Charset.forName("MS949"))
          : s;
    } catch (IOException | RuntimeException e) {
      return "";
    }
  }
}
