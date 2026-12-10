package io.github.drsmin.sysmri.core.analysis;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 레거시 소스 인코딩 판정(NFR-16). UTF-8 로 깨끗이 읽히면 UTF-8, 아니면 MS949(국내 레거시 기본), 그것도 없으면 ISO-8859-1. 앞 {@value
 * #BINARY_PROBE} 바이트에 NUL 이 있으면 바이너리(jar 등)로 보고 ISO-8859-1 로 읽는다 — 글자 하나가 바이트 하나라서 플러그인이 {@code
 * content.getBytes(ISO_8859_1)} 로 원래 바이트를 되찾는다(D-022).
 */
public final class SourceText {

  private SourceText() {}

  /** 바이트 → 문자열. 분석과 원문 조회(MCP get_source)가 같은 판정을 쓴다. */
  public static String decode(byte[] bytes) {
    if (isBinary(bytes)) {
      return new String(bytes, StandardCharsets.ISO_8859_1);
    }
    String utf8 = strict(bytes, StandardCharsets.UTF_8);
    if (utf8 != null) {
      return utf8.startsWith("﻿") ? utf8.substring(1) : utf8;
    }
    Charset legacy =
        Charset.isSupported("x-windows-949")
            ? Charset.forName("x-windows-949")
            : StandardCharsets.ISO_8859_1;
    return new String(bytes, legacy);
  }

  /** 바이너리 판정에 보는 앞부분 길이. */
  public static final int BINARY_PROBE = 8000;

  /** 앞부분에 NUL 바이트가 있나(텍스트 파일에는 없다). */
  public static boolean isBinary(byte[] bytes) {
    int n = Math.min(bytes.length, BINARY_PROBE);
    for (int i = 0; i < n; i++) {
      if (bytes[i] == 0) {
        return true;
      }
    }
    return false;
  }

  private static String strict(byte[] bytes, Charset charset) {
    try {
      return charset
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(bytes))
          .toString();
    } catch (CharacterCodingException e) {
      return null;
    }
  }
}
