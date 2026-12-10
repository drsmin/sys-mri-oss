package io.github.drsmin.sysmri.lang.js;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.privacy.PiiScan;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.List;
import org.junit.jupiter.api.Test;

/** JS 개인정보 흐름 사실(D-120): JSX 출력, 마스킹 출력은 뺌, Express req.query·경로 변수, 바깥 주소 전송, 브라우저 저장소. */
class JsPrivacyTest {

  @Test
  void jsxRoutesExternalAndStorage() {
    List<CodeNode> ns =
        JsPrivacy.with(
            List.of(),
            new SourceFile(
                "src/Customer.jsx",
                """
                export function Customer({ c }) {
                  return (<div><span>{c.juminNo}</span><b>{maskName(c.custNm)}</b></div>);
                }
                app.get('/api/cust/:acctNo', (req, res) => { const t = req.query.phoneNo; });
                fetch(`https://partner.example.com/v1?x=1`, { body: JSON.stringify({ cardNo }) });
                localStorage.setItem('email', user.email);
                """));
    assertThat(ns)
        .extracting(
            n ->
                n.attributes().get(PiiScan.FACT)
                    + "/"
                    + n.attributes().getOrDefault(PiiScan.VARIANT, "")
                    + "/"
                    + n.attributes().getOrDefault(PiiScan.KIND, "")
                    + "@"
                    + n.location().substring(n.location().lastIndexOf(':') + 1))
        .containsExactly(
            "mask//@2",
            "screen/jsx/rrn@2",
            "url/get/phone@4",
            "url/path/account@4",
            "external/http/card@5",
            "external/storage/email@6");
  }
}
