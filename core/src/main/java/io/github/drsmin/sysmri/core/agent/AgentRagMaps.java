package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentRag.Part;
import io.github.drsmin.sysmri.core.agent.AgentRag.Search;
import io.github.drsmin.sysmri.core.report.Sheet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** RAG 파이프라인(D-118)의 MCP·json 답과 내보내기 표. */
public final class AgentRagMaps {

  private AgentRagMaps() {}

  /** 부품 한 줄 요약(종류별 핵심 값). */
  public static String summary(Part p) {
    List<String> s = new ArrayList<>();
    switch (p.kind()) {
      case "splitter" -> {
        put(s, "크기", p.get("chunk.size") + unit(p) + (p.is("chunk.default") ? "(기본값)" : ""));
        put(s, "겹침", p.get("chunk.overlap"));
        if (p.get("chunk.unit").equals("semantic")) {
          s.add("의미·구조 단위");
        }
      }
      case "embedding" -> {
        put(s, "모델", p.get("model") + (p.is("model.default") ? "(기본값)" : ""));
        put(s, "차원", p.get("dimensions"));
        if (p.is("cache")) {
          s.add("임베딩 캐시");
        }
      }
      case "store" -> {
        put(s, "색인", p.get("build"));
        put(s, "보관", persist(p.get("persist")));
        put(s, "거리", p.get("distance"));
      }
      case "retriever" -> retriever(p, s);
      case "reranker" -> {
        put(s, "top_n", p.get("top_n"));
        put(s, "모델", p.get("model"));
        if (p.is("compress")) {
          s.add("압축·거르기");
        }
      }
      default -> {}
    }
    return String.join(" · ", s);
  }

  private static void retriever(Part p, List<String> s) {
    put(s, "k", p.get("k") + (p.is("k.default") ? "(기본값)" : ""));
    put(s, "방식", p.get("search"));
    put(s, "fetch_k", p.get("fetch_k"));
    put(s, "점수 하한", p.get("threshold"));
    if (p.is("filter")) {
      s.add("필터");
    }
    if (p.is("hybrid")) {
      s.add("BM25 섞음");
    }
    put(s, "설정", p.get("config"));
    put(s, "감쌈", p.get("wrap"));
    put(s, "리랭커", p.get("rerank"));
  }

  private static String unit(Part p) {
    return switch (p.get("chunk.unit")) {
      case "token" -> "토큰";
      case "char" -> "자";
      default -> "";
    };
  }

  private static String persist(String v) {
    return switch (v) {
      case "true" -> "디스크";
      case "false" -> "메모리만";
      case "server" -> "벡터 DB";
      default -> v;
    };
  }

  private static void put(List<String> s, String k, String v) {
    if (v != null && !v.isEmpty() && !v.startsWith("(")) {
      s.add(k + " " + v);
    }
  }

  public static String kindName(String kind) {
    return switch (kind) {
      case "splitter" -> "청크 나누기";
      case "embedding" -> "임베딩";
      case "store" -> "벡터 저장소";
      case "retriever" -> "검색";
      case "reranker" -> "리랭커";
      default -> kind;
    };
  }

  /** MCP {@code agent_rag}·json. */
  public static Map<String, Object> answer(AgentTuning t) {
    AgentRag r = t.rag();
    Map<String, Object> m = new LinkedHashMap<>();
    Map<String, Integer> count = new LinkedHashMap<>();
    AgentRag.KINDS.forEach(k -> count.put(k, r.of(k).size()));
    m.put("parts", count);
    List<Map<String, Object>> rows = new ArrayList<>();
    for (Part p : r.parts()) {
      Map<String, Object> x = new LinkedHashMap<>();
      x.put("kind", p.kind());
      x.put("class", p.get("class"));
      x.put("framework", p.get("framework"));
      x.put("location", p.location());
      x.put("agents", p.agents());
      x.put("summary", summary(p));
      Map<String, String> v = new LinkedHashMap<>();
      p.attrs()
          .forEach(
              (k, val) -> {
                if (k.startsWith("rag.") && !k.equals("rag.owner") && !k.equals("rag.kind")) {
                  v.put(k.substring(4), val);
                }
              });
      x.put("values", v);
      rows.add(x);
    }
    m.put("components", rows);
    List<Map<String, Object>> fs = new ArrayList<>();
    t.findings().stream()
        .filter(f -> f.rule().rag())
        .forEach(f -> fs.add(AgentTuningMaps.finding(f)));
    m.put("findings", fs);
    if (!r.searches().isEmpty()) {
      List<Map<String, Object>> ss = new ArrayList<>();
      for (Search s : r.searches()) {
        Map<String, Object> x = new LinkedHashMap<>();
        x.put("name", s.name());
        x.put("calls", s.calls());
        x.put("failed", s.failed());
        x.put("p95Ms", s.ms().p95());
        x.put("avgMs", s.ms().avg());
        x.put("avgDocs", s.docs());
        x.put("avgChars", s.chars());
        ss.add(x);
      }
      m.put("measured", ss);
    }
    m.put(
        "note",
        "값은 원문에 쓴 것, '(기본값)'은 안 써서 프레임워크 기본값이 쓰이는 것(LangChain 청크 4000자·k 4, LlamaIndex 청크 1024토큰·k 2). "
            + "토큰 단위 청크는 1토큰≈4자로 어림해 견준다. 설정 파일·환경 변수로 넣은 값은 원문에 안 보인다.");
    return m;
  }

  /** 내보내기 표: RAG 부품 · 검색 실측. */
  public static List<Sheet> sheets(AgentRag r) {
    List<Sheet> out = new ArrayList<>();
    if (r.parts().isEmpty() && r.searches().isEmpty()) {
      return out;
    }
    List<List<String>> rows = new ArrayList<>();
    for (Part p : r.parts()) {
      rows.add(
          List.of(
              kindName(p.kind()),
              p.get("class"),
              p.location(),
              String.join(",", p.agents()),
              summary(p)));
    }
    out.add(
        new Sheet(
            "RAG 부품",
            "부품 " + r.parts().size() + "개",
            List.of("단계", "클래스", "위치", "에이전트", "설정"),
            rows));
    if (!r.searches().isEmpty()) {
      List<List<String>> ss = new ArrayList<>();
      for (Search s : r.searches()) {
        ss.add(
            List.of(
                s.name(),
                String.valueOf(s.calls()),
                String.valueOf(s.failed()),
                AgentRagChecks.fmt(s.ms().avg()),
                AgentRagChecks.fmt(s.ms().p95()),
                s.docs() < 0 ? "" : AgentRagChecks.fmt(s.docs()),
                s.chars() < 0 ? "" : AgentRagChecks.fmt(s.chars())));
      }
      out.add(
          new Sheet(
              "RAG 검색 실측",
              "",
              List.of("검색", "호출", "실패", "평균 ms", "p95 ms", "평균 문서 수", "평균 본문 글자"),
              ss));
    }
    return out;
  }
}
