package io.github.drsmin.sysmri.lang.js;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import io.github.drsmin.sysmri.core.security.SastRule;
import io.github.drsmin.sysmri.core.security.SastScan;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.List;
import org.junit.jupiter.api.Test;

/** JS·TS 코드 보안 점검 규칙 표(D-119). */
class JsSastTest {

  private static List<SastScan.Hit> scan(String src) {
    return SastScan.scan(JsSast.SPEC, src);
  }

  @Test
  void expressSqlTemplateAndDestructuredInput() {
    List<SastScan.Hit> hits =
        scan(
            """
            app.get('/acct', async (req, res) => {
              const { id } = req.query;
              const rows = await db.query(`SELECT * FROM acct WHERE id = '${id}'`);
              const ok = await db.query('SELECT * FROM acct WHERE id = $1', [id]);
              res.send(req.query.msg);
            });
            """);
    assertThat(hits)
        .extracting(SastScan.Hit::rule, SastScan.Hit::line, SastScan.Hit::certainty)
        .containsExactly(
            tuple(SastRule.SQL_INJECTION, 3, Certainty.INFERRED),
            tuple(SastRule.XSS, 5, Certainty.STATEMENT));
    assertThat(hits.get(0).variant()).isEqualTo("input");
  }

  @Test
  void domSinksRespectSanitizersAndLiterals() {
    List<SastScan.Hit> hits =
        scan(
            """
            export function A({ html }) {
              return <div dangerouslySetInnerHTML={{ __html: html }} />;
            }
            export function B({ html }) {
              return <div dangerouslySetInnerHTML={{ __html: DOMPurify.sanitize(html) }} />;
            }
            export function C() {
              return <div dangerouslySetInnerHTML={{ __html: "<b>x</b>" }} />;
            }
            el.innerHTML = location.hash;
            const token = Math.random().toString(36);
            const agent = new https.Agent({ rejectUnauthorized: false });
            """);
    assertThat(hits)
        .extracting(SastScan.Hit::rule, SastScan.Hit::line, SastScan.Hit::variant)
        .containsExactly(
            tuple(SastRule.XSS, 2, "dom"),
            tuple(SastRule.XSS, 10, "input"),
            tuple(SastRule.RANDOM_WEAK, 11, null),
            tuple(SastRule.TLS_INSECURE, 12, null));
  }

  @Test
  void vendorLibrariesAreSkipped() {
    assertThat(JsSast.scan(new SourceFile("webapp/js/jquery-3.6.0.js", "eval(x)"))).isNull();
    assertThat(JsSast.scan(new SourceFile("webapp/js/app.js", "eval(x)"))).hasSize(1);
  }
}
