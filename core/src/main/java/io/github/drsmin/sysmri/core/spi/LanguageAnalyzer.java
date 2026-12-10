package io.github.drsmin.sysmri.core.spi;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import java.nio.file.Path;
import java.util.List;

/**
 * 언어 플러그인 SPI. 새 언어는 이 인터페이스를 구현한 {@code lang-<언어>} 모듈을 만들고 {@code META-INF/services} 에 등록한다.
 * 플러그인끼리는 서로를 모른다.
 *
 * <p>분석은 두 단계다(NFR-10, D-016). ① {@link Pipeline#parse} 가 파일 하나를 다른 파일을 보지 않고 읽는다 — 가상 스레드로 동시에
 * 불린다. ② {@link Pipeline#link} 가 모든 파일 결과를 받아 파일 간 참조(호출 대상 등)를 풀어 노드·엣지로 낸다.
 */
public interface LanguageAnalyzer {

  /** 플러그인 id. 노드 id 접두와 {@link CodeNode#language()} 에 쓴다. */
  String id();

  /** 이 플러그인이 맡는 파일인가. */
  boolean supports(Path file);

  /** 분석 한 번에 쓸 파이프라인. 분석마다 새로 받는다. */
  Pipeline<?> pipeline();

  /**
   * 파일 단위 해석과 마지막 연결.
   *
   * @param <F> 파일 하나를 해석한 중간 결과. 불변이어야 한다
   */
  interface Pipeline<F> {

    /** 파일 하나를 해석한다. 여러 스레드가 동시에 부른다 — 공유 상태를 두지 않는다. 문법 오류는 예외로 알린다. */
    F parse(SourceFile file);

    /** 해석된 파일들(경로 순)을 이어 그래프 조각을 낸다. 다른 플러그인 노드를 가리키는 엣지는 id 로만 남긴다. */
    Result link(List<F> files);
  }

  /** 분석 결과. */
  record Result(List<CodeNode> nodes, List<CodeEdge> edges) {
    public Result {
      nodes = List.copyOf(nodes);
      edges = List.copyOf(edges);
    }
  }
}
