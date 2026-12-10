package io.github.drsmin.sysmri.lang.python;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.privacy.PiiScan;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 파이썬 개인정보 흐름 사실(D-120): 경로 변수·GET 매개변수, 외부 HTTP·CSV, 암호화 호출. */
class PyPrivacyTest {

  @Test
  void routesRequestsAndFiles() {
    List<CodeNode> ns =
        PyPrivacy.scan(
            new SourceFile(
                "app/api.py",
                """
                @router.get("/customers/{rrn}")
                def find(rrn: str):
                    phone = request.args.get("phone_no")
                    enc = cipher.encrypt(rrn)
                    requests.post(PARTNER_URL, json={"cust_name": name, "acct_no": acct})
                    df.to_csv("out.csv")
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
            "url/path/rrn@1",
            "url/get/phone@3",
            "crypto//@4",
            "external/http/name@5",
            "external/file/name@6");
    assertThat(PyPrivacy.with(null, new SourceFile("a.py", "x = 1"))).isNull();
  }
}
