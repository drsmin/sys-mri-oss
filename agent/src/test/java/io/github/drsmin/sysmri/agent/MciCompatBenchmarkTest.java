package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 옛 MCI 호환 입구(D-050)를 벤치마크에서: 이체 내역 조회(BNKTRH0301, MCI HTTP)·계좌 개설(BNKACC0102, MCI TCP) 녹화를 통과시켜
 * 모으면 {@code /mci.do} 입구와 TCP 수신기가 들어가고, TCP 응답 개별부 조립·요청 개별부 자르기가 원본 수신부({@code TelegramLayout},
 * 원본 그대로 컴파일)와 같은 바이트다. 허브·채널을 바꾸지 않고 원본 백엔드와 같은 응답인지 끝까지는 docs/verification/compat-tx/.
 */
class MciCompatBenchmarkTest {

  private static final Path BENCH = Path.of("..", "benchmark").normalize();
  private static final String HIST = "jsp:/WEB-INF/jsp/transfer/transferHistList.jsp";
  private static final String OPEN = "xscr:/xscreens/ACC/ACC0102.xml";
  private static final Charset EUC_KR = Charset.forName("EUC-KR");

  private static ModernizationAgent agent;

  @BeforeAll
  static void load() throws IOException {
    agent = TransferWriteTxBenchmarkTest.agent(BENCH);
  }

  private static List<Path> cp(String key) {
    String v = System.getProperty(key);
    assertThat(v).as("Gradle 이 넘기는 하네스 클래스패스 " + key).isNotBlank();
    return Arrays.stream(v.split(File.pathSeparator)).map(Path::of).toList();
  }

  private static AgentOptions options(String entry, Path out) {
    return new AgentOptions(
        entry,
        out,
        cp("sysmri.legacy.cp"),
        cp("sysmri.target.cp"),
        null,
        null,
        3,
        null,
        null,
        Map.of(),
        List.of(),
        List.of(),
        Map.of(),
        List.of(),
        null);
  }

  @Test
  void MCI_거래를_모으면_원본_수신부와_같은_전문을_내는_호환_입구가_들어간다(@TempDir Path tmp) throws Exception {
    AgentReport hist =
        agent.run(
            options(HIST, tmp.resolve("hist")),
            new DirectoryGenerator(Path.of("src/test/resources/replay/bnktrh0301")));
    AgentReport open =
        agent.run(
            options(OPEN, tmp.resolve("open")),
            new DirectoryGenerator(Path.of("src/test/resources/replay/bnkacc0102")));
    assertThat(hist.status()).isEqualTo(AgentReport.Status.PASSED);
    assertThat(open.status()).isEqualTo(AgentReport.Status.PASSED);

    Path app = tmp.resolve("app");
    ProjectAssembly.assemble(
        List.of(tmp.resolve("hist"), tmp.resolve("open")), app, "bank-modern", null);

    assertThat(app.resolve(LegacyCompat.MCI_DIR + "BNKTRH0301.json"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "\"protocol\":\"http\"", "\"method\":\"getTransferHistList\"", "\"kind\":\"list\"");
    assertThat(app.resolve(LegacyCompat.MCI_DIR + "BNKACC0102.json"))
        .content(StandardCharsets.UTF_8)
        .contains(
            "\"protocol\":\"tcp\"",
            "\"layout\":\"ACC0102\"",
            "{\"name\":\"initAmt\",\"length\":15,\"numeric\":true}",
            "\"rspLayout\":\"ACC0102R\"");
    // 거래코드 경계 거래가 없으니 /tx.do 입구는 없고, MCI 입구 둘과 공통 도움 클래스만
    assertThat(app.resolve(LegacyCompat.gatewayPath("com.bank.modern"))).doesNotExist();
    assertThat(app.resolve(LegacyCompat.classPath("com.bank.modern", LegacyCompat.WIRE))).exists();
    assertThat(app.resolve("README.md"))
        .content(StandardCharsets.UTF_8)
        .contains("옛 MCI 호환 입구", "받는 인터페이스: BNKACC0102, BNKTRH0301")
        .doesNotContain("받는 거래코드");

    Path classes = tmp.resolve("classes");
    JavaBuild.Result built =
        JavaBuild.compile(
            JavaBuild.javaFiles(app.resolve("src/main/java")), cp("sysmri.target.cp"), classes, 21);
    assertThat(built.ok()).as(built.log()).isTrue();

    List<URL> urls = new ArrayList<>();
    urls.add(classes.toUri().toURL());
    urls.add(app.resolve("src/main/resources").toUri().toURL());
    for (Path p : cp("sysmri.target.cp")) {
      urls.add(p.toUri().toURL());
    }
    try (URLClassLoader cl =
            new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
        URLClassLoader legacy =
            new URLClassLoader(
                new URL[] {
                  tmp.resolve("open/legacy/classes").toUri().toURL(),
                  BENCH.resolve("bank-core/src/main/resources").toUri().toURL()
                },
                ClassLoader.getPlatformClassLoader())) {
      Class<?> ctxType = cl.loadClass("org.springframework.context.ApplicationContext");
      Class<?> http = cl.loadClass("com.bank.modern.compat.LegacyMciGateway");
      Object gw = http.getConstructor(ctxType, String.class).newInstance(null, "");
      assertThat(codes(gw)).containsExactly("BNKTRH0301");
      Class<?> tcp = cl.loadClass("com.bank.modern.compat.LegacyMciTcpListener");
      Object listener =
          tcp.getConstructor(ctxType, String.class, String.class).newInstance(null, "", "");
      assertThat(codes(listener)).containsExactly("BNKACC0102");
      sameAsLegacyReceiver(cl, tcp, legacy);
      unknownInterfaceIs99(tcp, listener);
    }
  }

  @SuppressWarnings("unchecked")
  private static Set<String> codes(Object o) throws ReflectiveOperationException {
    return (Set<String>) o.getClass().getMethod("codes").invoke(o);
  }

  /** 응답 조립·요청 자르기를 원본 {@code TelegramLayout} 과 같은 입력으로 — 넘침·한글·음수·0 채움·빈 값. */
  private static void sameAsLegacyReceiver(ClassLoader cl, Class<?> tcp, ClassLoader legacy)
      throws Exception {
    Class<?> layout = legacy.loadClass("com.bank.gateway.mci.TelegramLayout");
    Object rsp = layout.getMethod("load", String.class).invoke(null, "ACC0102R");
    Object req = layout.getMethod("load", String.class).invoke(null, "ACC0102");
    Class<?> node = cl.loadClass("com.fasterxml.jackson.databind.JsonNode");
    Object mapper =
        cl.loadClass("com.fasterxml.jackson.databind.ObjectMapper").getConstructor().newInstance();
    Object route =
        mapper
            .getClass()
            .getMethod("readTree", String.class)
            .invoke(
                mapper,
                Files.readString(
                    Path.of(cl.getResource("sysmri/compat/mci/BNKACC0102.json").toURI())));
    Object rspFields = node.getMethod("path", String.class).invoke(route, "rspFields");
    Object reqFields = node.getMethod("path", String.class).invoke(route, "fields");
    java.lang.reflect.Method format = tcp.getDeclaredMethod("format", node, Map.class);
    java.lang.reflect.Method parse = tcp.getDeclaredMethod("parse", node, byte[].class);
    format.setAccessible(true);
    parse.setAccessible(true);
    List<Map<String, Object>> values =
        List.of(
            map("acctNo", "11000000000101", "openDtm", "20261127193000"),
            map("acctNo", "1100000000010199", "openDtm", null),
            map("acctNo", "  가나다  ", "openDtm", 20261127L),
            map("acctNo", "", "openDtm", "x"),
            map());
    for (Map<String, Object> v : values) {
      assertThat(format.invoke(null, rspFields, v))
          .as("응답 조립 %s", v)
          .isEqualTo(layout.getMethod("format", Map.class).invoke(rsp, new HashMap<>(v)));
    }
    String header = String.format("%-10s%-3s%-30s%-2s%-5s", "BNKACC0102", "VBK", "VBK1", "", "");
    for (String body :
        List.of(
            String.format("%-10s%-50s%015d", "C000000001", "급여통장", 10000),
            String.format("%-10s%-50s%-15s", "", "", ""),
            String.format("%-10s%-50s%-15s", " C0001", "  공백  ", "-12"))) {
      byte[] data = (header + body).getBytes(EUC_KR);
      assertThat(parse.invoke(null, reqFields, data))
          .as("요청 자르기 %s", body)
          .isEqualTo(layout.getMethod("parse", byte[].class, int.class).invoke(req, data, 50));
    }
  }

  /** 모르는 인터페이스는 원본 수신부처럼 헤더를 되돌리고 응답코드 99·본문 없음. */
  private static void unknownInterfaceIs99(Class<?> tcp, Object listener) throws Exception {
    String header = String.format("%-10s%-3s%-30s%-2s%-5s", "BNKXXX9999", "VBK", "VBK1", "", "");
    byte[] data = header.getBytes(StandardCharsets.US_ASCII);
    byte[] out =
        (byte[])
            tcp.getMethod("reply", byte[].class, byte[].class)
                .invoke(listener, "00000050".getBytes(StandardCharsets.US_ASCII), data);
    String s = new String(out, StandardCharsets.US_ASCII);
    assertThat(s).hasSize(58).startsWith("00000050BNKXXX9999VBKVBK1");
    assertThat(s.substring(8 + 43, 8 + 45)).isEqualTo("99");
  }

  private static Map<String, Object> map(Object... kv) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < kv.length; i += 2) {
      m.put((String) kv[i], kv[i + 1]);
    }
    return m;
  }
}
