package io.github.drsmin.sysmri.core.contrib;

import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 담당자·지식 분포(D-127) → JSON 지도(MCP {@code code_ownership}·웹 {@code /api/contrib}·CLI {@code contrib
 * --format json})·표. 결과서 장도 같은 행 도우미를 쓴다.
 */
public final class ContribMaps {

  public static final String CERTAINTY_NOTE =
      "확정(실측) = 형상 이력에서 센 값(커밋 수·사람 수·대량 커밋) · 추정 = 지금 줄을 마지막으로 쓴 사람을 \"아는 사람\" 으로 본 것"
          + "(줄을 쓴 사람이 꼭 그 업무를 가장 잘 아는 것은 아니다)";

  public static final String LIMITS =
      "줄 수·커밋 수는 실력이나 성과가 아니다: 어려운 버그 하나를 고친 한 줄과 화면 복사 천 줄이 같은 무게가 아니고, 검토·설계·운영·장애 대응·짝 작업은 이력에 남지 않는다. "
          + "이 표는 사람 평가가 아니라 지식이 어디에 몰렸는지(누구에게 물어야 하나, 누가 빠지면 멈추나)를 보려는 것이다. "
          + "지금 줄의 주인은 git blame(공백 무시·같은 파일 안 이동 추적)으로 잰 마지막 작성자다 — 남의 코드를 정리만 한 사람이 주인으로 보일 수 있다. "
          + "대량·포맷·이관 커밋은 빼고 그 줄은 주인 모름으로 센다. 같은 사람의 다른 이름·메일은 .mailmap·같은 메일·같은 이름으로 묶고 남은 것은 별칭 표(--authors)로 묶는다. "
          + "공통 도우미처럼 여러 묶음에 닿는 파일은 묶음 담당에서 뺀다.";

  public static final List<String> PEOPLE_HEADER =
      List.of(
          "사람", "활동", "지금 줄", "비율", "커밋", "더한 줄", "지운 줄", "손댄 파일", "커밋한 날", "첫 커밋", "마지막 커밋",
          "주 담당 묶음");

  /** 스쿼시 나눔(D-153) 설명 — 추정 열 뜻. */
  public static final String SQUASH_NOTE =
      "스쿼시 커밋은 남은 PR·MR 머리(refs/pull·refs/merge-requests)·브랜치의 원래 커밋 작성자별 줄 수로, 그것도 없으면 Co-authored-by 공동 작성자에게 고르게 나눈다(여러 번 머지된 브랜치는 머지마다 나눠 합산) — 이렇게 나눈 몫은 \"추정\" 열에 따로 보인다(관측이 아님).";

  /** 사람별 기여 요약(D-138) 한계 — 표 바로 위에 짧게. */
  public static final String REVIEW_LIMITS =
      "평가 참고용 양 지표다. 줄·커밋 수는 성과가 아니다 — 업무 난이도·설계·검토·운영·장애 대응은 이력에 없다. "
          + "남은 줄 비율이 낮은 것은 나쁜 코드가 아니라 뒤에 바뀐 업무·리팩터링 탓일 수 있다. 대량·포맷 커밋은 뺐다. "
          + "MR 을 스쿼시로 머지하면 작성자가 머지한 사람으로 바뀌므로, 원래 커밋(refs/merge-requests)이나 작성자 표(--commit-authors)로 실제 작성자를 되살린다 — 머지는 \"머지한 MR\" 로 따로 센다. "
          + SQUASH_NOTE;

  public static final List<String> REVIEW_HEADER =
      List.of(
          "사람",
          "활동",
          "커밋",
          "더한 줄",
          "지운 줄",
          "손댄 파일",
          "커밋한 날",
          "기간 첫 커밋",
          "기간 마지막 커밋",
          "남은 줄",
          "남은 비율",
          "지금 줄(전체)",
          "지금 줄 비율",
          "시험 코드 비율",
          "주 모듈",
          "주 업무 묶음",
          "손댄 거래",
          "뺀 대량 커밋",
          "머지한 MR",
          "추정 줄",
          "추정 지금 줄",
          "AI 함께 쓴 커밋",
          "AI 함께 쓴 줄");

  /** AI 도우미 표(D-154) 설명. */
  public static final String AI_NOTE =
      "AI 와 함께 쓴 커밋(Co-authored-by·Assisted-by·Generated with 줄, AI 가 작성자인 커밋)을 도구별로 따로 셌다. 함께 쓴 줄은 커밋한 사람 몫에도 그대로 있다(검토·책임은 사람) — 사람 표와 줄이 겹친다. AI 가 직접 커밋한 지금 줄은 지식 분포에서 주인 모름이다. 찾는 법은 기준 contrib.ai.tools.";

  public static final List<String> AI_HEADER =
      List.of("AI 도우미", "커밋", "직접 커밋", "더한·지운 줄", "함께 쓴 사람", "지금 줄", "지금 줄 비율");

  /** 결과서 본문(PDF)용 간추린 열 — 전체 열은 xlsx·md. */
  public static final List<String> REVIEW_BRIEF_HEADER =
      List.of(
          "사람", "커밋", "더한·지운 줄", "파일", "커밋한 날", "남은 줄(비율)", "지금 줄(비율)", "시험 코드", "머지한 MR", "주 업무");

  public static final List<String> IDENTITY_HEADER = List.of("git 이름", "메일", "묶인 사람", "커밋");

  public static final List<String> UNIT_HEADER =
      List.of(
          "이름", "파일", "지금 줄", "주 담당", "다음 담당", "사람", "버스 팩터", "활동 중 줄", "최근 커밋", "마지막 변경", "쓰기");
  public static final List<String> HOT_HEADER =
      List.of("파일", "최근 커밋", "사람", "지금 줄", "최대 복잡도", "주 담당", "마지막 변경");
  public static final List<String> EXCLUDED_HEADER =
      List.of("커밋", "날짜", "작성자", "파일", "줄", "까닭", "제목");
  public static final List<String> FINDING_HEADER =
      List.of("중요도", "확인 수준", "규칙", "대상", "근거", "덧붙임");

  private ContribMaps() {}

  static String pct(double v) {
    return ContribFindings.pct(v);
  }

  public static String share(Contrib.Share s) {
    return s == null ? "" : s.name() + " " + pct(s.share()) + (s.active() ? "" : "(최근 활동 없음)");
  }

  public static List<List<String>> peopleRows(Contrib c) {
    List<List<String>> rows = new ArrayList<>();
    for (Contrib.Person p : c.people()) {
      rows.add(
          List.of(
              p.name() + (p.identities() > 1 ? " (이름·메일 " + p.identities() + "개)" : ""),
              p.active() ? "활동 중" : "최근 없음",
              String.valueOf(p.owned()),
              pct(p.share()),
              String.valueOf(p.commits()),
              String.valueOf(p.added()),
              String.valueOf(p.deleted()),
              String.valueOf(p.files()),
              String.valueOf(p.days()),
              p.first(),
              p.last(),
              String.join(", ", p.main())));
    }
    return rows;
  }

  static String ratio(double v) {
    return v < 0 ? "" : pct(v);
  }

  public static List<List<String>> reviewRows(Contrib c) {
    List<List<String>> rows = new ArrayList<>();
    for (Contrib.Contributor p : c.review().people()) {
      rows.add(
          List.of(
              p.name() + (p.identities() > 1 ? " (이름·메일 " + p.identities() + "개)" : ""),
              p.active() ? "활동 중" : "최근 없음",
              String.valueOf(p.commits()),
              String.valueOf(p.added()),
              String.valueOf(p.deleted()),
              String.valueOf(p.files()),
              String.valueOf(p.days()),
              p.first(),
              p.last(),
              String.valueOf(p.survived()),
              ratio(p.survival()),
              String.valueOf(p.owned()),
              pct(p.share()),
              ratio(p.testShare()),
              String.join(", ", p.modules()),
              String.join(", ", p.groups()),
              String.valueOf(p.transactions()),
              String.valueOf(p.bulk()),
              String.valueOf(p.merges()),
              String.valueOf(p.estimated()),
              String.valueOf(p.estimatedOwned()),
              String.valueOf(p.aiCommits()),
              String.valueOf(p.aiLines())));
    }
    return rows;
  }

  public static List<List<String>> reviewBriefRows(Contrib c) {
    List<List<String>> rows = new ArrayList<>();
    for (Contrib.Contributor p : c.review().people()) {
      List<String> main = p.groups().isEmpty() ? p.modules() : p.groups();
      rows.add(
          List.of(
              p.name() + (p.active() ? "" : " (최근 없음)"),
              p.commits() + (p.aiCommits() > 0 ? " (AI " + p.aiCommits() + ")" : ""),
              p.added() + " / " + p.deleted() + estimatedTag(p.estimated()),
              String.valueOf(p.files()),
              String.valueOf(p.days()),
              p.survived() + (p.survival() < 0 ? "" : " (" + pct(p.survival()) + ")"),
              p.owned() + " (" + pct(p.share()) + ")" + estimatedTag(p.estimatedOwned()),
              ratio(p.testShare()),
              String.valueOf(p.merges()),
              String.join(", ", main.subList(0, Math.min(2, main.size())))));
    }
    return rows;
  }

  /** AI 도우미 표 행(D-154). */
  public static List<List<String>> aiRows(Contrib c) {
    return c.review().ai().stream()
        .map(
            a ->
                List.of(
                    a.tool(),
                    String.valueOf(a.commits()),
                    String.valueOf(a.authored()),
                    String.valueOf(a.lines()),
                    String.valueOf(a.people()),
                    String.valueOf(a.current()),
                    pct(a.share())))
        .toList();
  }

  /** 추정 몫 꼬리표 " (추정 12)" — 없으면 빈 값. */
  static String estimatedTag(int n) {
    return n > 0 ? " (추정 " + n + ")" : "";
  }

  public static List<List<String>> identityRows(Contrib c) {
    return c.review().identities().stream()
        .map(i -> List.of(i.name(), i.email(), i.person(), String.valueOf(i.commits())))
        .toList();
  }

  /** 사람별 기여 요약 설명 한 줄(기간·셈법). */
  public static String reviewNote(Contrib c) {
    return "기간 "
        + c.review().period()
        + (c.review().whole() ? "(이력 전체)" : "")
        + " · 커밋·줄·파일·날 = 기간 안 커밋 · 남은 줄 = 기간 안에 쓴 줄 중 지금 코드에 남은 줄 · 지금 줄 = 기간과 무관한 지금 코드의 주인 · "
        + REVIEW_LIMITS;
  }

  public static List<List<String>> unitRows(List<Contrib.Unit> units) {
    List<List<String>> rows = new ArrayList<>();
    for (Contrib.Unit u : units) {
      rows.add(
          List.of(
              u.name(),
              String.valueOf(u.files()),
              String.valueOf(u.lines()),
              share(u.top()),
              u.owners().size() > 1 ? share(u.owners().get(1)) : "",
              String.valueOf(u.people()),
              String.valueOf(u.busFactor()),
              pct(u.activeShare()),
              String.valueOf(u.commits()),
              u.last(),
              u.writes() ? "쓰기" : ""));
    }
    return rows;
  }

  public static List<List<String>> hotRows(Contrib c) {
    List<List<String>> rows = new ArrayList<>();
    for (Contrib.FileStat f : c.hotspots()) {
      rows.add(
          List.of(
              f.path(),
              String.valueOf(f.commits()),
              String.valueOf(f.authors()),
              String.valueOf(f.lines()),
              f.complexity() == 0 ? "" : String.valueOf(f.complexity()),
              share(f.owner()),
              f.last()));
    }
    return rows;
  }

  public static List<List<String>> excludedRows(Contrib c) {
    return c.excluded().stream()
        .map(
            e ->
                List.of(
                    e.id(),
                    e.date(),
                    e.author(),
                    String.valueOf(e.files()),
                    String.valueOf(e.lines()),
                    e.reason(),
                    e.subject()))
        .toList();
  }

  public static List<List<String>> findingRows(Contrib c) {
    return c.findings().stream()
        .map(
            f ->
                List.of(
                    f.level(),
                    f.certainty().label(),
                    f.rule().title(),
                    f.target(),
                    f.evidence(),
                    f.note()))
        .toList();
  }

  /** 거르기: 규칙·중요도·확인 수준·낱말(대상·근거·이름). */
  public record Filter(String rule, String level, String certainty, String text) {

    public static final Filter ALL = new Filter("", "", "", "");

    Predicate<ContribFinding> findings() {
      Predicate<ContribFinding> keep = f -> true;
      if (has(rule)) {
        ContribRule r = ContribRule.of(rule.trim());
        keep = keep.and(f -> f.rule() == r);
      }
      if (has(level)) {
        int max = Contrib.rank(level.trim());
        if (max >= Contrib.LEVELS.size()) {
          throw new IllegalArgumentException("level 은 높음·중간·참고(high·medium·info) 중 하나다: " + level);
        }
        keep = keep.and(f -> Contrib.rank(f.level()) <= max);
      }
      if (has(certainty)) {
        Certainty c = Certainty.of(certainty.trim());
        keep = keep.and(f -> f.certainty() == c);
      }
      String w = word();
      return w == null
          ? keep
          : keep.and(f -> low(String.join(" ", f.target(), f.evidence(), f.note())).contains(w));
    }

    Predicate<Contrib.Unit> units() {
      String w = word();
      return w == null
          ? u -> true
          : u ->
              low(u.name()).contains(w)
                  || u.owners().stream().anyMatch(s -> low(s.name()).contains(w));
    }

    Predicate<Contrib.Contributor> contributors() {
      String w = word();
      return w == null
          ? p -> true
          : p ->
              low(p.name()).contains(w)
                  || p.groups().stream().anyMatch(m -> low(m).contains(w))
                  || p.modules().stream().anyMatch(m -> low(m).contains(w));
    }

    Predicate<Contrib.Person> people() {
      String w = word();
      return w == null
          ? p -> true
          : p -> low(p.name()).contains(w) || p.main().stream().anyMatch(m -> low(m).contains(w));
    }

    private String word() {
      return has(text) ? low(text.trim()) : null;
    }

    private static boolean has(String s) {
      return s != null && !s.isBlank();
    }

    private static String low(String s) {
      return s.toLowerCase(Locale.ROOT);
    }
  }

  public static Map<String, Object> summary(Contrib c) {
    Contrib.Summary s = c.summary();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("commits", s.commits());
    m.put("counted", s.counted());
    m.put("bulkCommits", s.bulk());
    m.put("people", s.people());
    m.put("activePeople", s.active());
    m.put("files", s.files());
    m.put("lines", s.lines());
    m.put("unknownLines", s.unknownLines());
    m.put("busFactor", s.busFactor());
    m.put("activeShare", Math.round(s.activeShare() * 1000) / 1000.0);
    m.put("from", s.from());
    m.put("to", s.to());
    m.put("shallow", s.shallow());
    return m;
  }

  public static Map<String, Object> answer(Contrib c, Filter filter, int limit) {
    int n = Math.max(0, limit);
    List<ContribFinding> fs = c.findings().stream().filter(filter.findings()).toList();
    List<Contrib.Unit> gs = c.groups().stream().filter(filter.units()).toList();
    List<Contrib.Unit> ms = c.modules().stream().filter(filter.units()).toList();
    List<Contrib.Unit> ts = c.transactions().stream().filter(filter.units()).toList();
    List<Contrib.Person> ps = c.people().stream().filter(filter.people()).toList();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("summary", summary(c));
    m.put("total", c.findings().size());
    m.put("byLevel", c.byLevel());
    Map<String, Long> byC = new LinkedHashMap<>();
    c.byCertainty().forEach((k, v) -> byC.put(k.label(), v));
    m.put("byCertainty", byC);
    Map<String, Long> byRule = new LinkedHashMap<>();
    c.byRule().forEach((k, v) -> byRule.put(k.id(), v));
    m.put("byRule", byRule);
    m.put("matched", fs.size());
    m.put("findings", fs.stream().limit(n).map(ContribMaps::finding).toList());
    m.put("people", ps.stream().limit(n).map(ContribMaps::person).toList());
    m.put("review", review(c, filter, n));
    m.put("groups", gs.stream().limit(n).map(ContribMaps::unit).toList());
    m.put("modules", ms.stream().limit(n).map(ContribMaps::unit).toList());
    m.put("transactions", ts.stream().limit(n).map(ContribMaps::unit).toList());
    m.put("hotspots", c.hotspots().stream().limit(n).map(ContribMaps::hot).toList());
    m.put("excludedCommits", c.excluded().stream().limit(n).map(ContribMaps::excluded).toList());
    m.put(
        "truncated",
        fs.size() > n
            || ps.size() > n
            || gs.size() > n
            || ts.size() > n
            || c.excluded().size() > n);
    m.put("notes", c.notes());
    m.put("certaintyNote", CERTAINTY_NOTE);
    m.put(
        "limits",
        c.empty()
            ? "형상 이력이 없다 — CLI 는 --git <저장소> 또는 --git-history <이력.txt>, mcp·serve·server 는 --src 가 git 저장소면 스스로 모으고(git 실행 파일 필요, 없으면 SYSMRI_GIT) 아니면 띄울 때 같은 옵션을 준다. "
                + LIMITS
            : LIMITS);
    return m;
  }

  static Map<String, Object> finding(ContribFinding f) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rule", f.rule().id());
    m.put("title", f.rule().title());
    if (!f.variant().isEmpty()) {
      m.put("variant", f.variant());
    }
    m.put("level", f.level());
    m.put("certainty", f.certainty().label());
    m.put("target", f.target());
    m.put("evidence", f.evidence());
    if (!f.note().isEmpty()) {
      m.put("note", f.note());
    }
    m.put("why", f.rule().why());
    m.put("advice", f.rule().advice());
    return m;
  }

  static Map<String, Object> person(Contrib.Person p) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("name", p.name());
    m.put("identities", p.identities());
    m.put("active", p.active());
    m.put("ownedLines", p.owned());
    m.put("share", Math.round(p.share() * 1000) / 1000.0);
    m.put("commits", p.commits());
    m.put("added", p.added());
    m.put("deleted", p.deleted());
    m.put("files", p.files());
    m.put("days", p.days());
    m.put("first", p.first());
    m.put("last", p.last());
    m.put("mainGroups", p.main());
    return m;
  }

  static Map<String, Object> review(Contrib c, Filter filter, int n) {
    Contrib.Review r = c.review();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("period", r.period());
    m.put("whole", r.whole());
    m.put(
        "people",
        r.people().stream()
            .filter(filter.contributors())
            .limit(n)
            .map(ContribMaps::contributor)
            .toList());
    m.put("identities", r.identities().stream().map(ContribMaps::identity).toList());
    m.put("ai", r.ai().stream().map(ContribMaps::aiUse).toList());
    m.put("aiNote", AI_NOTE);
    m.put("limits", REVIEW_LIMITS);
    return m;
  }

  static Map<String, Object> aiUse(Contrib.AiUse a) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("tool", a.tool());
    m.put("commits", a.commits());
    m.put("authored", a.authored());
    m.put("lines", a.lines());
    m.put("people", a.people());
    m.put("currentLines", a.current());
    m.put("share", Math.round(a.share() * 1000) / 1000.0);
    return m;
  }

  static Map<String, Object> contributor(Contrib.Contributor p) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("name", p.name());
    m.put("identities", p.identities());
    m.put("active", p.active());
    m.put("commits", p.commits());
    m.put("added", p.added());
    m.put("deleted", p.deleted());
    m.put("files", p.files());
    m.put("days", p.days());
    m.put("first", p.first());
    m.put("last", p.last());
    m.put("survived", p.survived());
    m.put("survival", p.survival() < 0 ? null : Math.round(p.survival() * 1000) / 1000.0);
    m.put("ownedLines", p.owned());
    m.put("share", Math.round(p.share() * 1000) / 1000.0);
    m.put("testShare", p.testShare() < 0 ? null : Math.round(p.testShare() * 1000) / 1000.0);
    m.put("modules", p.modules());
    m.put("groups", p.groups());
    m.put("transactions", p.transactions());
    m.put("bulkCommits", p.bulk());
    m.put("merges", p.merges());
    m.put("estimatedLines", p.estimated());
    m.put("estimatedOwnedLines", p.estimatedOwned());
    m.put("aiCommits", p.aiCommits());
    m.put("aiLines", p.aiLines());
    return m;
  }

  static Map<String, Object> identity(Contrib.Identity i) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("name", i.name());
    m.put("email", i.email());
    m.put("person", i.person());
    m.put("commits", i.commits());
    return m;
  }

  static Map<String, Object> unit(Contrib.Unit u) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("kind", u.kind());
    m.put("name", u.name());
    m.put("files", u.files());
    m.put("lines", u.lines());
    m.put("knownLines", u.known());
    m.put("owners", u.owners().stream().map(ContribMaps::shareMap).toList());
    m.put("people", u.people());
    m.put("busFactor", u.busFactor());
    m.put("activeShare", Math.round(u.activeShare() * 1000) / 1000.0);
    m.put("recentCommits", u.commits());
    m.put("lastChange", u.last());
    m.put("writes", u.writes());
    return m;
  }

  static Map<String, Object> shareMap(Contrib.Share s) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("name", s.name());
    m.put("lines", s.lines());
    m.put("share", Math.round(s.share() * 1000) / 1000.0);
    m.put("active", s.active());
    return m;
  }

  static Map<String, Object> hot(Contrib.FileStat f) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("path", f.path());
    m.put("recentCommits", f.commits());
    m.put("authors", f.authors());
    m.put("lines", f.lines());
    m.put("complexity", f.complexity());
    m.put("owner", f.owner() == null ? null : shareMap(f.owner()));
    m.put("lastChange", f.last());
    return m;
  }

  static Map<String, Object> excluded(Contrib.Excluded e) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("commit", e.id());
    m.put("date", e.date());
    m.put("author", e.author());
    m.put("files", e.files());
    m.put("lines", e.lines());
    m.put("reason", e.reason());
    m.put("subject", e.subject());
    return m;
  }

  public static List<Sheet> sheets(Contrib c) {
    List<Sheet> out = new ArrayList<>();
    out.add(
        new Sheet(
            "담당 소견",
            "소견 " + c.findings().size() + "건 · " + CERTAINTY_NOTE,
            FINDING_HEADER,
            findingRows(c)));
    out.add(
        new Sheet(
            "사람별 지식 분포",
            "지금 줄 = 지금 코드 중 그 사람이 마지막으로 쓴 줄. 순위표가 아니다 — " + LIMITS,
            PEOPLE_HEADER,
            peopleRows(c)));
    if (!c.review().people().isEmpty()) {
      out.add(new Sheet("사람별 기여 요약", reviewNote(c), REVIEW_HEADER, reviewRows(c)));
    }
    if (!c.review().identities().isEmpty()) {
      out.add(
          new Sheet(
              "이름·메일 묶음",
              "git 에 남은 이름·메일이 누구로 묶였나. 잘못 묶였거나 갈라졌으면 별칭 표(--authors, '별칭 = 대표 이름')로 고친다.",
              IDENTITY_HEADER,
              identityRows(c)));
    }
    out.add(new Sheet("업무 묶음 담당", "버스 팩터 = 지금 줄 절반을 덮는 최소 인원", UNIT_HEADER, unitRows(c.groups())));
    if (!c.modules().isEmpty()) {
      out.add(new Sheet("모듈 담당", "모듈 뿌리 폴더별", UNIT_HEADER, unitRows(c.modules())));
    }
    out.add(
        new Sheet(
            "거래 담당", "진입점에서 호출·SQL 이 닿는 파일(공통 파일 제외)", UNIT_HEADER, unitRows(c.transactions())));
    out.add(new Sheet("자주 바뀐 파일", "최근 커밋 많은 순", HOT_HEADER, hotRows(c)));
    out.add(new Sheet("뺀 커밋", "대량·포맷·이관 커밋 — 기여로 세지 않음", EXCLUDED_HEADER, excludedRows(c)));
    List<List<String>> rules = new ArrayList<>();
    Map<ContribRule, Long> by = c.byRule();
    for (ContribRule r : ContribRule.values()) {
      rules.add(
          List.of(r.id(), r.title(), String.valueOf(by.getOrDefault(r, 0L)), r.why(), r.advice()));
    }
    out.add(new Sheet("담당 규칙", LIMITS, List.of("규칙", "이름", "건수", "왜 문제인가", "권고"), rules));
    return out;
  }
}
