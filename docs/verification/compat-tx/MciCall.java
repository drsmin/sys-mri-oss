import java.io.ObjectInputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * MCI 허브가 하듯 {@code POST <백엔드>/mci.do}(헤더 X-MCI-IF-ID·X-MCI-GUID·X-MCI-CHANNEL, 폼)를 부르고 받은 Java 직렬화 응답을 타입째 한 줄로
 * 찍는다(D-050 검증용, 찍는 모양은 {@link TxCall#dump}). 실행: java -cp <공유 jar>:<도구> MciCall <백엔드> <인터페이스 ID> [키=값 ...]
 */
public class MciCall {

  public static void main(String[] args) throws Exception {
    StringBuilder body = new StringBuilder();
    for (int i = 2; i < args.length; i++) {
      int eq = args[i].indexOf('=');
      if (body.length() > 0) {
        body.append('&');
      }
      body.append(args[i], 0, eq).append('=')
          .append(URLEncoder.encode(args[i].substring(eq + 1), StandardCharsets.UTF_8));
    }
    HttpURLConnection c = (HttpURLConnection) URI.create(args[0] + "/mci.do").toURL().openConnection();
    c.setRequestMethod("POST");
    c.setDoOutput(true);
    c.setRequestProperty("X-MCI-IF-ID", args[1]);
    c.setRequestProperty("X-MCI-GUID", "VBK2026112700000000000000001");
    c.setRequestProperty("X-MCI-CHANNEL", "VBK");
    c.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
    int status = c.getResponseCode();
    if (status != 200) {
      System.out.println("HTTP " + status);
      return;
    }
    try (ObjectInputStream in = new ObjectInputStream(c.getInputStream())) {
      System.out.println("HTTP 200 " + TxCall.dump(in.readObject()));
    }
  }
}
