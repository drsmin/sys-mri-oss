import java.io.ObjectInputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;

/**
 * 옛 채널(가상 RIA 화면)이 하듯 {@code POST <백엔드>/tx.do} 를 부르고 받은 Java 직렬화 응답을 타입째 한 줄로 찍는다(D-048 검증용).
 * 응답 클래스(원본 VO)는 클래스패스의 공유 jar 로 읽는다 — 운영 채널과 같다. 실행: java -cp <공유 jar> TxCall.java <백엔드> <거래코드|-> [키=값 ...]
 */
public class TxCall {

  public static void main(String[] args) throws Exception {
    StringBuilder body = new StringBuilder();
    for (int i = 2; i < args.length; i++) {
      int eq = args[i].indexOf('=');
      if (body.length() > 0) {
        body.append('&');
      }
      body.append(URLEncoder.encode(args[i].substring(0, eq), StandardCharsets.UTF_8))
          .append('=')
          .append(URLEncoder.encode(args[i].substring(eq + 1), StandardCharsets.UTF_8));
    }
    HttpURLConnection c = (HttpURLConnection) URI.create(args[0] + "/tx.do").toURL().openConnection();
    c.setRequestMethod("POST");
    c.setDoOutput(true);
    if (!"-".equals(args[1])) {
      c.setRequestProperty("X-TX-CODE", args[1]);
    }
    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
    c.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
    int status = c.getResponseCode();
    if (status != 200) {
      System.out.println("HTTP " + status);
      return;
    }
    try (ObjectInputStream in = new ObjectInputStream(c.getInputStream())) {
      System.out.println("HTTP 200 " + c.getContentType() + " " + dump(in.readObject()));
    }
  }

  /** 값과 Java 타입을 함께: 맵은 키 순, 원본 클래스는 직렬 필드 순. */
  static String dump(Object v) throws IllegalAccessException {
    if (v == null) {
      return "null";
    }
    Class<?> t = v.getClass();
    if (v instanceof Map<?, ?> m) {
      StringBuilder sb = new StringBuilder(t.getSimpleName()).append('{');
      Map<String, Object> sorted = new TreeMap<>();
      m.forEach((k, x) -> sorted.put(String.valueOf(k), x));
      String sep = "";
      for (Map.Entry<String, Object> e : sorted.entrySet()) {
        sb.append(sep).append(e.getKey()).append('=').append(dump(e.getValue()));
        sep = ", ";
      }
      return sb.append('}').toString();
    }
    if (v instanceof Collection<?> col) {
      StringBuilder sb = new StringBuilder(t.getSimpleName()).append('[');
      String sep = "";
      for (Object x : col) {
        sb.append(sep).append(dump(x));
        sep = ", ";
      }
      return sb.append(']').toString();
    }
    if (t.getName().startsWith("java.")) {
      return t.getSimpleName() + ":" + v;
    }
    StringBuilder sb = new StringBuilder(t.getName()).append('{');
    Map<String, Field> fields = new TreeMap<>();
    for (Class<?> k = t; k != null && k != Object.class; k = k.getSuperclass()) {
      for (Field f : k.getDeclaredFields()) {
        if (!Modifier.isStatic(f.getModifiers())) {
          fields.put(f.getName(), f);
        }
      }
    }
    String sep = "";
    for (Field f : fields.values()) {
      f.setAccessible(true);
      sb.append(sep).append(f.getName()).append('=').append(dump(f.get(v)));
      sep = ", ";
    }
    return sb.append('}').toString();
  }
}
