package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.util.Optional;

/**
 * 새 코드를 내는 쪽(D-026). 에이전트는 무엇을 만들지(브리프)와 지난 시도의 실패(피드백)를 주고, 생성기는 파일 묶음을 돌려준다. 검증은 생성기가 아니라 에이전트가
 * 한다 — 생성기가 LLM 이든 사람이든 같은 기준으로 통과를 판정한다.
 */
public interface CodeGenerator {

  /**
   * @param request 몇 번째 시도인지·브리프·피드백
   * @return 생성 결과. 더 낼 것이 없으면 빈 값(에이전트가 루프를 멈춘다)
   */
  Optional<GeneratedCode> generate(GenerationRequest request) throws IOException;

  /** 보고서에 쓰는 이름. */
  String name();
}
