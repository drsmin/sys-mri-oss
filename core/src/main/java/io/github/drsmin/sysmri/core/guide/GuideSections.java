package io.github.drsmin.sysmri.core.guide;

import io.github.drsmin.sysmri.core.text.Tr;
import java.util.List;

/** {@code AGENTS.md} 의 표·목록 절(D-152). 문장은 {@link Tr} 로. */
final class GuideSections {

  private GuideSections() {}

  static void build(StringBuilder sb, GuideBuild b) {
    if (b.commands().isEmpty()) {
      sb.append(Tr.t("빌드 파일을 찾지 못했다. 빌드·시험 명령을 사람에게 묻고 아래 \"사람이 적는 곳\" 에 적는다.")).append("\n\n");
    } else {
      sb.append(Tr.t("| 할 일 | 명령 | 폴더 | 근거 |")).append("\n| --- | --- | --- | --- |\n");
      for (GuideBuild.Cmd c : b.commands()) {
        sb.append("| ")
            .append(kind(c.kind()))
            .append(" | `")
            .append(c.command())
            .append("` | `")
            .append(c.where())
            .append("` | ")
            .append(cell(c.basis()))
            .append(" |\n");
      }
      sb.append('\n');
    }
    if (!b.measured() && !b.commands().isEmpty()) {
      sb.append(Tr.t("> 원문 폴더 없이 기술 스택 근거로 짐작한 명령이다. 한 번 돌려 보고 맞지 않으면 고쳐 적는다.")).append("\n\n");
    }
    if (!b.testDirs().isEmpty()) {
      sb.append(Tr.f("- 시험 폴더: {0}", code(b.testDirs()))).append('\n');
    }
    sb.append(Tr.t("- 완료 = 빌드·시험 통과. 시험을 끄거나(skip·주석) 기대값을 바꿔 통과시키지 않는다.")).append("\n\n");
  }

  private static String kind(String k) {
    return switch (k) {
      case "build" -> Tr.t("빌드");
      case "test" -> Tr.t("시험");
      default -> Tr.t("검사");
    };
  }

  static void structure(StringBuilder sb, AgentGuide g) {
    if (!g.modules().isEmpty()) {
      sb.append(Tr.t("모듈(지나는 거래 많은 순). 공유 모듈은 거래 여럿이 지나 바꾸면 영향이 크다.")).append("\n\n");
      sb.append(Tr.t("| 모듈 | 지나는 거래 | 공유 | 난이도 |")).append("\n| --- | ---: | --- | ---: |\n");
      for (AgentGuide.Module m : g.modules()) {
        sb.append("| `")
            .append(m.name())
            .append("` | ")
            .append(m.transactions())
            .append(" | ")
            .append(m.shared() ? Tr.t("공유") : "")
            .append(" | ")
            .append(m.score())
            .append(" |\n");
      }
      sb.append('\n');
    }
    if (!g.groups().isEmpty()) {
      sb.append(Tr.t("업무 묶음(진입점 파일의 폴더로 나눔, 거래 많은 순).")).append("\n\n");
      sb.append(Tr.t("| 업무 묶음 | 폴더 | 거래 | 대표 패턴 | 쓰는 테이블 |"))
          .append("\n| --- | --- | ---: | --- | ---: |\n");
      for (AgentGuide.Group x : g.groups()) {
        sb.append("| ")
            .append(cell(x.name()))
            .append(" | ")
            .append(x.folder().isEmpty() ? "" : "`" + cell(x.folder()) + "`")
            .append(" | ")
            .append(x.transactions())
            .append(" | ")
            .append(x.pattern().isEmpty() ? Tr.t("미분류") : x.pattern())
            .append(" | ")
            .append(x.writes())
            .append(" |\n");
      }
      sb.append('\n');
    }
    if (g.modules().isEmpty() && g.groups().isEmpty()) {
      sb.append(Tr.t("분석에서 모듈·업무 묶음을 찾지 못했다.")).append("\n\n");
    }
  }

  static void flows(StringBuilder sb, AgentGuide g) {
    if (g.flows().isEmpty()) {
      sb.append(Tr.t("분석에서 진입점부터 테이블까지 이어진 거래 흐름을 찾지 못했다.")).append("\n\n");
      return;
    }
    sb.append(
            Tr.t(
                "업무 묶음마다 대표 거래 하나의 층 순서다. 새 거래·수정도 같은 순서를 따른다. 다른 거래의 흐름은 MCP `trace_flow` 나 웹 \"업무 흐름 맵\" 에서 본다."))
        .append("\n\n");
    for (AgentGuide.FlowLine f : g.flows()) {
      sb.append("- **")
          .append(f.group())
          .append("** `")
          .append(f.entry())
          .append("` (")
          .append(f.location().isEmpty() ? "—" : "`" + f.location() + "`")
          .append(")\n  ")
          .append(String.join(" → ", f.steps()));
      if (!f.tables().isEmpty()) {
        sb.append(" → ").append(String.join(", ", f.tables()));
      }
      sb.append('\n');
    }
    sb.append('\n');
  }

  static void risks(StringBuilder sb, AgentGuide g) {
    boolean any = false;
    if (!g.hotspots().isEmpty()) {
      any = true;
      sb.append(Tr.t("**소견이 몰린 파일** — 고칠 거리가 많아 같이 바뀌기 쉽다. 한 번에 한 소견씩.")).append("\n\n");
      sb.append(Tr.t("| 파일 | 높음 | 소견 | 분야 |")).append("\n| --- | ---: | ---: | --- |\n");
      for (AgentGuide.Hotspot h : g.hotspots()) {
        sb.append("| `")
            .append(h.path())
            .append("` | ")
            .append(h.high())
            .append(" | ")
            .append(h.total())
            .append(" | ")
            .append(String.join(", ", h.areas()))
            .append(" |\n");
      }
      sb.append('\n');
    }
    if (!g.hard().isEmpty()) {
      any = true;
      sb.append(Tr.t("**어려운 거래**(현대화 난이도 높음) — 흐름이 길고 의존이 많다. 고치기 전에 지금 동작을 고정하는 시험부터."))
          .append("\n\n");
      for (AgentGuide.Hard h : g.hard()) {
        sb.append("- `").append(h.name()).append("` ").append(Tr.f("{0}점", h.score()));
        if (!h.location().isEmpty()) {
          sb.append(" · `").append(h.location()).append('`');
        }
        sb.append('\n');
      }
      sb.append('\n');
    }
    if (!g.tables().isEmpty()) {
      any = true;
      sb.append(
              Tr.t("**여러 거래가 쓰는 테이블** — 쓰기 SQL·컬럼을 바꾸면 다른 거래가 깨진다. MCP `crud_matrix` 로 누가 쓰는지 본다."))
          .append("\n\n");
      for (AgentGuide.TableUse t : g.tables()) {
        sb.append("- `")
            .append(t.table())
            .append("` ")
            .append(Tr.f("쓰기 {0} · 읽기 {1}", t.writers(), t.readers()))
            .append('\n');
      }
      sb.append('\n');
    }
    List<String> shared =
        g.modules().stream()
            .filter(AgentGuide.Module::shared)
            .map(m -> "`" + m.name() + "`")
            .toList();
    if (!shared.isEmpty()) {
      any = true;
      sb.append(
              Tr.f(
                  "**공유 모듈**: {0} — 바꾸면 거래 여럿이 함께 바뀐다. MCP `impact_of` 로 닿는 화면·거래를 먼저 센다.",
                  String.join(", ", shared)))
          .append("\n\n");
    }
    if (!any) {
      sb.append(Tr.t("눈에 띄는 위험 구역이 없다.")).append("\n\n");
    }
  }

  static void noTouch(StringBuilder sb, AgentGuide g) {
    if (g.noTouch().isEmpty()) {
      sb.append(Tr.t("분석에서 따로 찾은 곳이 없다. 팀이 정한 곳은 \"사람이 적는 곳\" 에 적는다.")).append("\n\n");
      return;
    }
    for (AgentGuide.NoTouch n : g.noTouch()) {
      sb.append("- **").append(title(n.kind())).append("** ").append(Tr.t(why(n.kind())));
      sb.append(' ').append(code(n.examples()));
      if (n.total() > n.examples().size()) {
        sb.append(Tr.f(" 외 {0}", n.total() - n.examples().size()));
      }
      sb.append('\n');
    }
    sb.append('\n');
  }

  private static String title(AgentGuide.NoTouchKind k) {
    return switch (k) {
      case OUTPUT -> Tr.t("빌드 산출물·반입 라이브러리");
      case SECRET -> Tr.t("비밀값이 든 파일");
      case CODES -> Tr.t("거래코드·연계 인터페이스 ID");
      case SCHEMA -> Tr.t("DB 테이블·컬럼 이름");
      case URLS -> Tr.t("공개 URL·화면 경로");
    };
  }

  private static String why(AgentGuide.NoTouchKind k) {
    return switch (k) {
      case OUTPUT -> "— 고치지 않는다. 빌드가 다시 만들고, 라이브러리는 판 올림으로 바꾼다:";
      case SECRET -> "— 값을 읽어 출력·복사·커밋하지 않는다. 옮기는 작업만 지시서대로:";
      case CODES -> "— 다른 시스템과의 약속이다. 코드·전문 형식을 바꾸지 않는다(바꿔야 하면 사람 확인):";
      case SCHEMA -> "— 배치·다른 시스템도 쓴다. DDL·이름 변경은 사람 확인 뒤에:";
      case URLS -> "— 화면·외부 호출이 부르는 주소다. 바꾸지 않는다:";
    };
  }

  static String code(List<String> l) {
    return String.join(", ", l.stream().map(s -> "`" + s + "`").toList());
  }

  static String cell(String s) {
    return s == null ? "" : s.replace("|", "\\|").replace("\n", " ");
  }
}
