package io.github.drsmin.sysmri.agent;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/**
 * 채널 → 백엔드 경계(D-029). 새 서비스는 이 경계 뒤에 선다(교살자) — 채널·MCI 허브는 그대로 두고 경계가 가리키는 곳만 바꾼다. 경계 종류는 규칙의 연결 단계
 * 이름이 아니라 그래프 엣지 속성으로 가른다(규칙 묶음이 이름을 바꿔도 된다).
 *
 * @param kind 경계 종류
 * @param code 거래코드 또는 MCI 인터페이스 ID
 * @param telegram MCI TCP 면 요청 개별부 레이아웃, 아니면 null
 * @param response MCI TCP 응답 개별부 레이아웃(MCI 표 {@code rspLayout}, 채널이 응답을 읽는 모양). 없으면 null
 * @param channelModule 경계 호출이 있는 채널 모듈 폴더(HTTP 채널 클래스패스 판정용, D-031). 모르면 null
 */
public record Boundary(
    Kind kind, String code, Telegram telegram, Telegram response, Path channelModule) {

  /** 경계 종류. */
  public enum Kind {
    /** 거래코드 게이트웨이({@code tx.code}) — 요청 매개변수 Map → errCode·errMsg·data. */
    TX,
    /** MCI HTTP 허브({@code mci.protocol=http}) — 요청 매개변수 Map → rspCode·body. */
    MCI_HTTP,
    /** MCI TCP 고정길이 전문({@code mci.protocol=tcp}) — 레이아웃으로 자른 개별부 Map → 응답코드 + 개별부 문자열. */
    MCI_TCP
  }

  public Boundary {
    code = code == null ? "" : code;
    if (kind == Kind.MCI_TCP && telegram == null) {
      throw new IllegalArgumentException("MCI TCP 경계에는 전문 레이아웃이 있어야 한다");
    }
  }

  /** 응답 레이아웃·채널 모듈을 모르는 경계. */
  public Boundary(Kind kind, String code, Telegram telegram) {
    this(kind, code, telegram, null, null);
  }

  /** 엣지 속성에서 경계 종류. 모르는 경계면 null. */
  static Kind kindOf(Map<String, String> edge) {
    if (edge.get("tx.code") != null) {
      return Kind.TX;
    }
    if (edge.get("mci.id") == null) {
      return null;
    }
    return switch (edge.getOrDefault("mci.protocol", "").toLowerCase(Locale.ROOT)) {
      case "http" -> Kind.MCI_HTTP;
      case "tcp" -> Kind.MCI_TCP;
      default -> null;
    };
  }

  /** MCI 경유인가. */
  public boolean mci() {
    return kind != Kind.TX;
  }

  /** 사람이 읽는 이름(브리프·보고서). */
  public String label() {
    return switch (kind) {
      case TX -> "거래코드 `" + code + "`";
      case MCI_HTTP -> "MCI HTTP 인터페이스 `" + code + "`";
      case MCI_TCP ->
          "MCI TCP 인터페이스 `"
              + code
              + "` (전문 "
              + telegram.id()
              + (response == null ? "" : ", 응답 " + response.id())
              + ")";
    };
  }
}
