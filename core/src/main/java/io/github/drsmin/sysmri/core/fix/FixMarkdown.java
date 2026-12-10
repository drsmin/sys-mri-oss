package io.github.drsmin.sysmri.core.fix;

import java.util.List;
import java.util.Map;

/**
 * 코드 에이전트가 읽는 작업 지시서 Markdown(D-125). 첫머리 YAML(기계 판독 요약) → 0 작업 규칙 → 1 작업 목록(체크리스트) → 2 작업
 * 카드(위치·근거·찾을 줄·왜·수정 방향·확인 명령·원문 몇 줄) → 3 다시 분석해 확인 → 4 지난 판 대비. 같은 내용의 JSON 은 {@link FixJson}.
 */
public final class FixMarkdown {

  private FixMarkdown() {}

  /**
   * 다시 분석 명령에 넣을 것.
   *
   * @param json 옆에 둔 JSON 파일 이름(없으면 빈 값)
   * @param next 다음 판 지시서 이름(빈 값이면 {@code fix-plan.r2.md})
   * @param args 같은 거르기·판단 파일 인자(예 {@code --area sast --decisions d.txt})
   */
  public record Links(String json, String next, String args) {

    public static Links none() {
      return new Links("", "", "");
    }
  }

  /**
   * @param cards 카드로 펼칠 작업 수(목록·JSON 은 전부)
   */
  public static String write(FixPlan p, FixSource src, int cards, Links links) {
    String jsonFile = links.json();
    StringBuilder sb = new StringBuilder();
    front(sb, p, jsonFile);
    String system = p.meta().getOrDefault("시스템", "");
    sb.append("# 코드 에이전트 작업 지시서").append(system.isEmpty() ? "" : " — " + system).append("\n\n");
    sb.append("> SYS-MRI 정적 분석 소견을 코드 에이전트(Claude Code 등)가 읽고 판단·수정·재확인하도록 쓴 문서다. ")
        .append("사람용 결과서는 `sysmri mri-report`. 소견 ")
        .append(p.tasks().size())
        .append("건")
        .append(levels(p.byLevel()))
        .append(", 고칠 일 ")
        .append(p.open().size())
        .append("건")
        .append(p.count("decided") > 0 ? " · 판단 끝남 " + p.count("decided") + "건" : "")
        .append(p.count("human") > 0 ? " · 사람 확인 대기 " + p.count("human") + "건" : "")
        .append(".\n\n");
    rules(sb, p);
    list(sb, p);
    cards(sb, p, src, cards);
    loop(sb, p, links);
    previous(sb, p);
    return sb.toString();
  }

  private static void front(StringBuilder sb, FixPlan p, String jsonFile) {
    sb.append("---\n");
    sb.append("format: ").append(FixPlan.FORMAT).append('\n');
    p.meta().forEach((k, v) -> sb.append(yamlKey(k)).append(": ").append(q(v)).append('\n'));
    if (!jsonFile.isEmpty()) {
      sb.append("json: ").append(q(jsonFile)).append('\n');
    }
    p.filter()
        .forEach((k, v) -> sb.append("filter_").append(k).append(": ").append(q(v)).append('\n'));
    sb.append("total: ").append(p.tasks().size()).append('\n');
    sb.append("open: ").append(p.open().size()).append('\n');
    sb.append("by_level: ").append(flow(p.byLevel())).append('\n');
    sb.append("by_certainty: ").append(flow(p.byCertainty())).append('\n');
    sb.append("by_area: ").append(flow(p.byArea())).append('\n');
    if (p.hasPrevious()) {
      sb.append("previous: {file: ")
          .append(q(p.previousFile()))
          .append(", resolved: ")
          .append(p.resolved().size())
          .append(", open: ")
          .append(p.count("open"))
          .append(", changed: ")
          .append(p.count("changed"))
          .append(", new: ")
          .append(p.count("new"))
          .append(", decided: ")
          .append(p.count("decided"))
          .append(", human: ")
          .append(p.count("human"))
          .append("}\n");
    }
    sb.append("---\n\n");
  }

  private static void rules(StringBuilder sb, FixPlan p) {
    sb.append("## 0. 작업 규칙\n\n");
    String stack = p.meta().getOrDefault("stack", "");
    if (!stack.isEmpty()) {
      sb.append("**대상 판: ")
          .append(stack)
          .append("** — 고칠 때는 이 판에서 컴파일되는 API 만 쓴다(수정 방향에 더 새 판 API 가 적혀 있어도 ")
          .append("이 판에 맞는 같은 효과의 방법으로).\n\n");
    }
    sb.append("규칙이 부딪히면 4(약속·업무 동작 지키기) → 5(비밀값) → 2(확정은 고친다) 순으로 앞선다.\n\n");
    sb.append("1. 작업 하나 = 소견 하나(ID). §1 순서(중요도 → 확인 수준 → 분야)대로 한 ID 씩 고치고 확인한다.\n");
    sb.append("2. **확정(실측)·확정(문장)** 은 근거가 코드·운영 실측에 그대로 있다 — 수정 방향대로 고친다. ")
        .append(
            "**추정** 은 이름·흐름으로 짐작한 것이다 — 먼저 입력이 어디서 오는지 코드를 따라가 맞는지 판단하고, 오탐이면 고치지 말고 `ID: 오탐 — 이유` 로 보고한다.\n");
    sb.append("3. 줄 번호는 분석 시점이다. 앞선 수정으로 밀렸으면 카드의 \"찾을 줄\" 글자로 찾는다.\n");
    sb.append("4. 카드가 가리키는 곳과 수정 방향만 고친다. 업무 동작(입출력·SQL 결과·화면)이나 다른 시스템과의 약속(전문·API·테이블·직렬화 형식)이 ")
        .append(
            "바뀌어야 하면 약속을 지키는 방법(예: 형식은 두고 허용 목록으로 거르기)을 찾고, 없으면 고치지 말고 `ID: 사람 확인 필요 — 이유` 로 남긴다.\n");
    sb.append("5. 비밀값 소견은 값을 저장소 밖(환경 변수·비밀 저장소)으로 옮기는 데까지 한다. 이미 노출된 값의 폐기·재발급은 사람 몫으로 보고한다. ")
        .append("실제 값을 코드·커밋 메시지·보고에 쓰지 않는다.\n");
    sb.append(
            "6. 시험이 있으면 고친 뒤 돌린다. 시험 없는 거래 처리 코드를 바꿀 때는 먼저 지금 동작을 고정하는 시험을 만든다(`sysmri asis-tests`). ")
        .append("빌드·시험 환경이 없으면 그렇다고 보고에 적는다.\n");
    sb.append(
        "7. 해소는 다시 분석에서 그 규칙에 더 걸리지 않는다는 뜻이다. 분석기를 피하려는 이름 바꾸기·우회는 해소가 아니다 — 카드의 \"왜 문제\" 가 없어져야 한다.\n");
    sb.append(
        "8. 다 고치면 §3 명령으로 다시 분석한다. 고친 ID 가 \"해소\" 에 있어야 끝이다. \"새로\" 가 생겼으면 이번 수정 탓인지 보고 되돌리거나 같이 고친다.\n");
    sb.append(
            "9. 끝나면 ID 마다 한 줄로 보고한다: `ID: 해소 — 한 일 · 확인한 법(컴파일·시험·없음)` 또는 `ID: 오탐|받아들임|사람 확인 필요|못 고침 — 이유`. ")
        .append(
            "이 줄들을 그대로 판단 파일로 저장해 §3 명령의 `--decisions` 로 준다(해소 줄은 다시 분석이 판정하므로 무시된다, 대시는 —·–·- 아무것이나). ")
        .append("오탐·받아들임은 \"판단 끝남\", 사람 확인 필요·못 고침은 \"사람 확인 대기\" 로 목록에 남는다.\n\n");
    if (p.open().isEmpty()) {
      sb.append("> 지금 고칠 소견이 없다.\n\n");
    }
  }

  private static void list(StringBuilder sb, FixPlan p) {
    sb.append("## 1. 작업 목록 (").append(p.open().size()).append("건)\n\n");
    for (FixTask t : p.open()) {
      sb.append("- [ ] ")
          .append(code(t.id()))
          .append(' ')
          .append(status(t))
          .append("**")
          .append(t.level())
          .append("** · ")
          .append(t.certainty())
          .append(" · ")
          .append(t.area().title())
          .append(" · ")
          .append(t.title())
          .append(" — ")
          .append(code(t.location()))
          .append('\n');
    }
    sb.append('\n');
    judged(sb, p, "human", "사람 확인 대기", "사람이 정할 때까지 에이전트는 손대지 않는다");
    judged(sb, p, "decided", "판단 끝난 소견", "고칠 일에서 뺐다");
  }

  private static void judged(StringBuilder sb, FixPlan p, String status, String title, String why) {
    if (p.count(status) == 0) {
      return;
    }
    sb.append("### ")
        .append(title)
        .append(" (")
        .append(p.count(status))
        .append("건 — ")
        .append(why)
        .append(")\n\n");
    p.tasks().stream()
        .filter(t -> t.status().equals(status))
        .forEach(
            t ->
                sb.append("- ")
                    .append(code(t.id()))
                    .append(' ')
                    .append(t.title())
                    .append(" — ")
                    .append(code(t.location()))
                    .append(" · ")
                    .append(p.decision(t))
                    .append('\n'));
    sb.append('\n');
  }

  private static void cards(StringBuilder sb, FixPlan p, FixSource src, int max) {
    sb.append("## 2. 작업 카드\n\n");
    int n = 0;
    for (FixTask t : p.open()) {
      if (n++ >= max) {
        sb.append("> 나머지 ")
            .append(p.open().size() - max)
            .append("건은 카드를 줄였다(--cards). 같은 내용이 JSON `tasks` 에 전부 있다.\n\n");
        break;
      }
      FixCard.write(sb, p, t, src);
    }
  }

  private static void loop(StringBuilder sb, FixPlan p, Links links) {
    String src = p.meta().getOrDefault("src", "--src .");
    String prev = links.json().isEmpty() ? "<이 지시서의 JSON>" : links.json();
    String next = links.next().isEmpty() ? "fix-plan.r2.md" : links.next();
    sb.append("## 3. 다시 분석해 확인\n\n");
    sb.append("고친 뒤 같은 원문·같은 거르기로 다시 분석해 이 판과 견준다(새 판은 다른 이름으로 — 이 판 JSON 을 덮지 않게):\n\n```sh\n")
        .append("sysmri fix-plan ")
        .append(src)
        .append(links.args().isEmpty() ? "" : " " + links.args())
        .append(" --prev ")
        .append(prev)
        .append(" --out ")
        .append(next)
        .append(" --fail-on-new\n```\n\n")
        .append(
            "종료 코드: 0 = 새 소견 없음, 3 = 새 소견 있음(`--fail-on-new`). 파이프(`| grep`)로 넘기면 종료 코드가 가려지니 그대로 돌린다.\n\n");
    sb.append("- **해소**: 이 판에 있고 다시 분석한 판에 없는 ID — 고친 것.\n");
    sb.append("- **남음**: 같은 ID 가 그대로 있다. **근거 바뀜**: 같은 자리(분야·규칙·파일·대상)인데 근거가 달라졌다(덜 고침).\n");
    sb.append(
        "- **새로**: 이 판에 없던 소견. `--fail-on-new` 면 하나라도 있을 때 종료 코드 3(파이프로 넘기면 종료 코드가 가려지니 그대로 돌린다).\n");
    sb.append("- **판단 끝남**: `--decisions <판단 파일>` 에 `ID: 오탐 — 이유` 가 있는 것. 소견은 남고 고칠 일에서만 빠진다.\n");
    sb.append("- 소견 하나만 빨리 볼 때는 카드의 \"확인\" 명령(분야 명령을 규칙·파일로 좁힌 것)이나 같은 인자의 MCP 도구를 쓴다.\n\n");
  }

  private static void previous(StringBuilder sb, FixPlan p) {
    if (!p.hasPrevious()) {
      return;
    }
    sb.append("## 4. 지난 판 대비 — ").append(p.previousFile()).append("\n\n");
    sb.append("해소 ")
        .append(p.resolved().size())
        .append(" · 남음 ")
        .append(p.count("open"))
        .append(" · 근거 바뀜 ")
        .append(p.count("changed"))
        .append(" · 새로 ")
        .append(p.count("new"))
        .append(" · 판단 끝남 ")
        .append(p.count("decided"))
        .append(" · 사람 확인 대기 ")
        .append(p.count("human"))
        .append("\n\n");
    if (!p.resolved().isEmpty()) {
      sb.append("| 해소된 ID | 분야 | 소견 | 위치(지난 판) |\n| --- | --- | --- | --- |\n");
      for (FixTask t : p.resolved()) {
        sb.append("| ")
            .append(code(t.id()))
            .append(" | ")
            .append(t.area().title())
            .append(" | ")
            .append(cell(t.title()))
            .append(" | ")
            .append(code(t.location()))
            .append(" |\n");
      }
      sb.append('\n');
    }
  }

  static String status(FixTask t) {
    return switch (t.status()) {
      case "open" -> "[남음] ";
      case "changed" -> "[근거 바뀜] ";
      case "new" -> "[새로] ";
      case "decided" -> "[판단 끝남] ";
      case "human" -> "[사람 확인 대기] ";
      default -> "";
    };
  }

  /** 인라인 코드(글자에 ` 가 있으면 `` 로). */
  static String code(String s) {
    if (s.isEmpty()) {
      return "(없음)";
    }
    return s.contains("`") ? "`` " + s + " ``" : "`" + s + "`";
  }

  static String cell(String s) {
    return s.replace("|", "\\|").replace("\n", " ");
  }

  private static String levels(Map<String, Long> m) {
    if (m.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder("(");
    m.forEach((k, v) -> sb.append(sb.length() > 1 ? " · " : "").append(k).append(' ').append(v));
    return sb.append(')').toString();
  }

  private static String flow(Map<String, Long> m) {
    StringBuilder sb = new StringBuilder("{");
    m.forEach((k, v) -> sb.append(sb.length() > 1 ? ", " : "").append(q(k)).append(": ").append(v));
    return sb.append('}').toString();
  }

  private static String yamlKey(String k) {
    return switch (k) {
      case "시스템" -> "system";
      case "분석 대상" -> "target";
      case "작성 기관" -> "org";
      case "작성일" -> "date";
      case "분석 도구" -> "tool";
      default -> k.matches("[A-Za-z_]+") ? k : q(k);
    };
  }

  /** YAML 큰따옴표 글자. */
  static String q(String s) {
    return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\"";
  }

  static List<String> head(List<String> l, int n) {
    return l.size() <= n ? l : l.subList(0, n);
  }
}
