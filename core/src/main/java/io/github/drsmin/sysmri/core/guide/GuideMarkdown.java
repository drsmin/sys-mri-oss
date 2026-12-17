package io.github.drsmin.sysmri.core.guide;

import io.github.drsmin.sysmri.core.text.Tr;
import java.util.List;
import java.util.Map;

/**
 * 지침 파일 쓰기(D-152): {@code AGENTS.md}(모든 코드 에이전트가 읽는 본문)와 {@code CLAUDE.md}(Claude Code 가 읽는 짧은 판 —
 * 본문은 {@code @AGENTS.md} 로 끌어온다). 문장은 {@link Tr} 로 감싸 영어 판({@link Tr#direct} 안)도 같은 코드로 나온다. 사람이 적은
 * 곳 ({@link #MANUAL_START}~{@link #MANUAL_END})은 다시 만들어도 {@link #keepManual} 로 옮겨 담는다.
 */
public final class GuideMarkdown {

  public static final String MANUAL_START = "<!-- sysmri:manual:start -->";
  public static final String MANUAL_END = "<!-- sysmri:manual:end -->";

  /** 파일 종류. */
  public enum Kind {
    AGENTS("AGENTS.md"),
    CLAUDE("CLAUDE.md");

    private final String file;

    Kind(String file) {
      this.file = file;
    }

    public String file() {
      return file;
    }

    /** {@code agents}·{@code claude}(대소문자·확장자 무시). */
    public static Kind of(String s) {
      String k = s == null ? "" : s.strip().toLowerCase(java.util.Locale.ROOT).replace(".md", "");
      return switch (k) {
        case "", "agents" -> AGENTS;
        case "claude" -> CLAUDE;
        default -> throw new IllegalArgumentException(Tr.f("지침 파일은 agents·claude 중 하나: {0}", s));
      };
    }
  }

  private GuideMarkdown() {}

  public static String write(AgentGuide g, Kind kind) {
    return kind == Kind.CLAUDE ? claude(g) : agents(g);
  }

  /** 작업 규칙(사전 열쇠 그대로). 작업 지시서 §0 을 지침 파일 크기로 줄인 것. */
  static final List<String> RULES =
      List.of(
          "바꾸기 전에 그 코드를 지나는 거래·화면부터 본다(5절 위험 구역, MCP `impact_of`·`trace_flow`). 공유 모듈·여러 거래가 쓰는 테이블은 한 거래만 보고 바꾸지 않는다.",
          "업무 동작(입출력·SQL 결과·화면)과 다른 시스템과의 약속(6절)은 지킨다. 바꿔야만 하면 고치지 말고 사람에게 묻는다.",
          "시험 없는 거래 처리 코드를 바꿀 때는 먼저 지금 동작을 고정하는 시험을 만든다(`sysmri asis-tests`).",
          "새 코드는 4절 층 순서(화면·컨트롤러 → 서비스 → DAO → SQL)를 따른다. 층을 건너뛰지 않는다.",
          "비밀값은 읽어 출력하거나 커밋 메시지·보고에 쓰지 않는다. 값 옮기기는 저장소 밖(환경 변수·비밀 저장소)으로.",
          "분석 소견을 고칠 때는 작업 지시서(`sysmri fix-plan`)의 카드 하나씩, 그 규칙(확정은 고치고 추정은 먼저 판단)대로 한다.",
          "끝나면 2절 빌드·시험을 돌린다. 시험을 끄거나 건너뛰어 통과시키지 않는다. 돌릴 수 없으면 그렇다고 보고한다.");

  static String agents(AgentGuide g) {
    StringBuilder sb = new StringBuilder();
    head(sb, g, "AGENTS.md");
    sb.append("## ").append(Tr.t("1. 시스템 한눈에")).append("\n\n");
    overview(sb, g);
    sb.append("## ").append(Tr.t("2. 빌드·시험")).append("\n\n");
    GuideSections.build(sb, g.build());
    sb.append("## ").append(Tr.t("3. 구조")).append("\n\n");
    GuideSections.structure(sb, g);
    sb.append("## ").append(Tr.t("4. 거래 흐름")).append("\n\n");
    GuideSections.flows(sb, g);
    sb.append("## ").append(Tr.t("5. 위험 구역 — 바꾸기 전에 영향부터")).append("\n\n");
    GuideSections.risks(sb, g);
    sb.append("## ").append(Tr.t("6. 건드리지 않을 곳")).append("\n\n");
    GuideSections.noTouch(sb, g);
    sb.append("## ").append(Tr.t("7. 작업 규칙")).append("\n\n");
    for (int i = 0; i < RULES.size(); i++) {
      sb.append(i + 1).append(". ").append(Tr.t(RULES.get(i))).append('\n');
    }
    sb.append('\n');
    fixes(sb, g);
    manual(sb, "8. ");
    return sb.toString();
  }

  static String claude(AgentGuide g) {
    StringBuilder sb = new StringBuilder();
    head(sb, g, "CLAUDE.md");
    sb.append(Tr.t("본문은 AGENTS.md 에 있다(구조·흐름·위험 구역·건드리지 않을 곳). Claude Code 는 아래 줄로 그것을 함께 읽는다."))
        .append("\n\n");
    sb.append("@AGENTS.md\n\n");
    sb.append("## ").append(Tr.t("Claude Code 에서")).append("\n\n");
    List<GuideBuild.Cmd> tests =
        g.build().commands().stream().filter(c -> c.kind().equals("test")).toList();
    sb.append("- ")
        .append(
            tests.isEmpty()
                ? Tr.t("완료 = AGENTS.md 2절 빌드·시험 통과. 명령을 모르면 사람에게 묻고 그 답을 2절에 적는다.")
                : tests.size() == 1
                    ? Tr.f(
                        "완료 = `{0}` 통과(폴더 `{1}`). 시험을 끄거나 건너뛰어 통과시키지 않는다.",
                        tests.get(0).command(), tests.get(0).where())
                    : Tr.f(
                        "완료 = AGENTS.md 2절 시험 명령 {0}개 모두 통과. 시험을 끄거나 건너뛰어 통과시키지 않는다.",
                        tests.size()))
        .append('\n');
    sb.append("- ")
        .append(Tr.t("바꾸기 전에 AGENTS.md 5절(위험 구역)·6절(건드리지 않을 곳)을 본다. 6절에 걸리면 고치기 전에 사람에게 묻는다."))
        .append('\n');
    sb.append("- ")
        .append(
            Tr.t(
                "sys-mri MCP 서버가 붙어 있으면 추측 대신 묻는다: 흐름 `trace_flow`, 영향 `impact_of`·`change_impact`, 테이블 `crud_matrix`, 고칠 목록 `fix_plan`."))
        .append('\n');
    sb.append("- ")
        .append(Tr.t("큰 파일은 범위로 읽는다. 작업 하나가 끝나면 /clear 로 대화를 비우고 다음 작업을 시작한다."))
        .append('\n');
    if (g.openTotal() > 0) {
      sb.append("- ")
          .append(
              Tr.f(
                  "분석 소견 {0}건(높음 {1})은 `sysmri fix-plan` 작업 지시서로 하나씩 고친다 — 지시서 없이 한꺼번에 고치지 않는다.",
                  g.openTotal(), g.high()))
          .append('\n');
    }
    sb.append('\n');
    manual(sb, "");
    return sb.toString();
  }

  private static void head(StringBuilder sb, AgentGuide g, String file) {
    Map<String, String> m = g.meta();
    String system = m.getOrDefault("system", "");
    sb.append("<!-- ")
        .append(
            Tr.f("sys-mri 가 만든 지침 파일 ({0}) — 다시 만들기: {1}", AgentGuide.FORMAT, regenerate(g, file)))
        .append(" -->\n");
    sb.append("# ").append(file).append(system.isEmpty() ? "" : " — " + system).append("\n\n");
    sb.append("> ")
        .append(
            Tr.f(
                "sys-mri 가 코드 분석으로 만든 지침이다({0}{1}). 분석 시점의 사실이라 코드와 다르면 코드가 맞다 — 다르면 사람에게 알린다. 팀 규칙은 맨 아래 \"사람이 적는 곳\" 에 적는다(다시 만들어도 남는다).",
                m.getOrDefault("date", ""),
                m.containsKey("snapshot") ? Tr.f(", 스냅샷 {0}", m.get("snapshot")) : ""))
        .append("\n\n");
  }

  private static String regenerate(AgentGuide g, String file) {
    return "sysmri agent-guide " + g.meta().getOrDefault("src", "--src .") + " --out " + file;
  }

  private static void overview(StringBuilder sb, AgentGuide g) {
    if (!g.stack().isEmpty()) {
      sb.append(Tr.t("- **기술**: "));
      sb.append(String.join(" · ", g.stack().values().stream().flatMap(List::stream).toList()));
      sb.append('\n');
    }
    Map<String, Integer> s = g.size();
    sb.append(
            Tr.f(
                "- **규모**: 거래 {0} · 화면 {1} · 테이블 {2} · SQL {3} · 모듈 {4}",
                s.getOrDefault("transactions", 0),
                s.getOrDefault("screens", 0),
                s.getOrDefault("tables", 0),
                s.getOrDefault("queries", 0),
                s.getOrDefault("modules", 0)))
        .append('\n');
    if (!g.stack().isEmpty()) {
      sb.append(Tr.t("- 고칠 때는 위 판에서 컴파일되는 API 만 쓴다(더 새 판의 API 를 끌어오지 않는다).")).append('\n');
    }
    sb.append('\n');
  }

  private static void fixes(StringBuilder sb, AgentGuide g) {
    if (g.openTotal() == 0) {
      sb.append(Tr.t("분석 소견 중 지금 고칠 것은 없다.")).append("\n\n");
      return;
    }
    StringBuilder areas = new StringBuilder();
    g.open()
        .forEach(
            (a, n) ->
                areas.append(areas.length() > 0 ? " · " : "").append(a).append(' ').append(n));
    sb.append(Tr.f("고칠 분석 소견: {0}건(높음 {1}) — {2}.", g.openTotal(), g.high(), areas.toString()))
        .append(' ');
    sb.append(
            Tr.f(
                "작업 지시서: `sysmri fix-plan {0} --out fix-plan.md`, 고친 뒤 `--prev fix-plan.json` 으로 다시 돌려 해소를 본다.",
                g.meta().getOrDefault("src", "--src .")))
        .append("\n\n");
  }

  private static void manual(StringBuilder sb, String no) {
    sb.append("## ").append(no).append(Tr.t("사람이 적는 곳")).append("\n\n");
    sb.append(MANUAL_START).append('\n');
    sb.append(Tr.t("(팀 규칙·배포 절차·금지 사항·묻는 곳을 적는다. 이 두 표시 사이는 다시 만들어도 그대로 남는다.)")).append('\n');
    sb.append(MANUAL_END).append('\n');
  }

  /** 새로 만든 글에 예전 파일의 사람이 적은 곳을 옮겨 담는다. 예전 파일에 표시가 없으면 새 글 그대로. */
  public static String keepManual(String fresh, String old) {
    if (old == null) {
      return fresh;
    }
    int os = old.indexOf(MANUAL_START);
    int oe = old.indexOf(MANUAL_END);
    int fs = fresh.indexOf(MANUAL_START);
    int fe = fresh.indexOf(MANUAL_END);
    if (os < 0 || oe < os || fs < 0 || fe < fs) {
      return fresh;
    }
    return fresh.substring(0, fs) + old.substring(os, oe) + fresh.substring(fe);
  }
}
