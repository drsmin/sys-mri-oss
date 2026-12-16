package io.github.drsmin.sysmri.core.fix;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 작업 하나 = 소견 하나(D-125). {@code id} 는 줄 번호가 아니라 분야·규칙·갈래·파일·대상·근거(줄 번호 뺀)로 만들어, 앞선 수정으로 줄이 밀려도 같은
 * 소견이면 같은 ID 다. {@code key} 는 근거를 뺀 자리 열쇠 — 근거만 바뀐(예: 복잡도 26 → 18) 소견을 "남음(근거 바뀜)" 으로 잇는다.
 *
 * @param line 0 = 줄 모름
 * @param status 지난 판 대비: 빈 값(지난 판 없음)·{@code new}·{@code open}·{@code changed}, 판단 파일이 있으면 {@code
 *     decided}(오탐·받아들임)·{@code human}(사람 확인 필요·못 고침)
 */
public record FixTask(
    String id,
    FixArea area,
    String rule,
    String variant,
    String title,
    String ref,
    String level,
    String certainty,
    String path,
    int line,
    String target,
    String evidence,
    String note,
    String why,
    String advice,
    List<String> entries,
    String key,
    String status) {

  public FixTask {
    variant = nz(variant);
    ref = nz(ref);
    path = nz(path);
    target = nz(target);
    evidence = nz(evidence);
    note = nz(note);
    why = nz(why);
    advice = nz(advice);
    entries = entries == null ? List.of() : List.copyOf(entries);
    key = nz(key);
    status = nz(status);
  }

  /** 위치 {@code 경로:줄} (줄 모르면 경로만). */
  public String location() {
    return line > 0 ? path + ":" + line : path;
  }

  public FixTask withId(String newId) {
    return new FixTask(
        newId, area, rule, variant, title, ref, level, certainty, path, line, target, evidence,
        note, why, advice, entries, key, status);
  }

  public FixTask withStatus(String s) {
    return new FixTask(
        id, area, rule, variant, title, ref, level, certainty, path, line, target, evidence, note,
        why, advice, entries, key, s);
  }

  /** 확인 수준이 "추정" 이면 고치기 전에 맞는지부터 본다. */
  public boolean inferred() {
    return certainty.startsWith("추정") || certainty.startsWith("Estimated");
  }

  private static final Pattern LOC = Pattern.compile("^(.*?):(\\d+)(?:[-~]\\d+)?$");

  /** {@code 경로:줄}·{@code 경로:줄-줄}·{@code 경로} → [경로, 줄]. */
  static Object[] splitLocation(String location) {
    if (location == null || location.isBlank()) {
      return new Object[] {"", 0};
    }
    Matcher m = LOC.matcher(location.trim());
    if (m.matches()) {
      return new Object[] {m.group(1), Integer.parseInt(m.group(2))};
    }
    return new Object[] {location.trim(), 0};
  }

  private static final Pattern LINE_NO = Pattern.compile(":\\d+(?:[-~]\\d+)?");

  /** 근거에서 줄 번호를 뺀다(줄이 밀려도 같은 ID). */
  static String stable(String s) {
    return LINE_NO.matcher(nz(s)).replaceAll(":#");
  }

  /** 짧은 해시(sha-256 앞 8자). */
  static String hash(String s) {
    try {
      byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(d, 0, 4);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  static String nz(String s) {
    return s == null ? "" : s;
  }
}
