package io.github.drsmin.sysmri.core.infra;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 크기·시간 단위 읽기(D-122): K8s 수량(512Mi·1Gi·500M), JVM -Xmx(2g), Spring 기간(30s·500ms·PT1M). */
public final class InfraUnits {

  private static final Pattern QTY = Pattern.compile("^(\\d+(?:\\.\\d+)?)\\s*([a-zA-Z]*)$");
  private static final Pattern XMX = Pattern.compile("-Xmx(\\d+)([kKmMgGtT]?)\\b");
  private static final Pattern RAM = Pattern.compile("-XX:MaxRAMPercentage=(\\d+(?:\\.\\d+)?)");
  private static final Pattern DUR =
      Pattern.compile("^(-?\\d+(?:\\.\\d+)?)\\s*(ns|us|ms|s|m|h|d)?$");

  private InfraUnits() {}

  /** K8s·compose 메모리 수량 → MB(못 읽으면 -1). */
  public static long megabytes(String v) {
    if (v == null) {
      return -1;
    }
    Matcher m = QTY.matcher(v.trim());
    if (!m.matches()) {
      return -1;
    }
    double n = Double.parseDouble(m.group(1));
    double mb =
        switch (m.group(2)) {
          case "" -> n / (1024 * 1024);
          case "k", "K", "Ki", "kb", "KB" -> n / 1024;
          case "M", "m", "Mi", "mb", "MB" -> n;
          case "G", "g", "Gi", "gb", "GB" -> n * 1024;
          case "T", "t", "Ti" -> n * 1024 * 1024;
          default -> -1;
        };
    return mb < 0 ? -1 : Math.round(mb);
  }

  /** 문자열 안 마지막 {@code -Xmx} → MB(없으면 -1). */
  public static long xmx(String text) {
    if (text == null) {
      return -1;
    }
    Matcher m = XMX.matcher(text);
    long out = -1;
    while (m.find()) {
      long n = Long.parseLong(m.group(1));
      out =
          switch (m.group(2).toLowerCase(Locale.ROOT)) {
            case "k" -> n / 1024;
            case "m" -> n;
            case "g" -> n * 1024;
            case "t" -> n * 1024 * 1024;
            default -> n / (1024 * 1024);
          };
    }
    return out;
  }

  /** {@code -XX:MaxRAMPercentage} 값(없으면 null). */
  public static String ramPercent(String text) {
    if (text == null) {
      return null;
    }
    Matcher m = RAM.matcher(text);
    String out = null;
    while (m.find()) {
      out = m.group(1);
    }
    return out;
  }

  /**
   * 기간 → 밀리초. 숫자만이면 {@code unit}(ms·s·m) 로 본다. 못 읽으면 null.
   *
   * @param unit 단위 없는 숫자의 단위
   */
  public static Long millis(String v, String unit) {
    if (v == null || v.isBlank()) {
      return null;
    }
    String s = v.trim();
    if (s.toUpperCase(Locale.ROOT).startsWith("P")) {
      try {
        return java.time.Duration.parse(s.toUpperCase(Locale.ROOT)).toMillis();
      } catch (RuntimeException e) {
        return null;
      }
    }
    Matcher m = DUR.matcher(s);
    if (!m.matches()) {
      return null;
    }
    double n = Double.parseDouble(m.group(1));
    return Math.round(n * factor(m.group(2) == null ? unit : m.group(2)));
  }

  private static double factor(String u) {
    return switch (u) {
      case "ns" -> 1.0 / 1_000_000;
      case "us" -> 1.0 / 1000;
      case "s" -> 1000;
      case "m" -> 60_000;
      case "h" -> 3_600_000;
      case "d" -> 86_400_000;
      default -> 1;
    };
  }

  /** 정수(못 읽으면 null). */
  public static Long number(String v) {
    if (v == null) {
      return null;
    }
    try {
      return Long.parseLong(v.trim());
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /** 사람이 읽는 시간: 1500 → "1.5초", 1800000 → "30분". */
  public static String human(long ms) {
    if (ms < 0) {
      return "무한(" + ms + ")";
    }
    if (ms == 0) {
      return "0(무한)";
    }
    if (ms % 3_600_000 == 0) {
      return ms / 3_600_000 + "시간";
    }
    if (ms % 60_000 == 0) {
      return ms / 60_000 + "분";
    }
    if (ms % 1000 == 0) {
      return ms / 1000 + "초";
    }
    return ms >= 1000 ? String.format(Locale.ROOT, "%.1f초", ms / 1000.0) : ms + "ms";
  }
}
