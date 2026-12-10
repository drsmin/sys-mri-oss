import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 채널 업그레이드 전후 비교용 흉내 백엔드(가상 값). 거래 게이트웨이 /core/tx.do 와 MCI 허브 /mci 를 받아 직렬화 HashMap 을 돌려주고,
 * 받은 요청(헤더 거래코드·인터페이스 ID, 본문)을 한 줄씩 기록한다 — 채널이 보낸 것도 전후가 같은지 본다.
 * 실행: java StubBackend.java <포트> <요청 기록 파일>
 */
public class StubBackend {

  public static void main(String[] args) throws IOException {
    Path log = Path.of(args[1]);
    HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.parseInt(args[0])), 0);
    s.createContext("/core/tx.do", ex -> reply(ex, log, "TX " + ex.getRequestHeaders().getFirst("X-TX-CODE"), tx(ex.getRequestHeaders().getFirst("X-TX-CODE"))));
    s.createContext("/mci", ex -> reply(ex, log, "MCI " + ex.getRequestHeaders().getFirst("X-MCI-IF-ID")
        + " channel=" + ex.getRequestHeaders().getFirst("X-MCI-CHANNEL"), mci()));
    s.start();
    if (args.length > 2) {
      tcp(Integer.parseInt(args[2]), log);
    }
  }

  /** MCI TCP 흉내: 길이부 8 + 헤더 50 + 개별부. 인터페이스 ID·개별부를 기록하고(GUID 는 시각이라 뺀다) 계좌번호 14·개설일시 14 를 준다. */
  static void tcp(int port, Path log) throws IOException {
    java.net.ServerSocket ss = new java.net.ServerSocket(port, 50, java.net.InetAddress.getByName("127.0.0.1"));
    Thread t = new Thread(() -> {
      while (true) {
        try (java.net.Socket so = ss.accept()) {
          java.io.DataInputStream in = new java.io.DataInputStream(so.getInputStream());
          byte[] len = new byte[8];
          in.readFully(len);
          byte[] data = new byte[Integer.parseInt(new String(len, StandardCharsets.US_ASCII).trim())];
          in.readFully(data);
          String all = new String(data, "MS949");
          Files.writeString(log, "TCP " + all.substring(0, 10).trim() + " " + all.substring(50) + "\n", StandardCharsets.UTF_8,
              StandardOpenOption.CREATE, StandardOpenOption.APPEND);
          String header = String.format("%-10s%-3s%-30s%-2s%-5s", all.substring(0, 10).trim(), "VBK", "G", "00", "");
          byte[] rsp = (header + "11000000000101" + "20261127120000").getBytes("MS949");
          so.getOutputStream().write(String.format("%08d", rsp.length).getBytes(StandardCharsets.US_ASCII));
          so.getOutputStream().write(rsp);
          so.getOutputStream().flush();
        } catch (IOException e) {
          return;
        }
      }
    });
    t.setDaemon(false);
    t.start();
  }

  static HashMap<String, Object> tx(String code) {
    HashMap<String, Object> r = new HashMap<>();
    r.put("errCode", "0000");
    if ("AC0101".equals(code)) {
      List<Map<String, Object>> list = new ArrayList<>();
      list.add(acct("11000000000001", "급여통장", "김가상", new BigDecimal("320000"), "01", "20200101"));
      list.add(acct("11000000000003", "보통예금<script>", "김가상", new BigDecimal("1500000"), "01", "20200102"));
      r.put("data", list);
    } else if ("AC0103".equals(code)) {
      r.put("data", acct("11000000000001", "급여통장", "김가상", new BigDecimal("320000"), "01", "20200101"));
    } else {
      r.put("errCode", "E9001");
      r.put("errMsg", "등록되지 않은 거래코드: " + code);
    }
    return r;
  }

  static HashMap<String, Object> mci() {
    HashMap<String, Object> r = new HashMap<>();
    r.put("rspCode", "00");
    List<Map<String, Object>> list = new ArrayList<>();
    HashMap<String, Object> h = new HashMap<>();
    h.put("trnDt", "20261101");
    h.put("trnAmt", new BigDecimal("10000"));
    h.put("memo", "가상 이체");
    list.add(h);
    r.put("body", list);
    return r;
  }

  static Map<String, Object> acct(String no, String nm, String cust, BigDecimal bal, String st, String dt) {
    HashMap<String, Object> m = new HashMap<>();
    m.put("acctNo", no);
    m.put("acctNm", nm);
    m.put("custNm", cust);
    m.put("balance", bal);
    m.put("status", st);
    m.put("openDt", dt);
    return m;
  }

  static void reply(HttpExchange ex, Path log, String what, Object body) throws IOException {
    String req = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    Files.writeString(log, what + " " + req + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(body);
    }
    ex.getResponseHeaders().set("Content-Type", "application/x-java-serialized-object");
    ex.sendResponseHeaders(200, bytes.size());
    ex.getResponseBody().write(bytes.toByteArray());
    ex.close();
  }
}
