package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyRag.Ctx;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * RAG 부품 호출 하나 → 속성(D-118). 원문에 쓴 값만 적고, 비어 있으면 프레임워크 기본값을 {@code *.default} 로 따로 적는다:
 *
 * <ul>
 *   <li>splitter: {@code rag.chunk.size|overlap|unit}(char·token·semantic), 기본값이면 {@code
 *       rag.chunk.default=true}
 *   <li>embedding: {@code rag.model}(없으면 기본 모델과 {@code rag.model.default=true})·{@code
 *       rag.dimensions}
 *   <li>store: {@code rag.build}(색인 메서드)·{@code rag.persist}(true·false·server)·{@code
 *       rag.distance}
 *   <li>retriever: {@code rag.k}(없으면 기본 k 와 {@code rag.k.default=true})·{@code rag.search}·{@code
 *       rag.threshold}·{@code rag.fetch_k}·{@code rag.filter}·{@code rag.wrap}(다른 리트리버를 감싼
 *       것)·{@code rag.hybrid}·{@code rag.rerank}(감싼 리랭커)
 *   <li>reranker: {@code rag.top_n}·{@code rag.compress}(LLM 압축·임베딩 거르기)
 * </ul>
 */
final class PyRagArgs {

  private PyRagArgs() {}

  private static final Set<String> SPLIT_CHAR =
      Set.of(
          "RecursiveCharacterTextSplitter",
          "CharacterTextSplitter",
          "MarkdownTextSplitter",
          "PythonCodeTextSplitter",
          "LatexTextSplitter",
          "NLTKTextSplitter",
          "SpacyTextSplitter",
          "KonlpyTextSplitter");
  private static final Set<String> SPLIT_TOKEN =
      Set.of(
          "TokenTextSplitter",
          "SentenceTransformersTokenTextSplitter",
          "SentenceSplitter",
          "CodeSplitter");
  private static final Set<String> SPLIT_SEMANTIC =
      Set.of(
          "SemanticChunker",
          "SemanticSplitterNodeParser",
          "MarkdownHeaderTextSplitter",
          "HTMLHeaderTextSplitter",
          "MarkdownNodeParser",
          "HierarchicalNodeParser",
          "SentenceWindowNodeParser");
  private static final Set<String> STORES =
      Set.of(
          "Chroma",
          "FAISS",
          "PGVector",
          "PGVectorStore",
          "PineconeVectorStore",
          "Qdrant",
          "QdrantVectorStore",
          "WeaviateVectorStore",
          "Milvus",
          "Zilliz",
          "ElasticsearchStore",
          "ElasticVectorSearch",
          "OpenSearchVectorSearch",
          "RedisVectorStore",
          "MongoDBAtlasVectorSearch",
          "InMemoryVectorStore",
          "DocArrayInMemorySearch",
          "LanceDB",
          "SKLearnVectorStore",
          "Neo4jVector",
          "AzureSearch",
          "SupabaseVectorStore",
          "VectorStoreIndex",
          "ChromaVectorStore",
          "FaissVectorStore",
          "MilvusVectorStore",
          "SimpleVectorStore");
  private static final Set<String> MEMORY_STORES =
      Set.of(
          "InMemoryVectorStore",
          "DocArrayInMemorySearch",
          "SimpleVectorStore",
          "SKLearnVectorStore");
  private static final Set<String> STORE_METHODS =
      Set.of(
          "from_documents",
          "from_texts",
          "afrom_documents",
          "afrom_texts",
          "from_embeddings",
          "from_existing_index",
          "from_existing_collection",
          "load_local",
          "from_vector_store");
  private static final Set<String> BUILD =
      Set.of("from_documents", "from_texts", "afrom_documents", "afrom_texts", "from_embeddings");
  private static final Set<String> SEARCH =
      Set.of(
          "as_retriever",
          "similarity_search",
          "asimilarity_search",
          "similarity_search_with_score",
          "similarity_search_with_relevance_scores",
          "max_marginal_relevance_search",
          "as_query_engine",
          "as_chat_engine");
  private static final Set<String> RETRIEVERS =
      Set.of(
          "VectorIndexRetriever",
          "VectorStoreRetriever",
          "BM25Retriever",
          "TimeWeightedVectorStoreRetriever");
  private static final Set<String> WRAPPERS =
      Set.of(
          "EnsembleRetriever",
          "QueryFusionRetriever",
          "MultiQueryRetriever",
          "ParentDocumentRetriever",
          "SelfQueryRetriever",
          "MultiVectorRetriever",
          "AutoMergingRetriever",
          "RecursiveRetriever");
  private static final Set<String> HYBRID =
      Set.of("EnsembleRetriever", "QueryFusionRetriever", "BM25Retriever");
  static final Set<String> RERANKERS =
      Set.of(
          "CohereRerank",
          "FlashrankRerank",
          "CrossEncoderReranker",
          "JinaRerank",
          "VoyageAIRerank",
          "RankLLMRerank",
          "LLMListwiseRerank",
          "SentenceTransformerRerank",
          "LLMRerank",
          "ColbertRerank",
          "RankGPTRerank",
          "FlagEmbeddingReranker",
          "NVIDIARerank",
          "ContextualCompressionRetriever");
  private static final Set<String> COMPRESSORS =
      Set.of(
          "LLMChainExtractor", "LLMChainFilter", "EmbeddingsFilter", "DocumentCompressorPipeline");

  /** 한 종류를 알아본다: 맞으면 클래스 이름(속성은 a 에 채움), 아니면 null. */
  private interface Probe {
    String probe(Call c, String head, String cls, Ctx ctx, Map<String, String> a);
  }

  private static final List<Map.Entry<String, Probe>> PROBES =
      List.of(
          Map.entry("splitter", (c, h, cls, x, a) -> splitter(c, cls, a) ? cls : null),
          Map.entry("embedding", (c, h, cls, x, a) -> embedding(c, cls, x, a) ? cls : null),
          Map.entry("store", PyRagArgs::storeProbe),
          Map.entry("reranker", PyRagArgs::rerankProbe),
          Map.entry("retriever", PyRagArgs::retrieverProbe));

  /** RAG 부품이면 속성, 아니면 null. */
  static Map<String, String> part(Call c, Ctx ctx) {
    if (c.target().startsWith("?.") && !SEARCH.contains(c.last())) {
      return null;
    }
    String head = c.target().startsWith("?.") ? "" : c.target().split("\\.")[0];
    String cls = cls(c);
    for (Map.Entry<String, Probe> p : PROBES) {
      Map<String, String> a = new TreeMap<>();
      a.put("rag.framework", ctx.framework());
      String name = p.getValue().probe(c, head, cls, ctx, a);
      if (name != null) {
        return kind(a, p.getKey(), name);
      }
    }
    return null;
  }

  private static String storeProbe(
      Call c, String head, String cls, Ctx ctx, Map<String, String> a) {
    if (!STORES.contains(head) || !(cls.equals(head) || STORE_METHODS.contains(c.last()))) {
      return null;
    }
    store(c, head, ctx, a);
    return head;
  }

  private static String rerankProbe(
      Call c, String head, String cls, Ctx ctx, Map<String, String> a) {
    if (!RERANKERS.contains(cls) && !COMPRESSORS.contains(cls)) {
      return null;
    }
    reranker(c, cls, a);
    return cls;
  }

  private static String retrieverProbe(
      Call c, String head, String cls, Ctx ctx, Map<String, String> a) {
    boolean named = RETRIEVERS.contains(head) || WRAPPERS.contains(head);
    if (!SEARCH.contains(c.last()) && !named) {
      return null;
    }
    retriever(c, head, ctx, a);
    return named ? head : c.last();
  }

  private static Map<String, String> kind(Map<String, String> a, String kind, String cls) {
    a.put("rag.kind", kind);
    a.put("rag.class", cls);
    return a;
  }

  /** {@code Cls(...)} 면 Cls, {@code Cls.from_x(...)} 면 Cls, 그 밖은 끝 이름. */
  private static String cls(Call c) {
    String t = c.target();
    if (t.startsWith("?.")) {
      return c.last();
    }
    String[] p = t.split("\\.");
    if (p.length >= 2 && Character.isUpperCase(p[p.length - 2].charAt(0))) {
      return p[p.length - 2];
    }
    return c.last();
  }

  // ── 청크 ──

  private static boolean splitter(Call c, String cls, Map<String, String> a) {
    boolean token = c.last().startsWith("from_tiktoken") || c.last().startsWith("from_huggingface");
    if (SPLIT_SEMANTIC.contains(cls)) {
      a.put("rag.chunk.unit", "semantic");
      put(a, "rag.chunk.size", c, "chunk_size", "max_chunk_size");
      return true;
    }
    if (!SPLIT_CHAR.contains(cls) && !SPLIT_TOKEN.contains(cls)) {
      return false;
    }
    a.put("rag.chunk.unit", token || SPLIT_TOKEN.contains(cls) ? "token" : "char");
    put(a, "rag.chunk.size", c, "chunk_size", "tokens_per_chunk", "max_chunk_size");
    put(a, "rag.chunk.overlap", c, "chunk_overlap");
    if (!a.containsKey("rag.chunk.size")) {
      String def = defaultChunk(cls, a.get("rag.framework"));
      if (def != null) {
        a.put("rag.chunk.default", "true");
        a.put("rag.chunk.size", def.split("/")[0]);
        a.putIfAbsent("rag.chunk.overlap", def.split("/")[1]);
      }
    }
    return true;
  }

  /** 기본 청크 크기/겹침(확실한 것만). */
  private static String defaultChunk(String cls, String framework) {
    if (cls.equals("SentenceSplitter") && framework.equals("llamaindex")) {
      return "1024/200";
    }
    if (SPLIT_CHAR.contains(cls) && framework.equals("langchain")) {
      return "4000/200";
    }
    return null;
  }

  // ── 임베딩 ──

  private static boolean embedding(Call c, String cls, Ctx ctx, Map<String, String> a) {
    boolean init = c.last().equals("init_embeddings");
    if (!init && !embeddingClass(cls)) {
      return false;
    }
    String model = embedModel(c, init);
    if (model != null) {
      int colon = model.indexOf(':');
      a.put("rag.model", colon > 0 && !model.contains("/") ? model.substring(colon + 1) : model);
    } else if (defaultEmbedding(cls) != null) {
      a.put("rag.model", defaultEmbedding(cls));
      a.put("rag.model.default", "true");
    }
    put(a, "rag.dimensions", c, "dimensions", "embed_dim");
    if (any(ctx.fileCalls(), "CacheBackedEmbeddings", "from_bytes_store")) {
      a.put("rag.cache", "true");
    }
    return true;
  }

  private static boolean embeddingClass(String cls) {
    return (cls.endsWith("Embeddings") || cls.endsWith("Embedding"))
        && Character.isUpperCase(cls.charAt(0))
        && !cls.equals("CacheBackedEmbeddings");
  }

  private static String embedModel(Call c, boolean init) {
    String model = str(c, "model", "model_name", "model_id", "deployment", "azure_deployment");
    if (model == null && init && c.positional(0) != null) {
      model = c.positional(0).str();
    }
    return model;
  }

  private static String defaultEmbedding(String cls) {
    return switch (cls) {
      case "OpenAIEmbeddings", "AzureOpenAIEmbeddings", "OpenAIEmbedding", "AzureOpenAIEmbedding" ->
          "text-embedding-ada-002";
      case "HuggingFaceEmbeddings" -> "sentence-transformers/all-mpnet-base-v2";
      default -> null;
    };
  }

  // ── 저장소 ──

  private static void store(Call c, String head, Ctx ctx, Map<String, String> a) {
    if (BUILD.contains(c.last()) || (head.equals("VectorStoreIndex") && c.last().equals(head))) {
      a.put("rag.build", c.last());
    }
    a.put("rag.persist", persist(c, head, ctx));
    String dist = str(c, "distance_strategy", "distance", "metric", "distance_metric");
    if (dist == null) {
      Arg d = c.keyword("distance_strategy");
      dist = d == null ? null : d.dotted();
    }
    Arg meta = c.keyword("collection_metadata");
    if (dist == null && meta != null) {
      dist = dict(meta).getOrDefault("hnsw:space", null);
    }
    if (dist != null) {
      a.put("rag.distance", dist);
    }
  }

  private static String persist(Call c, String head, Ctx ctx) {
    Set<String> fc = ctx.fileCalls();
    if (MEMORY_STORES.contains(head)) {
      return bool(hasKw(c, "persist_path"));
    }
    return switch (head) {
      case "FAISS", "FaissVectorStore" -> bool(any(fc, "save_local", "load_local", "persist"));
      case "Chroma" -> bool(hasKw(c, "persist_directory", "client", "host"));
      case "VectorStoreIndex" ->
          bool(hasKw(c, "storage_context") || any(fc, "persist", "load_index_from_storage"));
      case "Qdrant", "QdrantVectorStore" ->
          ":memory:".equals(str(c, "location", "path")) ? "false" : "server";
      default -> "server";
    };
  }

  private static String bool(boolean b) {
    return String.valueOf(b);
  }

  private static boolean any(Set<String> names, String... ws) {
    for (String w : ws) {
      if (names.contains(w)) {
        return true;
      }
    }
    return false;
  }

  private static boolean hasKw(Call c, String... kws) {
    for (String k : kws) {
      if (c.keyword(k) != null) {
        return true;
      }
    }
    return false;
  }

  // ── 검색 ──

  private static void flags(String head, Map<String, String> a) {
    if (WRAPPERS.contains(head)) {
      a.put("rag.wrap", head);
    }
    if (HYBRID.contains(head)) {
      a.put("rag.hybrid", "true");
    }
  }

  private static void retriever(Call c, String head, Ctx ctx, Map<String, String> a) {
    flags(head, a);
    boolean llama =
        hasKw(c, "similarity_top_k")
            || c.last().equals("as_query_engine")
            || c.last().equals("as_chat_engine")
            || ctx.framework().equals("llamaindex");
    if (llama) {
      a.put("rag.framework", "llamaindex");
    }
    put(a, "rag.k", c, "k", "similarity_top_k", "top_k");
    put(a, "rag.fetch_k", c, "fetch_k");
    put(a, "rag.search", c, "search_type", "vector_store_query_mode");
    if (hasKw(c, "filter", "filters")) {
      a.put("rag.filter", "true");
    }
    searchKwargs(c.keyword("search_kwargs"), a);
    postprocessors(c, a);
    boolean set = a.containsKey("rag.k") || a.containsKey("rag.config");
    if (!set && a.get("rag.wrap") == null && SEARCH.contains(c.last())) {
      a.put("rag.k", llama ? "2" : "4");
      a.put("rag.k.default", "true");
    }
  }

  /**
   * {@code search_kwargs={"k":, "fetch_k":, "score_threshold":, "filter":}} — 설정 객체면 {@code
   * rag.config}.
   */
  private static void searchKwargs(Arg kw, Map<String, String> a) {
    if (kw == null || kw.toks().isEmpty()) {
      return;
    }
    Map<String, String> d = dict(kw);
    if (d.isEmpty()) {
      a.put("rag.config", PyAgentBase.text(kw)); // 값은 원문에 없다
      return;
    }
    putIf(a, "rag.k", d.get("k"));
    putIf(a, "rag.fetch_k", d.get("fetch_k"));
    putIf(a, "rag.threshold", d.get("score_threshold"));
    if (d.containsKey("filter")) {
      a.put("rag.filter", "true");
    }
  }

  /**
   * LlamaIndex {@code node_postprocessors=[리랭커(...), SimilarityPostprocessor(similarity_cutoff=)]}.
   */
  private static void postprocessors(Call c, Map<String, String> a) {
    Arg np = c.keyword("node_postprocessors");
    if (np == null || np.toks().isEmpty()) {
      return;
    }
    for (Call in : PyCalls.calls(np.toks(), 0, np.toks().size(), c.line(), null)) {
      if (RERANKERS.contains(in.last())) {
        a.put("rag.rerank", in.last());
      }
      if (in.last().equals("SimilarityPostprocessor")) {
        Arg cut = in.keyword("similarity_cutoff");
        putIf(a, "rag.threshold", cut == null ? null : PyAgentBase.text(cut));
      }
    }
  }

  private static void reranker(Call c, String cls, Map<String, String> a) {
    if (COMPRESSORS.contains(cls)) {
      a.put("rag.compress", "true");
    }
    put(a, "rag.top_n", c, "top_n", "top_k");
    String model = str(c, "model", "model_name");
    if (model != null) {
      a.put("rag.model", model);
    }
  }

  // ── 도우미 ──

  private static void put(Map<String, String> a, String key, Call c, String... kws) {
    for (String k : kws) {
      Arg x = c.keyword(k);
      if (x != null && !x.toks().isEmpty()) {
        a.put(key, PyAgentBase.text(x));
        return;
      }
    }
  }

  private static void putIf(Map<String, String> a, String key, String v) {
    if (v != null && !v.isEmpty()) {
      a.put(key, v);
    }
  }

  private static String str(Call c, String... kws) {
    for (String k : kws) {
      Arg x = c.keyword(k);
      if (x != null && x.str() != null) {
        return x.str();
      }
    }
    return null;
  }

  /** {@code {"k": 10, "filter": {...}}} → 키 → 값 원문(문자열이면 내용). */
  static Map<String, String> dict(Arg arg) {
    Map<String, String> out = new LinkedHashMap<>();
    List<Tok> t = arg.toks();
    if (t.isEmpty() || !t.get(0).is("{")) {
      if (t.size() > 1 && t.get(0).is("dict") && t.get(1).is("(")) {
        for (Arg x : PyCalls.args(t, 1, PyCalls.close(t, 1))) {
          if (x.kw() != null) {
            out.put(x.kw(), PyAgentBase.text(x));
          }
        }
      }
      return out;
    }
    for (Arg x : PyCalls.args(t, 0, PyCalls.close(t, 0))) {
      List<Tok> p = x.toks();
      if (p.size() >= 3 && p.get(0).kind() == Kind.STRING && p.get(1).is(":")) {
        out.put(p.get(0).text(), PyAgentBase.text(new Arg(null, p.subList(2, p.size()))));
      }
    }
    return out;
  }
}
