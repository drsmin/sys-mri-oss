package io.github.drsmin.sysmri.agent;

/**
 * 대화 한 칸.
 *
 * @param role 누가 말했나
 * @param text 내용
 */
public record ChatTurn(Role role, String text) {

  /** 말한 쪽. */
  public enum Role {
    USER,
    ASSISTANT
  }

  public static ChatTurn user(String text) {
    return new ChatTurn(Role.USER, text);
  }

  public static ChatTurn assistant(String text) {
    return new ChatTurn(Role.ASSISTANT, text);
  }
}
