import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * MCI TCP 허브(채널 MciTcpClient)가 하듯 길이부(8) + 공통 헤더(50) + 개별부를 보내고 받은 전문을 그대로 찍는다(D-050 검증용).
 * 개별부 필드는 {@code 이름:길이=값}(문자: 왼쪽 정렬 + 공백) 또는 {@code 이름:길이n=값}(숫자: 오른쪽 정렬 + '0'), EUC-KR 바이트.
 * 실행: java TcpCall <포트> <인터페이스 ID> [필드 ...]
 */
public class TcpCall {

  static final Charset EUC_KR = Charset.forName("EUC-KR");

  public static void main(String[] args) throws Exception {
    StringBuilder b = new StringBuilder();
    b.append(pad(args[1], 10)).append(pad("VBK", 3)).append(pad("VBK20261127000000000001", 30)).append(pad("", 7));
    for (int i = 2; i < args.length; i++) {
      int c = args[i].indexOf(':');
      int eq = args[i].indexOf('=');
      String spec = args[i].substring(c + 1, eq);
      String v = args[i].substring(eq + 1);
      if (spec.endsWith("n")) {
        int n = Integer.parseInt(spec.substring(0, spec.length() - 1));
        b.append("0".repeat(Math.max(0, n - v.length()))).append(v);
      } else {
        b.append(pad(v, Integer.parseInt(spec)));
      }
    }
    byte[] data = b.toString().getBytes(EUC_KR);
    try (Socket s = new Socket("127.0.0.1", Integer.parseInt(args[0]))) {
      s.setSoTimeout(10000);
      OutputStream os = s.getOutputStream();
      os.write(String.format("%08d", data.length).getBytes(StandardCharsets.US_ASCII));
      os.write(data);
      os.flush();
      DataInputStream in = new DataInputStream(s.getInputStream());
      byte[] len = new byte[8];
      in.readFully(len);
      byte[] rsp = new byte[Integer.parseInt(new String(len, StandardCharsets.US_ASCII).trim())];
      in.readFully(rsp);
      System.out.println("[" + new String(len, StandardCharsets.US_ASCII) + "][" + new String(rsp, EUC_KR) + "]");
    }
  }

  static String pad(String v, int n) {
    byte[] x = v.getBytes(EUC_KR);
    return x.length >= n ? new String(x, 0, n, EUC_KR) : v + " ".repeat(n - x.length);
  }
}
