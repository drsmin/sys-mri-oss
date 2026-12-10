package io.github.drsmin.sysmri.core.vuln;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * 예외 목록 파일 한 개의 텍스트 고치기(D-078). 파일이 원본이라 고친 줄 말고는 바이트까지 그대로 둔다: 줄 순서·주석·빈 줄·줄 끝(CRLF/LF)·마지막 줄바꿈
 * 유무. 고친 뒤 전체를 {@link VulnExceptions#parse} 로 다시 읽어 손으로 쓴 파일과 같은 규칙·파일:줄 오류를 낸다. 동시 수정은 고치기 전 본 내용의
 * {@link #version} 으로 가린다.
 */
public final class VulnExceptionEdit {

  /** 줄 하나가 가질 수 있는 가장 긴 칸(실수로 붙여 넣은 문서를 막는다). */
  static final int MAX_FIELD = 500;

  /**
   * 사람이 고른 다섯 칸(모두 필수).
   *
   * @param id 공지 번호(CVE·GHSA)
   * @param target 대상({@code *}·좌표·좌표@버전, 뒤에 {@code [모듈,…]} 이면 그 모듈만)
   * @param expires 만료일 {@code yyyy-MM-dd}
   * @param approver 승인자
   * @param reason 사유
   */
  public record Fields(String id, String target, String expires, String approver, String reason) {

    /** 파일에 쓸 한 줄(줄 끝 없음). */
    public String line() {
      return String.join(
          "\t", id.strip(), target.strip(), expires.strip(), approver.strip(), reason.strip());
    }
  }

  private VulnExceptionEdit() {}

  /** 내용의 판(SHA-256 앞 16자리). 화면이 본 판과 지금 파일 판이 다르면 그사이 누가 고친 것이다. */
  public static String version(String text) {
    try {
      byte[] h = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(h).substring(0, 16);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * 화면에서 받은 칸을 검사한다. 파일 규칙(다섯 칸·날짜·대상 모양)에 더해, 쓰기로 새로 넣는 줄은 만료일이 기준일 이후여야 하고 칸에 탭·줄바꿈이 없어야 한다.
   *
   * @throws IllegalArgumentException 무엇이 왜 틀렸는지
   */
  public static void check(Fields f, LocalDate today) {
    req("공지", f.id());
    req("대상", f.target());
    req("만료일", f.expires());
    req("승인자", f.approver());
    req("사유", f.reason());
    if (!f.id().strip().matches("[A-Za-z][A-Za-z0-9]*-[A-Za-z0-9-]+")) {
      throw new IllegalArgumentException("공지는 CVE-2021-44228·GHSA-… 모양이어야 한다: " + f.id().strip());
    }
    String t = f.target().strip();
    VulnExceptions.checkTarget(t);
    if (t.contains(" ")) {
      throw new IllegalArgumentException("대상에 빈칸이 있으면 안 된다: " + t);
    }
    LocalDate d;
    try {
      d = LocalDate.parse(f.expires().strip());
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException("만료일은 yyyy-MM-dd: " + f.expires().strip(), e);
    }
    if (d.isBefore(today)) {
      throw new IllegalArgumentException(
          "만료일 " + d + " 이 기준일 " + today + " 보다 앞이다 — 이미 만료된 예외는 넣지 않는다");
    }
  }

  private static void req(String name, String v) {
    if (v == null || v.isBlank()) {
      throw new IllegalArgumentException(name + "은(는) 꼭 적는다(감사 때 누가 왜 언제까지 받아들였는지가 남아야 한다)");
    }
    if (v.indexOf('\t') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) {
      throw new IllegalArgumentException(name + "에 탭·줄바꿈을 넣을 수 없다(칸 구분이 깨진다)");
    }
    if (v.length() > MAX_FIELD) {
      throw new IllegalArgumentException(name + "이(가) 너무 길다(" + MAX_FIELD + "자 이하)");
    }
  }

  /** 맨 끝에 한 줄 더한다. 마지막 줄에 줄바꿈이 없었으면 먼저 붙인다. */
  public static String add(String text, Fields f) {
    String nl = newline(text);
    StringBuilder b = new StringBuilder(text);
    if (!text.isEmpty() && !text.endsWith("\n")) {
      b.append(nl);
    }
    return b.append(f.line()).append(nl).toString();
  }

  /** {@code line}(1부터) 번째 예외 줄을 바꾼다. */
  public static String replace(String text, int line, Fields f) {
    List<String> parts = split(text);
    dataLine(parts, line);
    parts.set((line - 1) * 2, f.line());
    return String.join("", parts);
  }

  /** {@code line}(1부터) 번째 예외 줄을 줄 끝째 지운다. */
  public static String delete(String text, int line) {
    List<String> parts = split(text);
    dataLine(parts, line);
    parts.remove((line - 1) * 2 + 1);
    parts.remove((line - 1) * 2);
    return String.join("", parts);
  }

  /** {@code line} 번째 줄 원문(줄 끝 없음). 없으면 예외. */
  public static String lineAt(String text, int line) {
    List<String> parts = split(text);
    if (line < 1 || (line - 1) * 2 >= parts.size()) {
      throw new IllegalArgumentException(line + "번째 줄이 없다");
    }
    return parts.get((line - 1) * 2);
  }

  private static void dataLine(List<String> parts, int line) {
    if (line < 1 || (line - 1) * 2 >= parts.size()) {
      throw new IllegalArgumentException(line + "번째 줄이 없다");
    }
    String t = parts.get((line - 1) * 2).strip();
    if (t.isEmpty() || t.startsWith("#")) {
      throw new IllegalArgumentException(line + "번째 줄은 예외 줄이 아니다(주석·빈 줄)");
    }
  }

  /** [줄, 줄 끝, 줄, 줄 끝, …] — 줄 끝은 "\r\n"·"\n"·""(마지막). 이어 붙이면 원문 그대로. */
  private static List<String> split(String text) {
    List<String> out = new ArrayList<>();
    int i = 0;
    while (i < text.length()) {
      int n = text.indexOf('\n', i);
      if (n < 0) {
        out.add(text.substring(i));
        out.add("");
        return out;
      }
      int end = n > i && text.charAt(n - 1) == '\r' ? n - 1 : n;
      out.add(text.substring(i, end));
      out.add(text.substring(end, n + 1));
      i = n + 1;
    }
    return out;
  }

  private static String newline(String text) {
    return text.contains("\r\n") ? "\r\n" : "\n";
  }
}
