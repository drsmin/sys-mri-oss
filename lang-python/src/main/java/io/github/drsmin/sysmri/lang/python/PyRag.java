package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Import;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * RAG 파이프라인 부품(D-118). LangChain·LlamaIndex 의 청크 나누기·임베딩·벡터 저장소·검색·리랭커 호출을 CONTAINER {@code
 * rag:<경로>:<줄>} 로 남긴다({@code rag.kind}=splitter·embedding·store·retriever·reranker, {@code
 * rag.class}·{@code rag.owner}·{@code rag.framework} 와 종류별 값 — {@link PyRagArgs}). 판정은 core 가 한다.
 *
 * <p>같은 함수 안에서 저장소를 새로 색인하고(from_documents 등) 검색까지 하면 {@code rag.reindex} 를 단다(요청마다 다시 색인).
 */
final class PyRag {

  /** 노드 id → 속성. */
  final Map<String, Map<String, String>> parts = new LinkedHashMap<>();

  /** (부르는 쪽 id, 부품 id). */
  final List<String[]> uses = new ArrayList<>();

  /** 파일 하나를 본다(모듈 수준 + 함수마다). */
  void scan(String module, PyFile f) {
    if (!ragFile(f)) {
      return;
    }
    Set<String> fileCalls = new HashSet<>();
    List<List<Call>> scopes = new ArrayList<>();
    List<String> owners = new ArrayList<>();
    scopes.add(all(PyAgents.moduleCalls(f)));
    owners.add("file:" + f.path());
    f.funcs()
        .forEach(
            fn -> {
              scopes.add(all(PyAgents.withAssigns(fn.calls(), fn.extra().assigns())));
              owners.add(PyLinker.funcId(module, fn));
            });
    scopes.forEach(l -> l.forEach(c -> fileCalls.add(c.last())));
    Ctx ctx = new Ctx(f, framework(f), fileCalls);
    for (int i = 0; i < scopes.size(); i++) {
      scope(ctx, owners.get(i), i > 0, scopes.get(i));
    }
  }

  /** LangChain·LangGraph·LlamaIndex 를 import 한 파일인가. */
  static boolean ragFile(PyFile f) {
    for (Import i : f.imports()) {
      String m = i.module().replaceFirst("^\\.+", "");
      if (m.startsWith("langchain") || m.startsWith("langgraph") || m.startsWith("llama_index")) {
        return true;
      }
    }
    return false;
  }

  /** 파일이 LlamaIndex 만 쓰면 llamaindex, 아니면 langchain. */
  private static String framework(PyFile f) {
    boolean llama = false;
    boolean lc = false;
    for (Import i : f.imports()) {
      String m = i.module().replaceFirst("^\\.+", "");
      llama |= m.startsWith("llama_index");
      lc |= m.startsWith("langchain") || m.startsWith("langgraph");
    }
    return llama && !lc ? "llamaindex" : "langchain";
  }

  /** 파일 하나에서 같이 쓰는 값. */
  record Ctx(PyFile file, String framework, Set<String> fileCalls) {
    String where(int line) {
      return file.path() + ":" + line;
    }
  }

  /** 호출 + 그 인자 안 호출(줄·대상이 같은 것은 한 번). */
  private static List<Call> all(List<Call> calls) {
    List<Call> out = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (Call c : calls) {
      add(c, out, seen, 0);
    }
    return out;
  }

  private static void add(Call c, List<Call> out, Set<String> seen, int depth) {
    if (depth > 4 || !seen.add(c.line() + "|" + c.target() + "|" + c.args().size())) {
      return;
    }
    out.add(c);
    for (Arg a : c.args()) {
      if (!a.toks().isEmpty()) {
        for (Call in : PyCalls.calls(a.toks(), 0, a.toks().size(), c.line(), c.loop())) {
          add(in, out, seen, depth + 1);
        }
      }
    }
  }

  private void scope(Ctx ctx, String owner, boolean function, List<Call> calls) {
    String built = null;
    String searched = null;
    for (Call c : calls) {
      Map<String, String> a = PyRagArgs.part(c, ctx);
      if (a == null) {
        continue;
      }
      String id = "rag:" + ctx.where(c.line());
      if (parts.containsKey(id)) {
        id = id + "#" + c.last();
      }
      a.put("rag.owner", owner);
      parts.putIfAbsent(id, a);
      uses.add(new String[] {owner, id});
      if (a.containsKey("rag.build") && built == null) {
        built = id;
      }
      if ("retriever".equals(a.get("rag.kind")) && searched == null) {
        searched = c.last() + "@" + ctx.where(c.line());
      }
    }
    if (function && built != null && searched != null) {
      parts.get(built).put("rag.reindex", searched);
    }
  }

  /** 노드·엣지를 낸다. */
  void emit(PyLinker out) {
    parts.forEach(
        (id, a) -> {
          String rest = id.substring("rag:".length());
          int hash = rest.indexOf('#');
          String at = hash < 0 ? rest : rest.substring(0, hash);
          out.node(
              new CodeNode(
                  id, NodeKind.CONTAINER, PyLinker.LANGUAGE, label(a), at, new TreeMap<>(a)));
        });
    for (String[] u : uses) {
      if (!u[0].startsWith("file:")) {
        out.edge(
            u[0], u[1], EdgeKind.DEPENDS_ON, Map.of("rag.use", parts.get(u[1]).get("rag.kind")));
      }
    }
  }

  private static String label(Map<String, String> a) {
    String cls = a.get("rag.class");
    return switch (a.get("rag.kind")) {
      case "splitter" -> cls + size(a);
      case "embedding" -> cls + (a.containsKey("rag.model") ? " " + a.get("rag.model") : "");
      case "retriever" -> cls + (a.containsKey("rag.k") ? " k=" + a.get("rag.k") : "");
      default -> cls;
    };
  }

  private static String size(Map<String, String> a) {
    String s = a.get("rag.chunk.size");
    return s == null ? "" : " " + s + "/" + a.getOrDefault("rag.chunk.overlap", "?");
  }
}
