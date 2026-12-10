package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ApiMessagesTest {

  @Test
  void 원본_XML_묶음을_UTF8_properties_로_옮기고_생성기가_쓴_묶음은_지운다(@TempDir Path tmp) throws Exception {
    Path from = tmp.resolve("legacy");
    Path xml = from.resolve("messages/message.xml");
    Files.createDirectories(xml.getParent());
    Files.writeString(
        xml,
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE properties SYSTEM "http://java.sun.com/dtd/properties.dtd">
        <properties>
          <entry key="ECOM025">조회할 내용이 없습니다</entry>
          <entry key="VALID.001">{0} 은(는) 필수: a=b</entry>
        </properties>
        """,
        StandardCharsets.UTF_8);
    Path to = tmp.resolve("generated/src/main/resources");
    Path invented = to.resolve("messages/message_en.properties");
    Files.createDirectories(invented.getParent());
    Files.writeString(invented, "ECOM025=No data\n", StandardCharsets.UTF_8);

    assertThat(ApiMessages.copy(from, List.of(xml), to)).isEqualTo(1);

    assertThat(invented).doesNotExist();
    String text =
        Files.readString(to.resolve("messages/message.properties"), StandardCharsets.UTF_8);
    assertThat(text).contains("ECOM025=조회할 내용이 없습니다");
    Properties p = new Properties();
    p.load(new StringReader(text));
    assertThat(p.getProperty("VALID.001")).isEqualTo("{0} 은(는) 필수: a=b");
  }
}
