package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 에이전트 보안·가드레일 점검(D-115)이 보는 함수 몸체 호출. 뜻은 core 규칙이 아니라 여기서 호출 이름 묶음으로만 정한다: 셸·코드 실행, 되돌리기 어려운 바깥
 * 동작(쓰기·삭제·발송), 바깥 내용 읽기(웹·문서·메일·검색). 찾으면 {@code 호출@경로:줄} 하나(처음 나온 것)를 돌려준다.
 */
final class PyGuards {

  /** 셸·코드 실행. */
  static final Set<String> EXEC =
      Set.of(
          "subprocess.run",
          "subprocess.Popen",
          "subprocess.call",
          "subprocess.check_output",
          "subprocess.check_call",
          "subprocess.getoutput",
          "os.system",
          "os.popen",
          "os.execv",
          "os.execvp",
          "os.spawnv",
          "eval",
          "exec",
          "PythonREPL",
          "PythonAstREPLTool",
          "PythonREPLTool",
          "ShellTool",
          "BashProcess",
          "asyncio.create_subprocess_shell",
          "asyncio.create_subprocess_exec");

  /** 바깥 동작(받는 쪽 상관없이 끝 이름). */
  private static final Set<String> EFFECT_LAST =
      Set.of(
          "sendmail",
          "send_mail",
          "send_message",
          "commit",
          "delete_object",
          "delete_objects",
          "put_object",
          "delete_item",
          "put_item",
          "update_item",
          "rmtree");

  private static final Set<String> EFFECT =
      Set.of(
          "os.remove",
          "os.unlink",
          "os.rmdir",
          "os.rename",
          "shutil.rmtree",
          "shutil.move",
          "smtplib.SMTP",
          "smtplib.SMTP_SSL");

  /** HTTP 를 부르는 받는 쪽(requests·httpx·세션·클라이언트). */
  private static final Pattern HTTP =
      Pattern.compile(
          "(?i)(requests|httpx|aiohttp|urllib3|http|session|client|api)(\\..*)?|.*(session|client|http)");

  private static final Set<String> HTTP_WRITE = Set.of("post", "put", "patch", "delete");

  /** 바깥 내용 읽기. */
  private static final Set<String> INPUT =
      Set.of(
          "urlopen",
          "urllib.request.urlopen",
          "BeautifulSoup",
          "TavilyClient",
          "TavilySearch",
          "TavilySearchResults",
          "DuckDuckGoSearchRun",
          "DuckDuckGoSearchResults",
          "imaplib.IMAP4",
          "imaplib.IMAP4_SSL",
          "wikipedia.page",
          "wikipedia.summary",
          "wikipedia.search",
          "trafilatura.fetch_url",
          "firecrawl.scrape_url");

  private static final Set<String> INPUT_LAST =
      Set.of(
          "similarity_search",
          "similarity_search_with_score",
          "max_marginal_relevance_search",
          "get_relevant_documents",
          "aget_relevant_documents",
          "scrape_url",
          "crawl_url",
          "fetch_url");

  private static final Pattern SEARCH_CLIENT =
      Pattern.compile("(?i).*(tavily|ddg|duckduckgo|serp|google|bing|exa|brave|retriever).*");

  private PyGuards() {}

  static String exec(List<Call> calls, String path) {
    for (Call c : calls) {
      if (EXEC.contains(c.target()) || EXEC.contains(c.last()) && !c.target().contains(".")) {
        return at(c, path);
      }
    }
    return null;
  }

  static String effect(List<Call> calls, String path) {
    for (Call c : calls) {
      String t = c.target();
      if (EFFECT.contains(t)
          || (EFFECT_LAST.contains(c.last()) && !c.receiver().isEmpty())
          || (HTTP_WRITE.contains(c.last()) && HTTP.matcher(c.receiver()).matches())) {
        return at(c, path);
      }
    }
    return null;
  }

  static String input(List<Call> calls, String path) {
    for (Call c : calls) {
      if (known(c) || client(c)) {
        return at(c, path);
      }
    }
    return null;
  }

  /** 이름으로 아는 읽기 호출·문서 로더 클래스. */
  private static boolean known(Call c) {
    String last = c.last();
    return INPUT.contains(c.target())
        || INPUT.contains(last) && !c.target().contains(".")
        || INPUT_LAST.contains(last)
        || last.endsWith("Loader") && Character.isUpperCase(last.charAt(0));
  }

  /** HTTP 클라이언트의 get·검색 클라이언트·리트리버 호출. */
  private static boolean client(Call c) {
    String last = c.last();
    String recv = c.receiver();
    if (last.equals("get") || last.equals("request")) {
      return HTTP.matcher(recv).matches();
    }
    return Set.of("search", "invoke", "results").contains(last)
        && SEARCH_CLIENT.matcher(recv).matches();
  }

  private static String at(Call c, String path) {
    return c.target() + "@" + path + ":" + c.line();
  }
}
