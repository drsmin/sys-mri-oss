package io.github.drsmin.sysmri.core.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SourceTextTest {

  @Test
  void 바이너리는_바이트를_되찾을_수_있게_ISO_8859_1_로_읽는다() {
    byte[] zip = {0x50, 0x4b, 0x03, 0x04, 0x14, 0x00, (byte) 0xff, (byte) 0xc8, 0x00};
    String s = SourceText.decode(zip);
    assertThat(SourceText.isBinary(zip)).isTrue();
    assertThat(s.getBytes(StandardCharsets.ISO_8859_1)).isEqualTo(zip);
  }

  @Test
  void 텍스트는_그대로_UTF_8_이다() {
    byte[] text = "계좌 jdbc.url=jdbc:oracle:thin:".getBytes(StandardCharsets.UTF_8);
    assertThat(SourceText.isBinary(text)).isFalse();
    assertThat(SourceText.decode(text)).isEqualTo("계좌 jdbc.url=jdbc:oracle:thin:");
  }
}
