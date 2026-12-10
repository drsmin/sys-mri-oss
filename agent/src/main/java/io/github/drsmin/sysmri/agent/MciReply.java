package io.github.drsmin.sysmri.agent;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InvalidClassException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * MCI 수신부가 채널로 돌려보내는 응답(D-030). 새 서비스는 수신부 뒤에 서므로(교살자) 서비스 결과가 같아도 수신부를 거친 응답이 다를 수 있다 — 그 모양을 원본
 * 수신부 규칙대로 만들어 결과의 {@code mci} 키로 함께 비교한다.
 *
 * <ul>
 *   <li>TCP 전문: 업무 오류든 시스템 오류든 응답코드 {@code 99}·빈 본문, 정상이면 {@code 00} + {@code
 *       String.valueOf(결과)}(null 이면 빈 문자열). 결과가 Map 이고 응답 레이아웃이 있으면 수신부가 그 레이아웃으로 조립한다(D-032). 그래서
 *       record·Map·숫자 타입이 바뀌면 본문 문자열이 바뀐다. 응답 레이아웃이 있으면(D-031) 본문 대신 채널이 그 레이아웃대로 읽은 필드({@code
 *       fields})와 레이아웃을 넘는 길이({@code overflow})를 비교한다 — 채널이 떼어 버리는 공백 차이는 같다고 본다.
 *   <li>HTTP 허브: 결과를 Java 직렬화로 보내고 채널이 역직렬화한다. 직렬화가 안 되거나, 채널이 못 찾는 클래스가 들면 채널이 읽지 못한다. 오류는 HTTP
 *       500.
 * </ul>
 *
 * 채널 클래스 판정: JDK 밖 클래스마다 채널이 그 클래스를 가졌는지 본다.
 *
 * <ul>
 *   <li>채널 클래스로더(채널 모듈 빌드 + 채널 라이브러리, D-031)가 있으면 그 로더로 실제로 역직렬화한다 — 채널에 있는 클래스는 직렬 버전·필드까지 채널 것으로
 *       읽는다.
 *   <li>채널 로더에 없는(로더가 없으면 모든) JDK 밖 클래스는 원본 응답에 나왔으면 운영 채널이 공유 jar 로 가졌다고 본다(D-030) — 원본은 운영에서 돈다.
 *       원본 쪽 실행기가 그 이름과 직렬 버전을 {@code known} 에 모으고, 새 코드 쪽은 이름이 없거나 직렬 버전이 다르면 읽지 못함.
 * </ul>
 */
final class MciReply {

  static final String TCP_OK = "00";
  static final String TCP_ERROR = "99";

  private final Boundary.Kind kind;
  private final Telegram response;
  private final Map<String, Long> known;
  private final boolean learn;
  private final ClassLoader channel;

  private MciReply(Boundary b, Map<String, Long> known, boolean learn, ClassLoader channel) {
    this.kind = b.kind();
    this.response = b.response();
    this.known = known;
    this.learn = learn;
    this.channel = channel;
  }

  /**
   * 원본 쪽: 채널이 못 찾는 응답 클래스(이름 → 직렬 버전)를 {@code known} 에 모은다. MCI 경계가 아니면 null.
   *
   * @param channel 채널 클래스로더. null 이면 JDK 밖 클래스 모두를 모은다
   */
  static MciReply legacy(Boundary b, Map<String, Long> known, ClassLoader channel) {
    return b.mci() ? new MciReply(b, known, true, channel) : null;
  }

  /** 새 코드 쪽: 채널 로더 + 원본이 모은 공유 클래스만 채널이 읽는다고 본다. MCI 경계가 아니면 null. */
  static MciReply target(Boundary b, Map<String, Long> known, ClassLoader channel) {
    return b.mci() ? new MciReply(b, Map.copyOf(known), false, channel) : null;
  }

  /**
   * 실행기 결과(errCode·data 날것)에서 채널이 받는 응답.
   *
   * @param ok 정상 응답인가(errCode 0000)
   * @param data 서비스가 돌려준 값(날것, 실행 클래스로더의 객체)
   * @param side 그 실행 클래스로더
   */
  Map<String, Object> of(boolean ok, Object data, ClassLoader side) {
    Map<String, Object> out = new LinkedHashMap<>();
    if (kind == Boundary.Kind.MCI_TCP) {
      out.put("rspCode", ok ? TCP_OK : TCP_ERROR);
      String body =
          !ok || data == null
              ? ""
              : response != null && data instanceof Map<?, ?> m
                  ? response.format(m)
                  : String.valueOf(data);
      if (response == null) {
        out.put("body", body);
        return out;
      }
      if (ok) {
        out.put("fields", response.read(body));
        String over = response.overflow(body);
        if (over != null) {
          out.put("overflow", over);
        }
      }
      return out;
    }
    if (!ok) {
      out.put("http", "500");
      return out;
    }
    out.put("rspCode", TCP_OK);
    String unreadable = unreadable(data, side);
    if (unreadable != null) {
      out.put("channel", "읽지 못함 — " + unreadable);
    }
    return out;
  }

  /** 채널이 역직렬화하지 못하는 이유. 읽으면 null. */
  private String unreadable(Object data, ClassLoader side) {
    byte[] bytes;
    try (ByteArrayOutputStream buf = new ByteArrayOutputStream();
        ObjectOutputStream o = new ObjectOutputStream(buf)) {
      o.writeObject(data);
      o.flush();
      bytes = buf.toByteArray();
    } catch (IOException e) {
      return "직렬화 실패 " + e;
    }
    Map<String, Long> unseen = new TreeMap<>();
    try (ObjectInputStream in =
        new Classes(new ByteArrayInputStream(bytes), side, channel, unseen)) {
      in.readObject();
    } catch (InvalidClassException e) {
      return "채널 클래스와 직렬 버전이 다르다 " + e.getMessage();
    } catch (IOException | ClassNotFoundException e) {
      return "역직렬화 실패 " + e;
    }
    if (learn) {
      known.putAll(unseen);
      return null;
    }
    List<String> out = new ArrayList<>();
    unseen.forEach(
        (name, uid) -> {
          if (!known.containsKey(name)) {
            out.add((channel == null ? "채널에 없는 클래스 " : "채널 클래스패스에 없는 클래스 ") + name);
          } else if (!known.get(name).equals(uid)) {
            out.add("직렬 버전이 원본과 다른 클래스 " + name + "(원본 " + known.get(name) + ", 새 코드 " + uid + ")");
          }
        });
    return out.isEmpty() ? null : String.join(", ", out);
  }

  /** JDK → 채널 로더 순으로 찾고, 둘 다 없으면 실행 쪽 로더로 읽되 그 이름·직렬 버전을 {@code unseen} 에 모은다. */
  private static final class Classes extends ObjectInputStream {

    private final ClassLoader side;
    private final ClassLoader channel;
    private final Map<String, Long> unseen;

    Classes(InputStream in, ClassLoader side, ClassLoader channel, Map<String, Long> unseen)
        throws IOException {
      super(in);
      this.side = side;
      this.channel = channel;
      this.unseen = unseen;
    }

    @Override
    protected Class<?> resolveClass(ObjectStreamClass desc)
        throws IOException, ClassNotFoundException {
      String name = desc.getName();
      try {
        return Class.forName(name, false, ClassLoader.getPlatformClassLoader());
      } catch (ClassNotFoundException e) {
        // JDK 밖
      }
      if (channel != null) {
        try {
          return Class.forName(name, false, channel);
        } catch (ClassNotFoundException e) {
          // 채널에 없다 — 원본 공유 클래스인지 아래에서 가린다
        }
      }
      unseen.put(name, desc.getSerialVersionUID());
      return Class.forName(name, false, side);
    }
  }
}
