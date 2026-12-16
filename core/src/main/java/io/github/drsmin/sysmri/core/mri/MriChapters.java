package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;
import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.difficulty.Component;
import io.github.drsmin.sysmri.core.difficulty.DifficultyMaps;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.ModuleScore;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriReport.Bar;
import io.github.drsmin.sysmri.core.mri.MriReport.Bars;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Cards;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.mri.MriReport.Table;
import io.github.drsmin.sysmri.core.mri.MriReport.Text;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.stack.EolStatus;
import io.github.drsmin.sysmri.core.stack.StackItem;
import io.github.drsmin.sysmri.core.stack.StackVuln;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.stack.VulnChanges;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 결과서의 장(D-063): 개요·종합 소견·기술 스택·시스템 구조. 거래 흐름부터 부록까지는 {@link MriFlowChapters}. 장마다 표는 core 의 기존
 * 결과(스택·분류·CRUD·난이도)에서 바로 만든다.
 */
final class MriChapters {

  private static final Pattern LINE_SUFFIX = Pattern.compile(":\\d+$");

  static final Map<String, String> CATEGORY =
      Map.ofEntries(
          Map.entry("LANGUAGE", "언어"),
          Map.entry("FRAMEWORK", "프레임워크"),
          Map.entry("PERSISTENCE", "영속성"),
          Map.entry("DBMS", "DBMS"),
          Map.entry("DBMS_DRIVER", "DB 드라이버"),
          Map.entry("CONNECTION_POOL", "커넥션 풀"),
          Map.entry("MIDDLEWARE", "미들웨어"),
          Map.entry("WAS", "WAS"),
          Map.entry("SERVLET", "서블릿"),
          Map.entry("SCREEN", "화면 기술"),
          Map.entry("LIBRARY", "라이브러리"),
          Map.entry("BUILD", "빌드"));

  private static final Map<String, String> EOL_LABEL =
      Map.of("EOL", "지원 종료", "VULNERABLE", "취약", "LEGACY", "구식");

  private final MriInput in;
  private final int limit;
  private final MriDetail detail;
  private final MriFlowChapters rest;

  MriChapters(MriInput in, int limit) {
    this(in, limit, MriDetail.FULL);
  }

  MriChapters(MriInput in, int limit, MriDetail detail) {
    this.in = in;
    this.limit = limit;
    this.detail = detail;
    this.rest = new MriFlowChapters(in, limit, detail);
  }

  /** 위치({@code 파일:줄})의 파일 부분. */
  static String fileOf(String location) {
    if (location == null || location.isBlank()) {
      return "";
    }
    return LINE_SUFFIX.matcher(location.trim()).replaceFirst("");
  }

  /** 행 상한을 넘으면 잘라 표 블록으로. */
  static Table table(
      String caption, String note, List<String> header, List<List<String>> rows, int limit) {
    return table(caption, note, header, rows, limit, -1);
  }

  static Table table(
      String caption,
      String note,
      List<String> header,
      List<List<String>> rows,
      int limit,
      int toneColumn) {
    List<List<String>> cut = rows.size() > limit ? rows.subList(0, limit) : rows;
    String n = note;
    if (rows.size() > limit) {
      String more = f("상위 {0}건만 싣는다(전체 {1}건은 xlsx 부록).", limit, rows.size());
      n = n.isEmpty() ? more : n + " " + more;
    }
    return new Table(new Sheet(caption, n, header, cut), rows.size(), toneColumn);
  }

  /**
   * 간추린 표(D-100): 본문엔 상위 {@code top} 행만, 잘렸으면 전체 행은 바로 뒤 {@link MriReport.SheetOnly} 로 xlsx·md 에. 안
   * 잘리면 표 하나.
   */
  static List<Block> brief(
      String caption,
      String note,
      List<String> header,
      List<List<String>> rows,
      int top,
      int toneColumn) {
    if (rows.size() <= top) {
      return List.of(table(caption, note, header, rows, top, toneColumn));
    }
    String more = f("상위 {0}건만 싣는다(전체 {1}건은 xlsx '{2}' 시트).", top, rows.size(), t(caption));
    List<List<String>> cut = rows.subList(0, top);
    return List.of(
        new Table(
            new Sheet(caption, note.isEmpty() ? more : note + " " + more, header, cut),
            rows.size(),
            toneColumn),
        new MriReport.SheetOnly(new Sheet(caption, note, header, rows)));
  }

  /** 본문에 싣지 않고 xlsx·md 에만(D-100). */
  static MriReport.SheetOnly sheetOnly(
      String caption, String note, List<String> header, List<List<String>> rows) {
    return new MriReport.SheetOnly(new Sheet(caption, note, header, rows));
  }

  /** 장 문장 한 문단. 기준 값이 비면 문단을 뺀다(D-083·D-086). */
  static void text(List<Block> b, String s) {
    if (!s.isEmpty()) {
      b.add(new Text(s));
    }
  }

  /** 한 문단을 이루는 기준 조각(D-087)을 빈칸 하나로 잇는다. 빈 조각은 건너뛴다. */
  static String join(String... parts) {
    StringBuilder sb = new StringBuilder();
    for (String p : parts) {
      if (!p.isEmpty()) {
        sb.append(sb.isEmpty() ? "" : " ").append(p);
      }
    }
    return sb.toString();
  }

  // ── 1. 개요 ──

  /** {@code size} = 시스템 규모(D-128, 없으면 null) — 개요 표 두 줄. */
  Chapter overview(io.github.drsmin.sysmri.core.size.Size size) {
    List<Block> b = new ArrayList<>();
    b.add(new Heading("목적"));
    text(b, in.criteria().text("overview.purpose"));
    b.add(new Heading("분석 범위"));
    List<List<String>> rows = new ArrayList<>();
    in.meta().forEach((k, v) -> rows.add(List.of(k, v)));
    rows.add(List.of("분석 파일", f("{0}개", MriReports.files(in))));
    MriSizeChapter.overviewRows(size, rows); // 소스·기능 규모(D-128)
    if (in.hasPrevious()) {
      String prev =
          in.previous() != null
              ? MriDiff.label(in.previous())
              : f("{0} · 요지 파일", in.previousDigest().label());
      rows.add(List.of("지난 분석", f("{0} (3장 '지난 분석 대비')", prev)));
    }
    rows.add(List.of("모듈", modules()));
    rows.add(
        List.of(
            "그래프", f("노드 {0}개 · 연결 {1}개", in.graph().nodes().size(), in.graph().edges().size())));
    rows.add(List.of("패턴 규칙", in.patterns().rules().version()));
    rows.add(List.of("난이도 가중치", in.difficulty().weights().version()));
    if (!in.stack().eolAsOf().isEmpty()) {
      rows.add(List.of("지원 종료 목록 기준일", String.join(", ", in.stack().eolAsOf())));
    }
    rows.add(List.of("취약점(CVE) 데이터", vulnSource(in.stack())));
    b.add(table("분석 범위", "", List.of("항목", "내용"), rows, Integer.MAX_VALUE));
    b.add(new Heading("분석 방법"));
    text(b, in.criteria().text("overview.method"));
    return new Chapter("분석 개요", b);
  }

  private String modules() {
    List<ModuleScore> ms = in.difficulty().modules();
    if (ms.isEmpty()) {
      return "-";
    }
    return f(
        "{0}개 ({1})", ms.size(), String.join(", ", ms.stream().map(ModuleScore::module).toList()));
  }

  // ── 2. 종합 소견 ──

  Chapter summary(List<Metric> metrics, List<Finding> findings) {
    List<Block> b = new ArrayList<>();
    b.add(new Cards(MriReports.cards(in, metrics)));
    b.add(new Heading("주요 소견"));
    if (findings.isEmpty()) {
      text(b, in.criteria().text("summary.none"));
    }
    List<List<String>> rows = new ArrayList<>();
    for (int i = 0; i < findings.size(); i++) {
      Finding f = findings.get(i);
      rows.add(List.of(String.valueOf(i + 1), f.level(), f.area(), f.finding(), f.action()));
    }
    if (!rows.isEmpty()) {
      b.add(
          table(
              "주요 소견",
              in.criteria().levelNote(),
              List.of("No", "중요도", "분야", "소견", "권고"),
              rows,
              Integer.MAX_VALUE,
              1));
    }
    if (detail.brief()) {
      MriBrief.summary(in, rest.groups(), limit, b);
    }
    b.add(new Heading("현대화 단계 제안"));
    b.add(new Text(rest.phaseText()));
    b.add(rest.phaseTable());
    return new Chapter("종합 소견", b);
  }

  /** 현대화 난이도 장 첫머리: 시스템 점수와 구성 요소. */
  List<Metric> difficultyCards() {
    DifficultyResult d = in.difficulty();
    List<Metric> m = new ArrayList<>();
    m.add(
        new Metric(
            "현대화 난이도",
            f("{0}점", d.score()),
            in.criteria()
                .metricNote(
                    "grade",
                    Map.of(
                        "score",
                        String.valueOf(d.score()),
                        "grade",
                        in.criteria().grade(d.score()))),
            in.criteria().tone(d.score())));
    for (Component c : Component.values()) {
      int v = d.components().getOrDefault(c, 0);
      String note =
          in.criteria()
              .metricNote(
                  "component",
                  Map.of(
                      "score", String.valueOf(v), "weight", String.valueOf(d.weights().weight(c))));
      m.add(new Metric(c.label(), f("{0}점", v), note, in.criteria().tone(v)));
    }
    return m;
  }

  // ── 3. 기술 스택 ──

  Chapter stack() {
    TechStack s = in.stack();
    List<Block> b = new ArrayList<>();
    text(
        b,
        in.criteria()
            .text(
                "stack.intro",
                Map.of(
                    "items",
                    String.valueOf(s.items().size()),
                    "flagged",
                    String.valueOf(s.flagged().size()),
                    "asOf",
                    s.eolAsOf().isEmpty() ? "" : f("(기준일 {0})", String.join(", ", s.eolAsOf())))));
    s.syntaxAboveTarget().ifPresent(c -> b.add(new Text("⚠ " + c.message() + ".")));
    List<List<String>> rows = new ArrayList<>();
    for (StackItem i : s.items()) {
      rows.add(
          List.of(
              CATEGORY.getOrDefault(i.category(), i.category()),
              i.name(),
              i.versions().isEmpty() ? "-" : String.join(", ", i.versions()),
              status(i),
              eolNote(i),
              evidence(i)));
    }
    List<String> header = List.of("분류", "기술", "버전", "상태", "판정 근거", "발견 위치");
    String note = in.criteria().text("stack.table.note");
    if (detail.brief() && !s.flagged().isEmpty() && s.flagged().size() < rows.size()) {
      // 간추린 결과서(D-100): 본문엔 손볼 것만, 정상 포함 전체는 xlsx
      List<List<String>> flagged = rows.stream().filter(r -> !r.get(3).equals("정상")).toList();
      List<List<String>> cut = flagged.subList(0, Math.min(limit, flagged.size()));
      b.add(
          new Table(
              new Sheet(
                  "기술 스택",
                  join(
                      note,
                      f(
                          "지원 종료·취약·구식 {0}건만 싣는다(정상 포함 전체 {1}건은 xlsx '기술 스택' 시트).",
                          flagged.size(), rows.size())),
                  header,
                  cut),
              rows.size(),
              3));
      b.add(sheetOnly("기술 스택", note, header, rows));
    } else {
      b.add(table("기술 스택", note, header, rows, limit, 3));
    }
    vulnSection(s, b);
    return new Chapter("기술 스택", b);
  }

  /** 개요 표의 취약점 데이터 칸: 기준일·출처, 번들이 없으면 그 사실. */
  static String vulnSource(TechStack s) {
    if (s.vulnBundle().isEmpty()) {
      return "오프라인 번들 없음(지원 종료 목록의 대표 취약점만 판정)";
    }
    return f(
            "기준일 {0} · {1} · 공지 {2}줄",
            s.vulnAsOf(),
            s.vulnBundle().meta().getOrDefault("source", ""),
            s.vulnBundle().advisories().size())
        + (s.vulnChanges().available()
            ? f(" · 지난 번들 기준일 {0} 대비", s.vulnChanges().previous().asOf())
            : "")
        + (s.exceptions().isEmpty()
            ? ""
            : f(
                " · 예외 목록 {0}줄(만료 판정 {1})",
                s.exceptions().entries().size(), s.exceptions().today()))
        + (s.jarHashes().isEmpty() ? "" : f(" · jar 해시 대응표 {0}개", s.jarHashes().hashes()));
  }

  /** 알려진 취약점(D-066): 번들과 맞은 공지를 심각도 순으로. 같은 공지·좌표·버전은 근거 위치를 모아 한 줄. */
  private void vulnSection(TechStack s, List<Block> b) {
    MriCriteria k = in.criteria();
    b.add(new Heading("알려진 취약점(CVE)"));
    if (s.vulnBundle().isEmpty()) {
      text(b, k.text("vuln.none"));
      return;
    }
    Map<String, List<StackVuln>> groups = new LinkedHashMap<>();
    for (StackVuln v : s.vulnerabilities()) {
      groups
          .computeIfAbsent(
              v.match().advisory().id() + "\t" + v.match().coord() + "\t" + v.match().version(),
              x -> new ArrayList<>())
          .add(v);
    }
    long ids = s.vulnerabilities().stream().map(v -> v.match().advisory().id()).distinct().count();
    text(
        b,
        join(
            k.text(
                "vuln.intro",
                Map.of(
                    "source",
                    vulnSource(s),
                    "advisories",
                    String.valueOf(ids),
                    "locations",
                    String.valueOf(s.vulnerabilities().size()))),
            s.exceptedVulnerabilities().isEmpty() ? "" : k.text("vuln.intro.excepted"),
            s.hashResolvedJars() > 0
                ? k.text("vuln.hashes", Map.of("count", String.valueOf(s.hashResolvedJars())))
                : "",
            s.guessedJars().isEmpty()
                ? ""
                : k.text("vuln.guessed", Map.of("count", String.valueOf(s.guessedJars().size())))));
    if (!groups.isEmpty()) {
      if (detail.brief()) {
        MriBrief.vulnByLibrary(groups.values(), limit, b);
      }
      hitTable(groups, b);
    }
    exceptedSection(s, b);
    changeSection(s, b);
  }

  /** 예외 처리된 취약점(D-070): 승인자·만료일·사유와 함께 따로. 쓰이지 않은 예외 줄도 알린다. */
  private void exceptedSection(TechStack s, List<Block> b) {
    if (s.exceptions().isEmpty()) {
      return;
    }
    MriCriteria k = in.criteria();
    b.add(new Heading("예외 처리된 취약점"));
    List<StackVuln> ex = s.exceptedVulnerabilities();
    long expired = s.vulnerabilities().stream().filter(v -> v.exception() != null).count();
    text(
        b,
        join(
            k.text(
                "vuln.excepted.intro",
                Map.of(
                    "entries",
                    String.valueOf(s.exceptions().entries().size()),
                    "today",
                    String.valueOf(s.exceptions().today()),
                    "count",
                    String.valueOf(ex.size()))),
            expired > 0
                ? k.text("vuln.excepted.expired", Map.of("count", String.valueOf(expired)))
                : "",
            s.unusedExceptions().isEmpty()
                ? ""
                : k.text(
                    "vuln.excepted.unused",
                    Map.of(
                        "count",
                        String.valueOf(s.unusedExceptions().size()),
                        "list",
                        s.unusedExceptions().stream()
                            .map(e -> e.id() + " " + e.target())
                            .collect(java.util.stream.Collectors.joining(", "))))));
    if (ex.isEmpty()) {
      return;
    }
    List<List<String>> rows = new ArrayList<>();
    for (StackVuln v : ex) {
      var x = v.exception();
      rows.add(
          List.of(
              SEVERITY.getOrDefault(
                  v.match().advisory().severity(), v.match().advisory().severity()),
              v.match().advisory().primaryId(),
              v.match().coord()
                  + (x.entry().modules().isEmpty()
                      ? ""
                      : f(" · 모듈 {0}만", String.join(",", x.entry().modules()))),
              v.match().version(),
              x.entry().approver(),
              x.entry().expires() + (x.expiresSoon() ? f(" ({0}일 남음)", x.daysLeft()) : ""),
              x.entry().reason(),
              v.location()));
    }
    b.add(
        table(
            "예외 처리된 취약점",
            k.text(
                "vuln.excepted.table.note",
                Map.of("days", String.valueOf(s.exceptions().soonDays()))),
            List.of("심각도", "CVE", "라이브러리", "버전", "승인자", "만료일", "사유", "발견 위치"),
            rows,
            limit,
            0));
  }

  private void hitTable(Map<String, List<StackVuln>> groups, List<Block> b) {
    List<List<String>> rows = new ArrayList<>();
    for (List<StackVuln> g : groups.values()) {
      StackVuln v = g.get(0);
      String where = g.size() == 1 ? v.location() : f("{0} 외 {1}곳", v.location(), g.size() - 1);
      rows.add(
          List.of(
              SEVERITY.getOrDefault(
                  v.match().advisory().severity(), v.match().advisory().severity()),
              v.match().advisory().primaryId(),
              v.match().coord() + (v.match().exact() ? "" : f(" (artifactId 추정)")),
              v.match().version(),
              v.match().fixed().isEmpty() ? "-" : f("{0} 이상", v.match().fixed()),
              v.match().advisory().summary()
                  + (v.exception() == null
                      ? ""
                      : f(
                          " [예외 만료 {0} · {1} — 재검토]",
                          v.exception().entry().expires(), v.exception().entry().approver())),
              where));
    }
    List<String> header = List.of("심각도", "CVE", "라이브러리", "버전", "고친 버전", "내용", "발견 위치");
    if (detail.brief()) {
      b.addAll(
          brief(
              "알려진 취약점",
              in.criteria().text("vuln.table.note"),
              header,
              rows,
              Math.min(MriDetail.TOP, limit),
              0));
      return;
    }
    b.add(table("알려진 취약점", in.criteria().text("vuln.table.note"), header, rows, limit, 0));
  }

  /** 지난 번들 대비(D-068): 새로 걸림·바뀜·해소를 공지·좌표·버전마다 한 줄로(근거 위치는 모은다). 정기 반입 뒤 "이번에 새로 생긴 것" 보고용. */
  private void changeSection(TechStack s, List<Block> b) {
    VulnChanges vc = s.vulnChanges();
    if (!vc.available()) {
      return;
    }
    MriCriteria k = in.criteria();
    b.add(new Heading("지난 번들 대비 바뀐 취약점"));
    Map<VulnChanges.Kind, Integer> ads = vc.advisoryCounts();
    Map<String, String> cv = new LinkedHashMap<>();
    cv.put("previous", String.valueOf(vc.previous().asOf()));
    cv.put("current", String.valueOf(s.vulnAsOf()));
    cv.put("new", String.valueOf(ads.get(VulnChanges.Kind.NEW)));
    cv.put("changed", String.valueOf(ads.get(VulnChanges.Kind.CHANGED)));
    cv.put("resolved", String.valueOf(ads.get(VulnChanges.Kind.RESOLVED)));
    cv.put("unchanged", String.valueOf(vc.unchanged()));
    text(
        b,
        join(
            k.text("vuln.changes.intro", cv),
            vc.reversed() ? k.text("vuln.changes.reversed") : ""));
    Map<String, List<VulnChanges.Change>> groups = new LinkedHashMap<>();
    for (VulnChanges.Change c : vc.changes()) {
      StackVuln v = c.vuln();
      groups
          .computeIfAbsent(
              c.kind()
                  + "\t"
                  + v.match().advisory().id()
                  + "\t"
                  + v.match().coord()
                  + "\t"
                  + v.match().version(),
              x -> new ArrayList<>())
          .add(c);
    }
    if (groups.isEmpty()) {
      text(b, k.text("vuln.changes.same"));
      return;
    }
    List<List<String>> rows = new ArrayList<>();
    for (List<VulnChanges.Change> g : groups.values()) {
      VulnChanges.Change c = g.get(0);
      StackVuln v = c.vuln();
      String where = g.size() == 1 ? v.location() : f("{0} 외 {1}곳", v.location(), g.size() - 1);
      rows.add(
          List.of(
              t(CHANGE.get(c.kind())),
              SEVERITY.getOrDefault(
                  v.match().advisory().severity(), v.match().advisory().severity()),
              v.match().advisory().primaryId(),
              v.match().coord(),
              v.match().version(),
              c.kind() == VulnChanges.Kind.RESOLVED || v.match().fixed().isEmpty()
                  ? "-"
                  : f("{0} 이상", v.match().fixed()),
              c.reason(),
              where));
    }
    b.add(
        table(
            "지난 번들 대비",
            k.text("vuln.changes.table.note"),
            List.of("구분", "심각도", "CVE", "라이브러리", "버전", "고친 버전", "사유", "발견 위치"),
            rows,
            limit,
            1));
  }

  static final Map<VulnChanges.Kind, String> CHANGE =
      Map.of(
          VulnChanges.Kind.NEW, "새로 걸림",
          VulnChanges.Kind.CHANGED, "바뀜",
          VulnChanges.Kind.RESOLVED, "해소");

  static final Map<String, String> SEVERITY =
      Map.of("CRITICAL", "치명", "HIGH", "높음", "MEDIUM", "중간", "LOW", "낮음", "UNKNOWN", "모름");

  private static String status(StackItem i) {
    if (i.eol().isEmpty()) {
      return "정상";
    }
    return EOL_LABEL.getOrDefault(i.eol().get(0).status(), i.eol().get(0).status());
  }

  private static String eolNote(StackItem i) {
    if (i.eol().isEmpty()) {
      return "";
    }
    EolStatus e = i.eol().get(0);
    return (e.since() == null || e.since().isBlank() || e.since().equals("-")
            ? ""
            : e.since() + " ")
        + t(e.note());
  }

  private static String evidence(StackItem i) {
    if (i.evidence().isEmpty()) {
      return "";
    }
    String first = i.evidence().get(0).location();
    return i.evidence().size() == 1 ? first : f("{0} 외 {1}곳", first, i.evidence().size() - 1);
  }

  // ── 4. 시스템 구조 ──

  Chapter structure() {
    List<Block> b = new ArrayList<>();
    text(b, in.criteria().text("structure.intro"));
    MriReport.Diagram map = MriModuleMap.build(in);
    if (map != null) {
      b.add(map);
    }
    b.add(moduleTable());
    b.add(new Heading("구성 요소"));
    MriVoice v = in.criteria().voice();
    List<List<String>> rows = new ArrayList<>();
    rows.add(List.of(v.term("card.entry"), count(NodeKind.ENTRYPOINT), v.term("part.entry")));
    String langs = languages(NodeKind.TYPE);
    rows.add(
        List.of(
            "클래스",
            count(NodeKind.TYPE),
            (langs.isEmpty() ? "" : langs + " ") + t(v.term("part.type"))));
    rows.add(List.of("메서드", count(NodeKind.FUNCTION), v.term("part.function")));
    rows.add(List.of("SQL", count(NodeKind.QUERY), v.term("part.query")));
    rows.add(List.of("테이블", count(NodeKind.TABLE), "SQL 이 읽고 쓰는 테이블"));
    if (!in.crud().transactions().isEmpty()) {
      rows.add(
          List.of(
              v.term("tx"), String.valueOf(in.crud().transactions().size()), v.term("part.tx")));
    }
    b.add(table("구성 요소", "", List.of("종류", "개수", "설명"), rows, Integer.MAX_VALUE));
    b.add(new Heading("연결 신뢰도"));
    b.add(confidenceBars());
    text(b, in.criteria().text("structure.confidence"));
    return new Chapter("시스템 구조", b);
  }

  private String count(NodeKind k) {
    return String.valueOf(MriReports.count(in, k));
  }

  /** 그 종류 노드의 언어 표시 이름({@code Java}·{@code Python}·{@code Java·Python}, 말투 D-110 의 label). */
  private String languages(NodeKind k) {
    java.util.Set<String> ids = new java.util.TreeSet<>();
    in.graph().nodes().values().stream()
        .filter(n -> n.kind() == k && n.language() != null && !n.language().isEmpty())
        .forEach(n -> ids.add(n.language()));
    return in.criteria().voice().languages(ids);
  }

  private Table moduleTable() {
    List<List<String>> rows = new ArrayList<>();
    for (ModuleScore m : in.difficulty().modules()) {
      rows.add(
          List.of(
              m.module(),
              String.valueOf(nodes(m.module(), NodeKind.TYPE)),
              String.valueOf(nodes(m.module(), NodeKind.FUNCTION)),
              String.valueOf(nodes(m.module(), NodeKind.QUERY)),
              String.valueOf(nodes(m.module(), NodeKind.ENTRYPOINT)),
              String.valueOf(m.transactions()),
              m.shared() ? "공유" : "",
              String.valueOf(m.score())));
    }
    return table(
        "모듈",
        in.criteria().text("structure.modules.note"),
        List.of("모듈", "클래스", "메서드", "SQL", in.criteria().voice().term("screen"), "거래", "공유", "난이도"),
        rows,
        limit,
        7);
  }

  private long nodes(String module, NodeKind k) {
    String prefix = module.equals(".") ? "" : module + "/";
    return in.graph().nodes().values().stream()
        .filter(n -> n.kind() == k && !TechStack.isStackNode(n))
        .map(CodeNode::location)
        .filter(l -> fileOf(l).startsWith(prefix))
        .count();
  }

  private Bars confidenceBars() {
    int total = in.graph().edges().size();
    List<Bar> bars = new ArrayList<>();
    String[] tones = {"low", "mid", "high"};
    Confidence[] order = {Confidence.HIGH, Confidence.MEDIUM, Confidence.LOW};
    for (int i = 0; i < order.length; i++) {
      Confidence c = order[i];
      int n = (int) in.graph().edges().stream().filter(e -> Confidence.of(e) == c).count();
      bars.add(new Bar(confidenceLabel(c), n, total, pct(n, total), tones[i]));
    }
    return new Bars(f("연결 {0}개의 신뢰도", total), bars);
  }

  static String confidenceLabel(Confidence c) {
    return switch (c) {
      case HIGH -> "높음";
      case MEDIUM -> "중간";
      case LOW -> "낮음(후보)";
    };
  }

  static String pct(int n, int total) {
    return f("{0}개 · {1}%", n, total == 0 ? 0 : Math.round(100.0 * n / total));
  }

  /** 거래 수와 비율. */
  static String pctTx(int n, int total) {
    return f("{0}건 · {1}%", n, total == 0 ? 0 : Math.round(100.0 * n / total));
  }

  // ── 5~9 는 MriFlowChapters ──

  Chapter flows() {
    return rest.flows();
  }

  Chapter patterns() {
    return rest.patterns();
  }

  Chapter data() {
    return rest.data();
  }

  Chapter difficulty() {
    return rest.difficulty(difficultyCards());
  }

  Chapter appendix() {
    MriCriteria k = in.criteria();
    List<String> names = k.gradeNames();
    List<Block> b = new ArrayList<>();
    b.add(new Heading("현대화 난이도 공식"));
    Map<String, Object> f = DifficultyMaps.formula(in.difficulty().weights());
    b.add(new Text(f.get("total") + ". " + f.get("component") + ". " + f.get("order") + "."));
    Map<String, String> g = new LinkedHashMap<>();
    g.put("low", String.valueOf(k.gradeLow()));
    g.put("upto", String.valueOf(k.gradeHigh() - 1));
    g.put("high", String.valueOf(k.gradeHigh()));
    g.put("grade1", names.get(0));
    g.put("grade2", names.get(1));
    g.put("grade3", names.get(2));
    text(
        b,
        join(
            k.text("appendix.grades", g),
            k.text(
                "appendix.quick",
                Map.of(
                    "score",
                    String.valueOf(in.difficulty().weights().quickWin()),
                    "dependency",
                    String.valueOf(in.difficulty().weights().quickWinDependency())))));
    b.add(new Heading("패턴 분류 기준"));
    text(
        b,
        k.text(
            "appendix.patterns",
            Map.of(
                "floor",
                String.valueOf(in.patterns().rules().floor()),
                "threshold",
                String.valueOf(in.patterns().rules().threshold()))));
    criteriaSection(k, b);
    MriGroupNamesSection.add(in, b);
    b.add(new Heading("용어"));
    List<List<String>> rows = in.criteria().voice().glossary();
    b.add(table("용어", "", List.of("용어", "뜻"), rows, Integer.MAX_VALUE));
    return new Chapter("부록", b);
  }

  /** 은행 결과서 기준(D-076)을 겹쳤으면 판·해시와 기본값에서 바꾼 항목. 기본값이면 싣지 않는다(기존 결과서와 같게). */
  private static void criteriaSection(MriCriteria k, List<Block> b) {
    if (k.isDefault()) {
      return;
    }
    List<String> files =
        k.sources().stream()
            .skip(1)
            .map(s -> java.nio.file.Path.of(s).getFileName().toString())
            .toList();
    b.add(new Heading("결과서 기준"));
    b.add(
        new Text(
            f(
                "소견 문구·중요도·등급 경계·현대화 단계 기준은 기본값 위에 은행 기준 파일({0})을 겹친 것이다. 판 {1} · 해시 {2}. 소견을 낼지와 그 안의 숫자·이름은 규칙이 정하고, 기준 파일은 싣는 말·중요도·경계만 바꾼다.",
                String.join(", ", files), k.version(), k.hash())));
    b.add(
        table(
            "결과서 기준 변경",
            "기본값과 다른 항목만 싣는다. 키는 기준 파일의 키다.",
            List.of("키", "기본값", "적용값"),
            k.changes(),
            Integer.MAX_VALUE));
  }
}
