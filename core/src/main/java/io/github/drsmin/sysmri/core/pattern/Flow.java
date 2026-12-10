package io.github.drsmin.sysmri.core.pattern;

import io.github.drsmin.sysmri.core.query.FlowPath;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 거래 안의 흐름 하나: 같은 단계 순서를 가진 경로 묶음(테이블만 다른 경로는 한 흐름이다).
 *
 * @param steps 관측 단계(역할 없는 노드는 빠지고, 같은 역할이 연달아 나오면 하나로 접힌다)
 * @param paths 이 흐름에 든 경로 수
 * @param codes 지나는 거래코드·MCI 인터페이스 ID(정렬)
 * @param example 대표 경로(첫 경로)
 * @param unroled 역할을 못 정한 노드(정렬, 정보용 — 일치율에 넣지 않는다)
 * @param match 가장 잘 맞는 패턴. 패턴이 하나도 없으면 null
 * @param classified 분류됐나(승인 변형이거나 일치율 ≥ 분류 하한)
 */
public record Flow(
    List<Step> steps,
    int paths,
    List<String> codes,
    FlowPath example,
    List<String> unroled,
    Match match,
    boolean classified) {

  public Flow {
    steps = List.copyOf(steps);
    codes = List.copyOf(codes);
    unroled = List.copyOf(unroled);
  }

  /** 단계 이름 순서. */
  public List<String> stageNames() {
    return steps.stream().map(Step::stage).toList();
  }

  /** {@code "SCREEN_JSP > CH_CONTROLLER > …"}. */
  public String signature() {
    return steps.stream().map(Step::stage).collect(Collectors.joining(" > "));
  }

  /** 일치율. 패턴이 없으면 0. */
  public int rate() {
    return match == null ? 0 : match.rate();
  }
}
