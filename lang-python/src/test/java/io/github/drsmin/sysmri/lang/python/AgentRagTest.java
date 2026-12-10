package io.github.drsmin.sysmri.lang.python;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.agent.AgentFinding;
import io.github.drsmin.sysmri.core.agent.AgentRag;
import io.github.drsmin.sysmri.core.agent.AgentRule;
import io.github.drsmin.sysmri.core.agent.AgentTuning;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** RAG 파이프라인 분석(D-118) 정답 시험: 일부러 어긴 규정 검색 에이전트는 정적 RAG 규칙 7종이 모두 걸리고, 바르게 만든 것은 하나도 안 걸린다. */
class AgentRagTest {

  static final String[] BAD = {
    "policy/ingest.py",
    """
    from langchain_text_splitters import RecursiveCharacterTextSplitter
    from langchain_huggingface import HuggingFaceEmbeddings
    from langchain_community.vectorstores import FAISS

    splitter = RecursiveCharacterTextSplitter(chunk_overlap=0)
    emb = HuggingFaceEmbeddings(model_name="sentence-transformers/all-MiniLM-L6-v2")
    """,
    "policy/agent.py",
    """
    from langchain_core.tools import tool
    from langchain_openai import ChatOpenAI, OpenAIEmbeddings
    from langchain_community.vectorstores import FAISS
    from langgraph.prebuilt import create_react_agent
    from policy.loader import load_docs

    llm = ChatOpenAI(model="gpt-4o-mini", temperature=0, timeout=30)

    @tool
    def search_policy(question: str) -> str:
        \"""Search the bank policy documents and return the passages that answer the question.\"""
        docs = load_docs()
        store = FAISS.from_documents(docs, OpenAIEmbeddings())
        retriever = store.as_retriever(search_kwargs={"k": 20})
        return "\\n".join(d.page_content for d in retriever.invoke(question))

    policy = create_react_agent(llm, [search_policy], name="policy")
    """,
  };

  static final String[] GOOD = {
    "faq/index.py",
    """
    from langchain_text_splitters import RecursiveCharacterTextSplitter
    from langchain_openai import OpenAIEmbeddings
    from langchain_postgres import PGVector

    EMB = OpenAIEmbeddings(model="text-embedding-3-small")
    splitter = RecursiveCharacterTextSplitter(chunk_size=800, chunk_overlap=120)

    def build(docs):
        PGVector.from_documents(splitter.split_documents(docs), EMB, collection_name="faq", connection="postgresql+psycopg://db/faq")
    """,
    "faq/agent.py",
    """
    from langchain_core.tools import tool
    from langchain_openai import ChatOpenAI, OpenAIEmbeddings
    from langchain_postgres import PGVector
    from langchain_cohere import CohereRerank
    from langchain.retrievers import ContextualCompressionRetriever
    from langgraph.prebuilt import create_react_agent

    llm = ChatOpenAI(model="gpt-4o-mini", temperature=0, timeout=30)
    store = PGVector(embeddings=OpenAIEmbeddings(model="text-embedding-3-small"), collection_name="faq", connection="postgresql+psycopg://db/faq")
    base = store.as_retriever(search_kwargs={"k": 20, "filter": {"status": "active"}})
    retriever = ContextualCompressionRetriever(base_compressor=CohereRerank(model="rerank-v3.5", top_n=4), base_retriever=base)

    @tool
    def search_faq(question: str) -> str:
        \"""Search the FAQ and return the passages that answer the question.\"""
        return "\\n".join(d.page_content for d in retriever.invoke(question))

    faq = create_react_agent(llm, [search_faq], name="faq")
    """,
  };

  static final String[] LLAMA = {
    "kb/query.py",
    """
    from llama_index.core import VectorStoreIndex, SimpleDirectoryReader
    from llama_index.core.node_parser import SentenceSplitter
    from llama_index.embeddings.openai import OpenAIEmbedding

    parser = SentenceSplitter(chunk_size=256, chunk_overlap=20)
    docs = SimpleDirectoryReader("data").load_data()
    index = VectorStoreIndex.from_documents(docs, transformations=[parser], embed_model=OpenAIEmbedding())
    engine = index.as_query_engine(similarity_top_k=12)
    """,
  };

  private static Set<String> rag(AgentTuning t) {
    return t.findings().stream()
        .filter(f -> f.rule().rag())
        .map(f -> f.rule().id())
        .collect(Collectors.toCollection(TreeSet::new));
  }

  @Test
  void 일부러_어긴_RAG_는_정적_규칙이_모두_걸린다() {
    AgentTuning t = AgentAnalysisTest.tuning(AgentAnalysisTest.analyze(BAD));
    assertThat(rag(t))
        .containsExactlyInAnyOrder(
            "rag.chunk",
            "rag.k",
            "rag.rerank",
            "rag.filter",
            "rag.embed",
            "rag.store",
            "rag.reindex");
    AgentRag r = t.rag();
    assertThat(r.of("splitter")).hasSize(1);
    assertThat(r.of("splitter").get(0).get("chunk.size")).isEqualTo("4000");
    assertThat(r.of("splitter").get(0).is("chunk.default")).isTrue();
    AgentRag.Part store = r.of("store").get(0);
    assertThat(store.get("build")).isEqualTo("from_documents");
    assertThat(store.get("persist")).isEqualTo("false");
    assertThat(store.get("reindex")).startsWith("as_retriever@policy/agent.py");
    AgentRag.Part ret = r.of("retriever").get(0);
    assertThat(ret.get("k")).isEqualTo("20");
    assertThat(ret.agents()).containsExactly("policy");
    AgentFinding reindex = one(t, AgentRule.RAG_REINDEX);
    assertThat(reindex.level()).isEqualTo("높음");
    assertThat(reindex.agent()).isEqualTo("policy");
    AgentFinding chunk = one(t, AgentRule.RAG_CHUNK);
    assertThat(chunk.certainty()).isEqualTo(Certainty.INFERRED);
    assertThat(chunk.evidence()).contains("4000자", "겹침 0");
    // 영어 전용(MiniLM) + 기본 ada-002 → 서로 다른 모델 두 종(mismatch)이 한 소견으로 모이고, 영어 전용은 부품 소견
    List<AgentFinding> embed =
        t.findings().stream().filter(f -> f.rule() == AgentRule.RAG_EMBED).toList();
    assertThat(embed).extracting(AgentFinding::evidence).anyMatch(e -> e.contains("영어 전용"));
    assertThat(embed).extracting(AgentFinding::evidence).anyMatch(e -> e.contains("서로 다른"));
  }

  @Test
  void 바르게_만든_RAG_는_하나도_안_걸린다() {
    AgentTuning t = AgentAnalysisTest.tuning(AgentAnalysisTest.analyze(GOOD));
    assertThat(rag(t)).isEmpty();
    AgentRag r = t.rag();
    assertThat(r.of("reranker")).isNotEmpty();
    assertThat(r.of("store")).allMatch(s -> s.get("persist").equals("server"));
    assertThat(r.of("retriever").get(0).is("filter")).isTrue();
    assertThat(r.of("embedding")).allMatch(e -> e.get("model").equals("text-embedding-3-small"));
  }

  @Test
  void LlamaIndex_토큰_청크와_similarity_top_k_를_읽는다() {
    AgentTuning t = AgentAnalysisTest.tuning(AgentAnalysisTest.analyze(LLAMA));
    assertThat(t.isEmpty()).isFalse();
    AgentRag r = t.rag();
    AgentRag.Part sp = r.of("splitter").get(0);
    assertThat(sp.get("chunk.unit")).isEqualTo("token");
    assertThat(sp.get("framework")).isEqualTo("llamaindex");
    assertThat(r.of("retriever").get(0).get("k")).isEqualTo("12");
    assertThat(r.of("store").get(0).get("persist")).isEqualTo("false");
    // k 12 > 10, 기본 ada-002(앞 세대), 리랭커 없음, 저장 안 함
    assertThat(rag(t)).contains("rag.k", "rag.rerank", "rag.embed", "rag.store");
    assertThat(rag(t)).doesNotContain("rag.reindex", "rag.filter");
  }

  private static AgentFinding one(AgentTuning t, AgentRule r) {
    return t.findings().stream().filter(f -> f.rule() == r).findFirst().orElseThrow();
  }
}
