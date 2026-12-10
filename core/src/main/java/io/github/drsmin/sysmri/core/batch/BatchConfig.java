package io.github.drsmin.sysmri.core.batch;

import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 배치·스케줄 점검 기준(D-121). 결과서 기준 파일의 {@code batch.*} 키(기본값은 core 자원 {@code default.criteria}).
 *
 * <ul>
 *   <li>{@code <규칙>.level}·{@code .level.<갈래>}·{@code .off}
 *   <li>{@code online.hours} 온라인 업무 시간({@code 08:00-18:00}, 쉼표로 여럿) · {@code window.minutes} 실측이 없을
 *       때 한 번 실행을 몇 분으로 볼지 · {@code commit.max} 이보다 큰 청크는 큼 · {@code long.minutes} 실측 p95 문턱 ·
 *       {@code fail.rate} 실패 비율 문턱 · {@code frequent.minutes} 이 간격 이하로 쓰면 잦음
 * </ul>
 *
 * @param values {@code batch.} 뒤 키 → 값
 */
public record BatchConfig(Map<String, String> values) {

  public static final List<String> NUMBERS =
      List.of("window.minutes", "commit.max", "long.minutes", "fail.rate", "frequent.minutes");

  public static final List<String> WORDS = List.of("online.hours");

  private static final Pattern RANGE =
      Pattern.compile("^\\s*(\\d{1,2})(?::(\\d{2}))?\\s*-\\s*(\\d{1,2})(?::(\\d{2}))?\\s*$");

  public BatchConfig {
    values = Map.copyOf(new TreeMap<>(values));
  }

  public static BatchConfig defaults() {
    return io.github.drsmin.sysmri.core.mri.MriCriteria.defaults().batch();
  }

  public String level(BatchRule rule, String variant) {
    String p = rule.id() + ".level";
    if (variant != null && !variant.isEmpty() && values.containsKey(p + "." + variant)) {
      return values.get(p + "." + variant);
    }
    String v = values.get(p);
    if (v == null) {
      throw new IllegalArgumentException("기준에 배치 규칙 중요도가 없다: batch." + p);
    }
    return v;
  }

  public boolean off(BatchRule rule) {
    return Boolean.parseBoolean(values.get(rule.id() + ".off"));
  }

  private double number(String key, double dflt) {
    String v = values.get(key);
    return v == null || v.isBlank() ? dflt : Double.parseDouble(v.trim());
  }

  public int windowMinutes() {
    return (int) Math.max(1, number("window.minutes", 30));
  }

  public int commitMax() {
    return (int) number("commit.max", 5000);
  }

  public double longMinutes() {
    return number("long.minutes", 60);
  }

  public double failRate() {
    return number("fail.rate", 0.05);
  }

  public int frequentMinutes() {
    return (int) number("frequent.minutes", 1);
  }

  /** 온라인 업무 시간(하루 분). */
  public BitSet online() {
    return hours(values.getOrDefault("online.hours", "08:00-18:00"));
  }

  public String onlineText() {
    return values.getOrDefault("online.hours", "08:00-18:00").trim();
  }

  static BitSet hours(String spec) {
    BitSet b = new BitSet(Cron.DAY);
    if (spec == null || spec.isBlank()) {
      return b;
    }
    for (String part : spec.split(",")) {
      Matcher m = RANGE.matcher(part);
      if (!m.matches()) {
        throw new IllegalArgumentException("batch.online.hours 는 08:00-18:00 꼴(쉼표로 여럿): " + spec);
      }
      int from =
          Integer.parseInt(m.group(1)) * 60
              + (m.group(2) == null ? 0 : Integer.parseInt(m.group(2)));
      int to =
          Integer.parseInt(m.group(3)) * 60
              + (m.group(4) == null ? 0 : Integer.parseInt(m.group(4)));
      if (from > Cron.DAY || to > Cron.DAY) {
        throw new IllegalArgumentException("batch.online.hours 시각이 24:00 을 넘는다: " + spec);
      }
      if (from <= to) {
        b.set(from, to);
      } else {
        b.set(from, Cron.DAY);
        b.set(0, to);
      }
    }
    return b;
  }

  /** 기준 파일 한 줄 검사({@code online.hours}). 그 밖 키는 null. */
  public static Boolean checkKey(String rest, String value) {
    if (rest.equals("online.hours")) {
      hours(value);
      return true;
    }
    return null;
  }
}
