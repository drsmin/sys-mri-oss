package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.util.List;

/**
 * LLM 한 번 부르기(D-027). {@link LlmGenerator} 는 이것만 안다 — 공급자(Anthropic·사내 LLM·녹화)는 {@link
 * ChatModelProvider} 구현으로 바꿔 끼운다. 폐쇄망 기본(Q-2)은 구현이 없어도 에이전트가 폴더 생성기로 돈다.
 */
public interface ChatModel {

  /**
   * @param system 시스템 지시(시도마다 같다 — 캐시가 된다)
   * @param turns 대화(user 로 시작, user·assistant 번갈아, user 로 끝)
   * @return 모델 응답 전문
   * @throws IOException 호출 실패(키 없음·네트워크·거절 등). 메시지에 고칠 방법을 담는다
   */
  ChatReply reply(String system, List<ChatTurn> turns) throws IOException;

  /** 보고서에 쓰는 이름(예 {@code anthropic:claude-opus-5-5}). */
  String name();
}
