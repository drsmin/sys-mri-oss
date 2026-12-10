package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 코드에서 시간 제한 없이 만든 HTTP 클라이언트(D-122). 파일 안에 시간 제한 설정이 하나도 없을 때만 사실로 싣는다(다른 파일·빈 설정에서 감쌀 수 있어 판정은
 * 추정). Java: {@code new RestTemplate()}·{@code HttpURLConnection}·{@code
 * HttpClient.newHttpClient()}· Apache {@code HttpClients.createDefault()}·{@code
 * WebClient.create()}. Python: {@code requests.*(…)}·{@code urlopen(…)} 에 {@code timeout=} 이 없는 호출.
 */
public final class InfraCode {

  private record Spec(String client, Pattern call, Pattern timeout) {}

  private static final List<Spec> JAVA =
      List.of(
          new Spec(
              "RestTemplate",
              Pattern.compile("new\\s+RestTemplate\\s*\\(\\s*\\)"),
              Pattern.compile(
                  "setConnectTimeout|setReadTimeout|setConnectionRequestTimeout|setRequestFactory|RestTemplateBuilder|ConnectTimeout|ReadTimeout")),
          new Spec(
              "HttpURLConnection",
              Pattern.compile("\\.openConnection\\s*\\("),
              Pattern.compile("setReadTimeout")),
          new Spec(
              "java.net.http.HttpClient",
              Pattern.compile("HttpClient\\.newHttpClient\\s*\\("),
              Pattern.compile("\\.timeout\\s*\\(|connectTimeout")),
          new Spec(
              "Apache HttpClient",
              Pattern.compile(
                  "HttpClients\\.createDefault\\s*\\(|HttpClients\\.createSystem\\s*\\("),
              Pattern.compile(
                  "RequestConfig|setSocketTimeout|setResponseTimeout|setConnectTimeout")),
          new Spec(
              "WebClient",
              Pattern.compile("WebClient\\.create\\s*\\(|WebClient\\.builder\\s*\\(\\s*\\)"),
              Pattern.compile(
                  "responseTimeout|\\.timeout\\s*\\(|ReadTimeoutHandler|CONNECT_TIMEOUT")));

  private static final Pattern PY_CALL =
      Pattern.compile(
          "\\b(requests\\.(?:get|post|put|delete|patch|head|options|request)|urlopen)\\s*\\(");

  private InfraCode() {}

  /** Java 파일(주석 지운 판). */
  public static List<CodeNode> java(String language, String path, String text) {
    List<CodeNode> out = new ArrayList<>();
    for (Spec s : JAVA) {
      if (s.timeout().matcher(text).find()) {
        continue;
      }
      Matcher m = s.call().matcher(text);
      if (m.find()) {
        out.add(fact(language, path, text, m.start(), s.client()));
      }
    }
    return out;
  }

  /** Python 파일: 호출마다(같은 줄 하나). {@code timeout=} 을 괄호 안에서 찾는다. */
  public static List<CodeNode> python(String language, String path, String text) {
    if (!text.contains("requests") && !text.contains("urlopen")) {
      return List.of();
    }
    List<CodeNode> out = new ArrayList<>();
    Matcher m = PY_CALL.matcher(text);
    while (m.find()) {
      String args = args(text, m.end());
      if (args.contains("timeout") || args.contains("**")) {
        continue;
      }
      out.add(fact(language, path, text, m.start(), m.group(1)));
    }
    return out;
  }

  /** 여는 괄호 뒤부터 짝 닫는 괄호까지. */
  static String args(String text, int from) {
    int depth = 1;
    int i = from;
    while (i < text.length() && depth > 0) {
      char c = text.charAt(i);
      if (c == '(') {
        depth++;
      } else if (c == ')') {
        depth--;
      }
      i++;
    }
    return text.substring(from, Math.max(from, i - 1));
  }

  private static CodeNode fact(String language, String path, String text, int at, String client) {
    int line = InfraXml.lineAt(text, at);
    int s = text.lastIndexOf('\n', at - 1) + 1;
    int e = text.indexOf('\n', at);
    String ev = text.substring(s, e < 0 ? text.length() : e).trim();
    return new InfraFact.Builder(language, path, line, InfraFact.K_HTTP)
        .name(client)
        .put(InfraFact.CLIENT, client)
        .put(InfraFact.EVIDENCE, ev)
        .build();
  }
}
