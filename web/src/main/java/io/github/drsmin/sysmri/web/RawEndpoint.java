package io.github.drsmin.sysmri.web;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.function.Function;

/**
 * 웹 서버 한 경로에 그대로 붙이는 처리기(D-089). 웹은 MCP 를 모르므로(core ← mcp·web) 조립 쪽(app)이 MCP Streamable HTTP 처리기를
 * 이 모양으로 감싸 {@code /mcp} 에 붙인다 — 한 프로세스·한 포트 서버 {@code sysmri server}(FR-73). Spring 의 메시지 변환·오류
 * 처리를 거치지 않는다.
 */
@FunctionalInterface
public interface RawEndpoint {

  /**
   * 답 하나.
   *
   * @param status HTTP 상태
   * @param headers 실을 머리(Content-Type 포함)
   * @param body 몸통(null 이면 몸통 없음)
   */
  record Reply(int status, Map<String, String> headers, String body) {}

  /**
   * @param method HTTP 메서드
   * @param header 머리 이름(대소문자 무관) → 첫 값, 없으면 null
   * @param body 요청 몸통
   */
  Reply handle(String method, Function<String, String> header, InputStream body) throws IOException;
}
