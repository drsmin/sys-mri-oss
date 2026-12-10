package io.github.drsmin.sysmri.agent;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * MCI TCP 고정길이 전문 개별부 흉내(D-029). 분석 3단계가 그래프에 남긴 레이아웃({@code telegram.fields}·{@code
 * telegram.types})으로, 채널이 조립한 바이트를 백엔드 수신부가 잘라 읽은 값을 만든다 — 원본·새 코드 모두 이 값을 받는다(새 서비스는 MCI 수신부 뒤에
 * 선다).
 *
 * <p>조립: 문자 필드는 왼쪽 정렬 + 공백, 바이트 길이를 넘으면 자른다. 숫자 필드는 값이 정수면 오른쪽 정렬 + '0'(정수가 아니면 문자처럼). 길이는 EUC-KR
 * 바이트. 수신: 필드 순서대로 바이트를 잘라 앞뒤 공백을 뗀다. 그래서 백엔드에는 레이아웃 필드가 <b>늘 모두</b> 오고(안 보낸 값 = 빈 문자열), 레이아웃에 없는
 * 키는 오지 않는다.
 *
 * @param id 레이아웃 ID
 * @param fields 개별부 필드(순서대로)
 * @param openField 채널이 본문 끝까지 읽는 마지막 필드(응답, 그래프 DEPENDS_ON {@code telegram.read.open}, D-033). 없으면
 *     null
 */
public record Telegram(String id, List<Field> fields, String openField) {

  public static final Charset CHARSET = Charset.forName("EUC-KR");

  /**
   * @param name 필드 이름(백엔드 입력 Map 키)
   * @param length 바이트 길이
   * @param numeric 숫자 필드(형식 {@code N…})
   */
  public record Field(String name, int length, boolean numeric) {}

  public Telegram {
    fields = List.copyOf(fields);
    if (openField != null
        && (fields.isEmpty() || !fields.get(fields.size() - 1).name().equals(openField))) {
      throw new IllegalArgumentException("끝까지 읽는 필드는 마지막 필드여야 한다: " + openField);
    }
  }

  /** 채널이 레이아웃 길이대로 자르는 전문. */
  public Telegram(String id, List<Field> fields) {
    this(id, fields, null);
  }

  /** 마지막 필드를 채널이 본문 끝까지 읽는 같은 레이아웃(D-033). */
  Telegram readingRest(String field) {
    return new Telegram(id, fields, field);
  }

  /** 레이아웃 노드(분석기 {@code container.type=telegram.layout})에서. */
  static Telegram of(CodeNode layout) {
    Map<String, String> a = layout.attributes();
    Map<String, String> types = new LinkedHashMap<>();
    for (String t : a.getOrDefault("telegram.types", "").split(",")) {
      int c = t.indexOf(':');
      if (c > 0) {
        types.put(t.substring(0, c), t.substring(c + 1));
      }
    }
    List<Field> fields = new ArrayList<>();
    for (String f : a.getOrDefault("telegram.fields", "").split(",")) {
      int c = f.lastIndexOf(':');
      if (c <= 0) {
        continue;
      }
      String name = f.substring(0, c);
      String type = types.getOrDefault(name, "").toUpperCase(Locale.ROOT);
      fields.add(new Field(name, Integer.parseInt(f.substring(c + 1)), type.startsWith("N")));
    }
    if (fields.isEmpty()) {
      throw new UnsupportedTransactionException("전문 레이아웃에 필드가 없다: " + layout.id());
    }
    return new Telegram(a.getOrDefault("telegram.id", layout.name()), fields);
  }

  /** 개별부 바이트 길이. */
  public int length() {
    return fields.stream().mapToInt(Field::length).sum();
  }

  /** 채널 입력(빠진 키 = 보내지 않음)을 전문으로 조립해 수신부가 읽은 값. */
  public Map<String, String> wire(Map<String, String> input) {
    StringBuilder body = new StringBuilder();
    for (Field f : fields) {
      String v = input.get(f.name());
      body.append(f.numeric() && isInteger(v) ? zeros(v.strip(), f.length()) : text(v, f.length()));
    }
    byte[] built = body.toString().getBytes(CHARSET);
    byte[] bytes = Arrays.copyOf(built, length());
    // 잘린 한글 반쪽이 '?' 한 바이트로 바뀌면 짧아진다 — 모자란 끝은 공백
    Arrays.fill(bytes, Math.min(built.length, bytes.length), bytes.length, (byte) ' ');
    Map<String, String> out = new LinkedHashMap<>();
    int pos = 0;
    for (Field f : fields) {
      out.put(f.name(), new String(bytes, pos, f.length(), CHARSET).trim());
      pos += f.length();
    }
    return out;
  }

  /**
   * 응답 개별부를 이 레이아웃대로 읽은 값(D-031): 필드 순서대로 바이트를 잘라 앞뒤 공백을 뗀다. 본문이 짧으면 모자란 필드는 빈 문자열, 길면 남는 바이트는 읽지
   * 않는다 — 넘치면 {@link #overflow(String)} 가 알린다. 단 채널이 끝까지 읽는 필드({@link #openField()})는 남는 바이트까지 그
   * 값이다(D-033).
   */
  public Map<String, String> read(String body) {
    byte[] bytes = (body == null ? "" : body).getBytes(CHARSET);
    Map<String, String> out = new LinkedHashMap<>();
    int pos = 0;
    for (Field f : fields) {
      int from = Math.min(pos, bytes.length);
      int to = f.name().equals(openField) ? bytes.length : Math.min(pos + f.length(), bytes.length);
      out.put(f.name(), new String(bytes, from, to - from, CHARSET).trim());
      pos += f.length();
    }
    return out;
  }

  /**
   * 본문이 레이아웃보다 길면 그 설명, 아니면 null. 짧은 본문은 채널이 공백으로 읽으므로(앞뒤 공백을 뗀다) 알리지 않는다 — 원본 수신부도 응답을 채우지 않고 문자열
   * 그대로 싣는다. 끝의 공백은 넘쳐도 읽을 값이 없으니 세지 않는다. 채널이 끝까지 읽는 필드가 있으면 늘 null.
   */
  public String overflow(String body) {
    if (openField != null) {
      return null; // 넘는 바이트는 끝까지 읽는 필드 값에 들어가 그 필드로 비교된다
    }
    int n = (body == null ? "" : body).stripTrailing().getBytes(CHARSET).length;
    return n <= length()
        ? null
        : n + "바이트 — 레이아웃 " + id + " 은 " + length() + "바이트, 넘는 바이트는 채널이 읽지 않는다";
  }

  /**
   * 응답 개별부 조립(D-032, 원본 수신부 {@code TelegramLayout.format} 관행): 필드 순서대로 값({@code String.valueOf} 후
   * 앞뒤 공백 뗌, 없으면 빈 값)을 싣는다. 숫자 필드는 정수면 '0' 채움, 아니면 문자처럼. 넘치면 자른다.
   */
  public String format(Map<?, ?> values) {
    StringBuilder body = new StringBuilder();
    for (Field f : fields) {
      Object raw = values.get(f.name());
      String v = raw == null ? "" : String.valueOf(raw).trim();
      body.append(f.numeric() && isInteger(v) ? zeros(v, f.length()) : text(v, f.length()));
    }
    return body.toString();
  }

  /** 케이스 입력을 전문 값으로 바꾸고, 같아진 케이스는 처음 것만 둔다(번호는 다시 매긴다). */
  public List<CharacterizationCase> shape(List<CharacterizationCase> cases) {
    Set<Map<String, String>> seen = new LinkedHashSet<>();
    List<CharacterizationCase> out = new ArrayList<>();
    for (CharacterizationCase c : cases) {
      Map<String, String> w = wire(c.input());
      if (seen.add(w)) {
        out.add(
            new CharacterizationCase(
                String.format(Locale.ROOT, "c%02d", out.size() + 1), c.label(), w));
      }
    }
    return out;
  }

  /** 필드 표(브리프). */
  public String describe() {
    List<String> out = new ArrayList<>();
    for (Field f : fields) {
      out.add("`" + f.name() + "` " + f.length() + (f.numeric() ? " 숫자" : " 문자"));
    }
    return String.join(" · ", out);
  }

  private static boolean isInteger(String v) {
    return v != null && v.strip().matches("-?\\d+");
  }

  /** 채널 TelegramBuilder.number 관행: 앞을 '0' 으로 채운다(음수는 '-' 앞에 0). 길이를 넘으면 뒤 자리만 남긴다(가정). */
  private static String zeros(String v, int length) {
    boolean negative = v.startsWith("-");
    String digits = (negative ? v.substring(1) : v).replaceFirst("^0+(?=\\d)", "");
    String s = (negative ? "-" : "") + digits;
    if (s.length() >= length) {
      return s.substring(s.length() - length);
    }
    return "0".repeat(length - s.length()) + s;
  }

  /** 왼쪽 정렬 + 공백, 바이트 길이를 넘으면 그 바이트까지(채널 TelegramBuilder.text 관행). */
  private static String text(String v, int length) {
    String value = v == null ? "" : v;
    byte[] b = value.getBytes(CHARSET);
    if (b.length >= length) {
      return new String(b, 0, length, CHARSET);
    }
    return value + " ".repeat(length - b.length);
  }
}
