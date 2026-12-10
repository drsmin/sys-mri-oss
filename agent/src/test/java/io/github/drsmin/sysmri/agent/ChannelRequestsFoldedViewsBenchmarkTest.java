package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.analysis.ProjectAnalyzer;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 상수 접기·다른 클래스 도우미·커스텀 인자 리졸버(D-059)를 벤치 채널 사본에서. 원본은 그대로 두고 사본만 바꿔, 판정 요청 목록·뷰 연결·백엔드 거래 연결이 원본과
 * 같은지 본다.
 */
class ChannelRequestsFoldedViewsBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final String CH = "bank-channel/src/main/";
  private static final String PKG = CH + "java/com/bank/channel/";
  private static final Map<String, String> VALUES =
      Map.of("custNo", "C000000001", "acctNo", "11000000000001", "acctNm", "새통장");
  private static final String LIST = "java:com.bank.channel.account.web.AccountController#list";

  private static CodeGraph graph(Path root) throws IOException {
    return ProjectAnalyzer.installed().analyze(root).graph();
  }

  private static List<String> lines(ChannelRequests.Result r) {
    return r.requests().stream()
        .map(q -> q.name() + " " + q.method() + " " + q.path() + " " + q.body())
        .toList();
  }

  /** 이 메서드에서 나가는, 소스 안 다른 노드로의 연결(도우미 호출 CALLS 는 사본에만 있어 뺀다). */
  private static List<String> outgoing(CodeGraph g, String from) {
    return g.edges().stream()
        .filter(e -> e.from().equals(from) && !e.to().contains(".web.Account"))
        .map(e -> e.kind() + " " + e.to())
        .sorted()
        .toList();
  }

  private static void edit(Path file, String from, String to) throws IOException {
    String s = Files.readString(file);
    assertThat(s).contains(from);
    Files.writeString(file, s.replace(from, to));
  }

  @Test
  void 이어_붙인_상수_다른_클래스_도우미_리졸버로_바꿔도_원본과_같다(@TempDir Path copy) throws IOException {
    copyTree(BENCH, copy);
    // 거래코드를 이어 붙인 상수로(같은 인터페이스 안)
    edit(
        copy.resolve(PKG + "common/tx/TxCodes.java"),
        "String ACCOUNT_LIST = \"AC0101\";",
        "String ACCOUNT = \"AC\";\n    String ACCOUNT_LIST = ACCOUNT + \"01\" + \"01\";");
    Path acct = copy.resolve(PKG + "account/web/AccountController.java");
    // 뷰 이름: 다른 클래스 상수를 이어 붙인 상수 · 필드로 받은 다른 클래스 도우미
    edit(acct, "        return \"account/accountList\";", "        return AccountPaths.LIST;");
    edit(acct, "        return \"account/balance\";", "        return views.balance();");
    edit(
        acct,
        "    @RequestMapping(\"/list.do\")",
        "    private final AccountViewHelper views = new AccountViewHelper();\n\n"
            + "    @RequestMapping(\"/list.do\")");
    // 요청 값: 등록된 커스텀 인자 리졸버가 읽는다
    edit(
        acct,
        "public String list(HttpServletRequest request, ModelMap model) {\n"
            + "        String custNo = request.getParameter(\"custNo\");",
        "public String list(@com.bank.channel.common.web.LoginCustomer String custNo, ModelMap model) {");
    Files.writeString(
        acct.resolveSibling("AccountPaths.java"),
        """
        package com.bank.channel.account.web;

        import com.bank.channel.common.web.ViewDirs;

        final class AccountPaths {
            static final String LIST = ViewDirs.ACCOUNT + "accountList";
        }
        """);
    Files.writeString(
        acct.resolveSibling("AccountViewHelper.java"),
        """
        package com.bank.channel.account.web;

        import static com.bank.channel.common.web.ViewDirs.ACCOUNT;

        class AccountViewHelper {
            String balance() {
                return ACCOUNT + "balance";
            }
        }
        """);
    addCommonWeb(copy);

    CodeGraph before = graph(BENCH);
    CodeGraph after = graph(copy);
    ChannelRequests.Result want =
        ChannelRequests.of(before, "bank-channel", VALUES, StandardCharsets.UTF_8);
    ChannelRequests.Result got =
        ChannelRequests.of(after, "bank-channel", VALUES, StandardCharsets.UTF_8);
    assertThat(lines(got)).isEqualTo(lines(want));
    assertThat(got.views()).isEqualTo(want.views());
    assertThat(outgoing(after, LIST)).isNotEmpty().isEqualTo(outgoing(before, LIST));
    assertThat(after.nodes().get(LIST).attributes())
        .containsEntry("http.params", "custNo")
        .containsEntry("http.resolvers", "com.bank.channel.common.web.LoginCustomerResolver");
  }

  /** 공통 뷰 폴더 상수·로그인 고객 애노테이션·그 리졸버(디스패처 XML 에 등록). */
  private static void addCommonWeb(Path copy) throws IOException {
    Path common = copy.resolve(PKG + "common/web");
    Files.createDirectories(common);
    Files.writeString(
        common.resolve("ViewDirs.java"),
        "package com.bank.channel.common.web;\n\n"
            + "public interface ViewDirs {\n    String ACCOUNT = \"account/\";\n}\n");
    Files.writeString(
        common.resolve("LoginCustomer.java"),
        "package com.bank.channel.common.web;\n\npublic @interface LoginCustomer {}\n");
    Files.writeString(
        common.resolve("LoginCustomerResolver.java"),
        """
        package com.bank.channel.common.web;

        import org.springframework.core.MethodParameter;
        import org.springframework.web.method.support.HandlerMethodArgumentResolver;

        public class LoginCustomerResolver implements HandlerMethodArgumentResolver {
            public boolean supportsParameter(MethodParameter p) {
                return p.hasParameterAnnotation(LoginCustomer.class);
            }

            public Object resolveArgument(MethodParameter p, Object mav,
                    org.springframework.web.context.request.NativeWebRequest req, Object f) {
                return req.getParameter("custNo");
            }
        }
        """);
    edit(
        copy.resolve(CH + "webapp/WEB-INF/config/dispatcher-servlet.xml"),
        "<mvc:annotation-driven/>",
        "<mvc:annotation-driven>\n        <mvc:argument-resolvers>\n"
            + "            <bean class=\"com.bank.channel.common.web.LoginCustomerResolver\"/>\n"
            + "        </mvc:argument-resolvers>\n    </mvc:annotation-driven>");
  }

  private static void copyTree(Path from, Path to) throws IOException {
    try (Stream<Path> files = Files.walk(from)) {
      for (Path p : files.toList()) {
        Path t = to.resolve(from.relativize(p).toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(t);
        } else {
          Files.copy(p, t);
        }
      }
    }
  }
}
