package io.github.drsmin.sysmri.core.agent;

import io.github.drsmin.sysmri.core.agent.AgentRag.Part;
import io.github.drsmin.sysmri.core.agent.AgentRag.Search;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * RAG 파이프라인 규칙(D-118). {@link AgentRag} 부품 값만 본다:
 *
 * <ul>
 *   <li>rag.chunk — 청크 크기(토큰 단위는 1토큰 ≈ 4자로 어림) 기준 밖, 겹침 0·과다
 *   <li>rag.k — k 과다·k × 청크 과다·k 기본값. 리랭커가 있으면 넓게 가져오는 것이 맞으므로 과다를 보지 않는다
 *   <li>rag.rerank — 리랭커·압축기가 프로젝트에 하나도 없음
 *   <li>rag.filter — 에이전트가 쓰는 검색에 메타데이터 필터·점수 하한이 둘 다 없음
 *   <li>rag.embed — 영어 전용·앞 세대 모델, 프로젝트 안 서로 다른 임베딩 모델
 *   <li>rag.store — 메모리에만 두는 벡터 저장소 · rag.reindex — 같은 함수에서 색인하고 검색
 *   <li>rag.slow(실측) — 트레이스 검색 단계 p95 기준 초과. 트레이스의 문서 수·글자 수가 기준을 넘으면 rag.k 를 확정(실측)으로
 * </ul>
 */
final class AgentRagChecks {

  private static final int CHARS_PER_TOKEN = 4;

  private final AgentTuningConfig cfg;
  private final AgentRag rag;
  private final Map<String, AgentFinding> found = new LinkedHashMap<>();

  AgentRagChecks(AgentTuningConfig cfg, AgentRag rag) {
    this.cfg = cfg;
    this.rag = rag;
  }

  List<AgentFinding> run() {
    rag.of("splitter").forEach(this::chunk);
    embeddings();
    rag.of("store").forEach(this::store);
    boolean reranked = !rag.of("reranker").isEmpty();
    for (Part r : rag.of("retriever")) {
      if (r.get("wrap").isEmpty()) {
        retriever(r, reranked || !r.get("rerank").isEmpty());
      }
    }
    measured();
    return new ArrayList<>(found.values());
  }

  /** 소견 대상: 노드 id·이름·위치·에이전트. */
  private record At(String target, String name, String location, String agents) {
    static At of(Part p) {
      return new At(p.id(), p.name(), p.location(), String.join(",", p.agents()));
    }
  }

  private void add(AgentRule rule, String variant, Certainty c, Part p, String evidence) {
    add(rule, variant, c, At.of(p), evidence);
  }

  private void add(AgentRule rule, String variant, Certainty c, At at, String evidence) {
    if (cfg.off(rule)) {
      return;
    }
    found.put(
        rule.id() + "|" + at.target(),
        new AgentFinding(
            rule,
            cfg.level(rule, variant),
            c,
            at.target(),
            at.name(),
            at.location(),
            at.agents(),
            evidence));
  }

  // ── 청크 ──

  /** 청크 크기를 글자로(모르면 -1). */
  static double chars(Part s) {
    double size = s.num("chunk.size");
    if (size <= 0 || s.get("chunk.unit").equals("semantic")) {
      return -1;
    }
    return s.get("chunk.unit").equals("token") ? size * CHARS_PER_TOKEN : size;
  }

  private static String sizeText(Part s) {
    String unit = s.get("chunk.unit").equals("token") ? "토큰" : "자";
    return "청크 "
        + s.get("chunk.size")
        + unit
        + (s.get("chunk.overlap").isEmpty() ? "" : "·겹침 " + s.get("chunk.overlap") + unit)
        + (s.is("chunk.default") ? "(크기를 안 정해 " + s.get("framework") + " 기본값)" : "");
  }

  private void chunk(Part s) {
    double c = chars(s);
    if (c < 0) {
      return;
    }
    double size = s.num("chunk.size");
    double overlap = s.num("chunk.overlap");
    List<String> why = new ArrayList<>();
    String variant = null;
    boolean hit = false;
    if (c > cfg.limit("limit.rag.chunk.max", 2000)) {
      variant = s.is("chunk.default") ? "default" : null;
      why.add("기준 " + fmt(cfg.limit("limit.rag.chunk.max", 2000)) + "자 초과(≈" + fmt(c) + "자)");
      hit = true;
    } else if (c < cfg.limit("limit.rag.chunk.min", 100)) {
      variant = "small";
      why.add("기준 " + fmt(cfg.limit("limit.rag.chunk.min", 100)) + "자 미만");
      hit = true;
    }
    if (overlap == 0) {
      why.add("겹침 0 — 경계 문장이 잘린다");
      variant = hit ? variant : "overlap0";
      hit = true;
    } else if (overlap > 0 && overlap >= size * cfg.limit("limit.rag.overlap", 0.5)) {
      why.add("겹침이 크기의 " + fmt(overlap * 100 / size) + "%");
      variant = hit ? variant : "overlap";
      hit = true;
    }
    if (hit) {
      add(
          AgentRule.RAG_CHUNK,
          variant,
          s.is("chunk.default") ? Certainty.INFERRED : Certainty.STATEMENT,
          s,
          sizeText(s) + " · " + String.join(" · ", why));
    }
  }

  // ── 임베딩 ──

  private void embeddings() {
    Map<String, Part> models = new LinkedHashMap<>();
    for (Part e : rag.of("embedding")) {
      String m = e.get("model");
      if (m.isEmpty()) {
        continue;
      }
      models.putIfAbsent(m, e);
      embedding(e, m.toLowerCase(Locale.ROOT));
    }
    if (models.size() > 1) {
      List<String> where = new ArrayList<>();
      models.forEach((m, p) -> where.add(m + "@" + p.location()));
      Part first = models.values().iterator().next();
      Set<String> agents = new LinkedHashSet<>();
      rag.of("embedding").forEach(p -> agents.addAll(p.agents()));
      add(
          AgentRule.RAG_EMBED,
          "mismatch",
          Certainty.INFERRED,
          new At(
              "rag:embedding-models",
              "임베딩 모델 " + models.size() + "종",
              first.location(),
              String.join(",", agents)),
          "서로 다른 임베딩 모델: "
              + String.join(", ", where)
              + " — 같은 저장소의 색인·검색에 쓰이면 검색이 맞지 않는다(원문으로 확인)");
    }
  }

  private void embedding(Part e, String m) {
    Certainty c = e.is("model.default") ? Certainty.INFERRED : Certainty.STATEMENT;
    String model = e.get("model") + (e.is("model.default") ? "(모델을 안 정해 기본값)" : "");
    boolean multi = m.contains("multilingual") || m.contains("-m3") || m.contains("ko");
    if (!multi && contains(m, cfg.words("words.embed.english"))) {
      add(AgentRule.RAG_EMBED, "english", c, e, model + " · 영어 전용 모델 — 한국어 문서 검색 품질이 낮다");
    } else if (contains(m, cfg.words("words.embed.old"))) {
      add(AgentRule.RAG_EMBED, null, c, e, model + " · 앞 세대 모델");
    }
  }

  private static boolean contains(String s, List<String> words) {
    return words.stream().anyMatch(s::contains);
  }

  // ── 저장소 ──

  private void store(Part s) {
    if (!s.get("reindex").isEmpty()) {
      add(
          AgentRule.RAG_REINDEX,
          s.inAgent() ? null : "same",
          s.inAgent() ? Certainty.STATEMENT : Certainty.INFERRED,
          s,
          s.get("class")
              + "."
              + s.get("build")
              + " 로 색인하고 같은 함수에서 "
              + s.get("reindex")
              + " 로 검색"
              + (s.inAgent() ? " · 이 함수가 에이전트 도구·노드라 질문마다 돈다" : " · 이 함수가 요청마다 불리는지는 원문으로 확인"));
    }
    if (s.get("persist").equals("false")) {
      add(
          AgentRule.RAG_STORE,
          null,
          Certainty.STATEMENT,
          s,
          s.get("class")
              + (s.get("build").isEmpty() ? "" : "." + s.get("build"))
              + " · 디스크 저장·외부 벡터 DB 설정이 원문에 안 보임");
    }
  }

  // ── 검색 ──

  /** 같은 파일 청크(없으면 프로젝트에서 가장 큰 청크) 글자 수. */
  private double chunkFor(Part r) {
    double best = -1;
    double any = -1;
    for (Part s : rag.of("splitter")) {
      double c = chars(s);
      if (s.file().equals(r.file())) {
        best = Math.max(best, c);
      }
      any = Math.max(any, c);
    }
    return best > 0 ? best : any;
  }

  private void retriever(Part r, boolean reranked) {
    double k = r.num("k");
    String kText = kText(r);
    if (k > 0 && !reranked) {
      kChecks(r, k, kText);
    }
    if (!reranked) {
      add(
          AgentRule.RAG_RERANK,
          k > 0 && k <= 3 ? "small" : null,
          Certainty.STATEMENT,
          r,
          kText
              + " · 리랭커·압축기(CohereRerank·CrossEncoderReranker·node_postprocessors 등)가 원문에 안 보임"
              + (r.is("hybrid") ? " · BM25 섞음" : ""));
    }
    if (!r.is("filter")
        && r.get("threshold").isEmpty()
        && r.get("config").isEmpty()
        && !r.agents().isEmpty()) {
      add(AgentRule.RAG_FILTER, null, Certainty.STATEMENT, r, kText + " · filter·점수 하한 없음");
    }
  }

  private static String kText(Part r) {
    if (r.get("k").isEmpty()) {
      return r.get("config").isEmpty() ? "k 원문에 없음" : "k 는 " + r.get("config") + " 설정에서";
    }
    return "k=" + r.get("k") + (r.is("k.default") ? "(안 정해 " + r.get("framework") + " 기본값)" : "");
  }

  private void kChecks(Part r, double k, String kText) {
    double chunk = chunkFor(r);
    double limitK = cfg.limit("limit.rag.k", 10);
    double limitCtx = cfg.limit("limit.rag.context", 8000);
    if (k > limitK) {
      add(
          AgentRule.RAG_K,
          null,
          Certainty.STATEMENT,
          r,
          kText + " · 기준 " + fmt(limitK) + " 초과" + ctx(k, chunk));
    } else if (chunk > 0 && k * chunk > limitCtx) {
      add(
          AgentRule.RAG_K,
          "context",
          r.is("k.default") ? Certainty.INFERRED : Certainty.STATEMENT,
          r,
          kText + ctx(k, chunk) + " · 기준 " + fmt(limitCtx) + "자 초과");
    } else if (r.is("k.default")) {
      add(AgentRule.RAG_K, "default", Certainty.INFERRED, r, kText + ctx(k, chunk));
    }
  }

  private static String ctx(double k, double chunk) {
    return chunk > 0 ? " · k × 청크 ≈ " + fmt(k * chunk) + "자" : "";
  }

  // ── 실측 ──

  private void measured() {
    List<Part> base = rag.of("retriever").stream().filter(p -> p.get("wrap").isEmpty()).toList();
    Part only = base.size() == 1 ? base.get(0) : null;
    for (Search s : rag.searches()) {
      At at =
          only == null
              ? new At("trace:retriever:" + s.name(), s.name(), "트레이스 " + s.name(), "")
              : At.of(only);
      double slow = cfg.limit("limit.rag.slow.ms", 1000);
      if (s.ms().n() > 0 && s.ms().p95() > slow) {
        add(
            AgentRule.RAG_SLOW,
            null,
            Certainty.MEASURED,
            at,
            s.name()
                + " "
                + s.calls()
                + "회 · p95 "
                + fmt(s.ms().p95())
                + "ms(기준 "
                + fmt(slow)
                + "ms)");
      }
      measuredK(s, only, at);
    }
  }

  private void measuredK(Search s, Part only, At at) {
    if (s.docs() < 0) {
      return;
    }
    String ev =
        "트레이스 "
            + s.name()
            + " "
            + s.calls()
            + "회 평균 문서 "
            + fmt(s.docs())
            + "개"
            + (s.chars() >= 0 ? "·본문 " + fmt(s.chars()) + "자" : "");
    boolean many = s.docs() > cfg.limit("limit.rag.k", 10);
    boolean big = s.chars() > cfg.limit("limit.rag.context", 8000);
    AgentFinding prev = only == null ? null : found.get(AgentRule.RAG_K.id() + "|" + only.id());
    if (!many && !big) {
      if (prev != null) {
        found.put(
            key(prev),
            withEvidence(prev, prev.certainty(), prev.evidence() + " · " + ev + "(기준 미만)"));
      }
      return;
    }
    if (prev != null) {
      found.put(key(prev), withEvidence(prev, Certainty.MEASURED, prev.evidence() + " · " + ev));
      return;
    }
    add(AgentRule.RAG_K, many ? null : "context", Certainty.MEASURED, at, ev);
  }

  private static String key(AgentFinding f) {
    return f.rule().id() + "|" + f.target();
  }

  private static AgentFinding withEvidence(AgentFinding f, Certainty c, String ev) {
    return new AgentFinding(
        f.rule(), f.level(), c, f.target(), f.name(), f.location(), f.agent(), ev);
  }

  static String fmt(double d) {
    return d == Math.rint(d) ? String.valueOf((long) d) : String.format(Locale.ROOT, "%.1f", d);
  }
}
