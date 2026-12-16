package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;

import io.github.drsmin.sysmri.core.agent.AgentFinding;
import io.github.drsmin.sysmri.core.agent.AgentRule;
import io.github.drsmin.sysmri.core.agent.AgentTuning;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Agent;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Model;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Prompt;
import io.github.drsmin.sysmri.core.agent.AgentTuning.Tool;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Cards;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Diagram;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.text.EnglishTexts;
import io.github.drsmin.sysmri.core.text.Tr;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 결과서 "에이전트 구조와 튜닝 포인트" 장과 종합 소견 한 줄(D-108). 그래프에 에이전트·모델 설정이 있을 때만 싣는다. */
final class MriAgentChapter {

  static final String TITLE = "에이전트 구조와 튜닝 포인트";

  static final String FINDING = "agent.tuning";

  /** 그림을 그리는 에이전트 수 상한(나머지는 전이 표에만). */
  static final int MAX_FIGURES = 6;

  private MriAgentChapter() {}

  static Finding finding(AgentTuning t, MriCriteria k) {
    if (t.findings().isEmpty()) {
      return null;
    }
    long high = t.byLevel().getOrDefault("높음", 0L);
    Map<String, String> v = new LinkedHashMap<>();
    v.put("agents", String.valueOf(t.agents().size()));
    v.put("count", String.valueOf(t.findings().size()));
    v.put("high", String.valueOf(high));
    v.put("certainty", certainty(t));
    v.put("rules", Tr.both(() -> topRules(t, 3)));
    return k.finding(FINDING, high > 0 ? "high" : null, v);
  }

  static String certainty(AgentTuning t) {
    return t.byCertainty().entrySet().stream()
        .filter(e -> e.getValue() > 0)
        .map(e -> e.getKey().label() + " " + e.getValue())
        .collect(Collectors.joining("·"));
  }

  static String topRules(AgentTuning t, int max) {
    Map<AgentRule, Long> n = t.byRule();
    String s =
        n.entrySet().stream()
            .sorted(
                Map.Entry.<AgentRule, Long>comparingByValue()
                    .reversed()
                    .thenComparing(Map.Entry.comparingByKey()))
            .limit(max)
            .map(e -> title("agent", e.getKey().id(), e.getKey().title()) + " " + e.getValue())
            .collect(Collectors.joining(", "));
    return n.size() > max ? f("{0} 외 {1}종", s, n.size() - max) : s;
  }

  static Chapter of(AgentTuning t, int limit, MriCriteria k, int top) {
    List<Block> b = new ArrayList<>();
    long graphs = t.agents().stream().filter(a -> a.kind().equals("langgraph")).count();
    MriChapters.text(
        b,
        k.text(
            "agent.intro",
            Map.of(
                "agents", String.valueOf(t.agents().size()),
                "graphs", String.valueOf(graphs),
                "prebuilt", String.valueOf(t.agents().size() - graphs),
                "tools", String.valueOf(t.tools().size()),
                "models", String.valueOf(t.models().size()),
                "prompts", String.valueOf(t.prompts().size()),
                "count", String.valueOf(t.findings().size()))));
    MriChapters.text(b, k.text("agent.certainty"));
    if (!t.measured().isEmpty()) {
      MriChapters.text(b, k.text("agent.certainty.measured"));
    }
    b.add(cards(t));
    agents(t, limit, b);
    MriAgentGuard.of(t, k, limit, b); // 보안·가드레일 점검표(D-115)
    MriAgentRag.of(t, k, limit, b); // RAG 파이프라인(D-118)
    if (t.findings().isEmpty()) {
      MriChapters.text(b, k.text("agent.none"));
    } else {
      findings(t, limit, top, b);
    }
    parts(t, limit, b);
    if (t.measured().isEmpty()) {
      MriChapters.text(b, k.text("agent.trace"));
    } else {
      MriAgentMeasured.of(t, limit, k, b);
    }
    return new Chapter(TITLE, b);
  }

  private static Cards cards(AgentTuning t) {
    Map<String, Long> lv = t.byLevel();
    return new Cards(
        List.of(
            new Metric("에이전트", t.agents().size() + "개", "그래프·프리빌트", "base"),
            new Metric("도구", t.tools().size() + "개", "모델이 부르는 함수", "base"),
            new Metric("모델 설정", t.models().size() + "곳", "채팅 모델 생성", "base"),
            new Metric("튜닝 소견", t.findings().size() + "건", certainty(t), "base"),
            new Metric("높음", lv.get("높음") + "건", "먼저 고칠 것", lv.get("높음") > 0 ? "high" : "low"),
            new Metric("중간", lv.get("중간") + "건", "운영 전에", lv.get("중간") > 0 ? "mid" : "low")));
  }

  private static List<String> agentRow(AgentTuning t, Agent a) {
    String loop =
        a.cycle().isEmpty()
            ? "없음"
            : a.limit().isEmpty() ? "있음·상한 안 보임" : "있음·" + cut(a.limit(), 40);
    String msgs =
        a.messages().isEmpty() ? "" : a.trim().isEmpty() ? "쌓기만" : "자르기 " + cut(a.trim(), 30);
    return List.of(
        a.name(),
        kind(a.kind()),
        a.location(),
        String.valueOf(a.nodes().size()),
        String.valueOf(a.tools().size()),
        a.models().stream().map(m -> modelName(t, m)).collect(Collectors.joining(", ")),
        loop,
        msgs,
        a.hitl().isEmpty() ? "" : cut(a.hitl(), 30),
        a.checkpointer());
  }

  private static void agents(AgentTuning t, int limit, List<Block> b) {
    if (t.agents().isEmpty()) {
      return;
    }
    b.add(new Heading("에이전트 구성"));
    List<List<String>> rows = new ArrayList<>();
    for (Agent a : t.agents()) {
      rows.add(agentRow(t, a));
    }
    b.add(
        MriChapters.table(
            "에이전트",
            "루프 = 노드 사이 순환(프리빌트는 모델↔도구). 상한·자르기·승인은 원문에서 찾은 근거 위치다.",
            List.of("에이전트", "종류", "위치", "노드", "도구", "모델", "루프·상한", "메시지", "사람 승인", "체크포인터"),
            rows,
            limit,
            -1));
    int drawn = 0;
    for (Agent a : t.agents()) {
      if (drawn >= MAX_FIGURES) {
        break;
      }
      MriFigure fig = MriAgentFigure.of(a);
      if (fig == null) {
        continue;
      }
      drawn++;
      String note =
          a.transitions().isEmpty()
              ? "프리빌트 에이전트는 안쪽 순환(모델 → 도구 → 모델)을 그렸다."
              : "실선 = 고정 엣지, 점선 = 조건 엣지·Command 이동. 오른쪽으로 돌아 올라가는 선은 되돌아가는 전이(루프)다.";
      List<List<String>> data = new ArrayList<>();
      a.edges().forEach(e -> data.add(List.of(e.from(), e.to(), MriAgentFigure.how(e.how()))));
      b.add(
          new Diagram(
              "에이전트 그래프: " + a.name() + " (" + a.location() + ")",
              note,
              fig,
              new Sheet("전이: " + a.name(), "", List.of("출발", "도착", "종류"), data)));
    }
    int rest = t.agents().size() - drawn;
    if (rest > 0) {
      b.add(
          MriChapters.sheetOnly(
              "에이전트 전이", "", MriAgentFigure.data(t).header(), MriAgentFigure.data(t).rows()));
    }
  }

  private static String modelName(AgentTuning t, String id) {
    for (Model m : t.models()) {
      if (m.id().equals(id)) {
        return m.get("model").isEmpty() ? m.get("class") : m.get("model");
      }
    }
    return id;
  }

  static String kind(String k) {
    return switch (k) {
      case "langgraph" -> "LangGraph StateGraph";
      case "create_react_agent" -> "프리빌트 ReAct";
      case "create_agent" -> "프리빌트 create_agent";
      case "AgentExecutor" -> "LangChain AgentExecutor";
      case "create_supervisor" -> "Supervisor";
      case "create_swarm" -> "Swarm";
      default -> k;
    };
  }

  private static void findings(AgentTuning t, int limit, int top, List<Block> b) {
    b.add(new Heading("규칙별 소견"));
    Map<String, List<AgentFinding>> g = new LinkedHashMap<>();
    for (AgentFinding f : t.findings()) {
      g.computeIfAbsent(f.rule().id() + "|" + f.level(), x -> new ArrayList<>()).add(f);
    }
    List<List<String>> rule = new ArrayList<>();
    g.values()
        .forEach(
            fs -> {
              AgentRule r = fs.get(0).rule();
              Map<Certainty, Long> by = new LinkedHashMap<>();
              fs.forEach(f -> by.merge(f.certainty(), 1L, Long::sum));
              String c =
                  by.entrySet().stream()
                      .map(e -> e.getKey().label() + " " + e.getValue())
                      .collect(Collectors.joining("·"));
              rule.add(
                  List.of(
                      r.title(),
                      fs.get(0).level(),
                      String.valueOf(fs.size()),
                      c,
                      r.why(),
                      r.advice()));
            });
    b.add(
        MriChapters.table(
            "에이전트 규칙별 소견",
            "중요도는 결과서 기준 파일 agent.<규칙>.level 로, 경계는 agent.limit.* 로 바꾼다.",
            List.of("규칙", "중요도", "건수", "확인 수준", "왜 문제인가", "권고"),
            rule,
            Integer.MAX_VALUE,
            1));
    b.add(new Heading("에이전트 튜닝 소견"));
    List<List<String>> rows =
        t.findings().stream()
            .map(
                f ->
                    List.of(
                        f.level(),
                        f.certainty().label(),
                        f.rule().title(),
                        f.name(),
                        f.location(),
                        f.agent(),
                        f.evidence()))
            .toList();
    List<String> header = List.of("중요도", "확인 수준", "규칙", "대상", "위치", "에이전트", "근거");
    String note = "근거의 키 값은 앞 네 글자만 남겼다. 원문은 위치(파일:줄)로 본다.";
    if (top > 0) {
      b.addAll(MriChapters.brief("에이전트 튜닝 소견", note, header, rows, top, 0));
    } else {
      b.add(MriChapters.table("에이전트 튜닝 소견", note, header, rows, limit, 0));
    }
  }

  /** 모델 덧붙임 속성 → 표에 쓸 이름. */
  private static final List<List<String>> EXTRAS =
      List.of(
          List.of("retry", "with_retry"),
          List.of("fallbacks", "with_fallbacks"),
          List.of("tools", "bind_tools"),
          List.of("structured", "structured"),
          List.of("configurable", "실행 때 설정"));

  private static void parts(AgentTuning t, int limit, List<Block> b) {
    b.add(new Heading("도구·모델·프롬프트"));
    if (!t.tools().isEmpty()) {
      List<List<String>> rows = new ArrayList<>();
      for (Tool x : t.tools()) {
        rows.add(
            List.of(
                x.name(),
                String.join(", ", x.agents()),
                x.location(),
                x.descLength() < 0 ? "모름" : x.descLength() + "자",
                x.params() < 0 ? "" : x.paramsDoc() + "/" + x.params(),
                cut(x.description(), 60)));
      }
      b.add(
          MriChapters.table(
              "도구",
              "인자 = 설명에 이름이 나온 인자/전체 인자. 설명은 docstring 또는 description.",
              List.of("도구", "에이전트", "위치", "설명 길이", "인자", "설명 앞부분"),
              rows,
              limit,
              -1));
    }
    if (!t.models().isEmpty()) {
      List<List<String>> rows = new ArrayList<>();
      for (Model m : t.models()) {
        List<String> extra = new ArrayList<>();
        for (List<String> x : EXTRAS) {
          if ("true".equals(m.get(x.get(0)))) {
            extra.add(x.get(1));
          }
        }
        rows.add(
            List.of(
                m.location(),
                m.get("class"),
                m.get("model"),
                m.get("temperature"),
                m.get("max_tokens"),
                m.get("timeout"),
                m.get("max_retries"),
                String.join(", ", extra),
                String.join(", ", m.agents())));
      }
      b.add(
          MriChapters.table(
              "모델 설정",
              "빈 칸 = 코드에 값이 없음(공급자·라이브러리 기본값).",
              List.of(
                  "위치",
                  "클래스",
                  "모델",
                  "temperature",
                  "max_tokens",
                  "timeout",
                  "max_retries",
                  "덧붙임",
                  "에이전트"),
              rows,
              limit,
              -1));
    }
    prompts(t, limit, b);
  }

  private static void prompts(AgentTuning t, int limit, List<Block> b) {
    if (!t.prompts().isEmpty()) {
      List<List<String>> rows = new ArrayList<>();
      for (Prompt p : t.prompts()) {
        rows.add(
            List.of(
                p.name(),
                p.location(),
                p.length() + "자",
                String.join(", ", p.vars()),
                p.firstVar() < 0 ? "" : String.valueOf(p.firstVar()),
                cut(p.text().replaceAll("\\s+", " ").strip(), 60)));
      }
      b.add(
          MriChapters.table(
              "프롬프트",
              "첫 자리 = 첫 자리 표시자 {…} 가 나오는 글자 위치(앞일수록 프롬프트 캐시에 불리).",
              List.of("이름", "위치", "길이", "자리 표시자", "첫 자리", "앞부분"),
              rows,
              limit,
              -1));
    }
  }

  static String cut(String s, int n) {
    if (s == null) {
      return "";
    }
    String t = s.replaceAll("\\s+", " ").strip();
    return t.length() > n ? t.substring(0, n) + "…" : t;
  }

  /** 규칙 제목(영어 판이면 rules-en 의 제목). */
  private static String title(String area, String id, String ko) {
    return Tr.pair(ko, EnglishTexts.get(area + "." + id + ".title").orElse(null));
  }
}
