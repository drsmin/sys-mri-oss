package io.github.drsmin.sysmri.lang.python;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import io.github.drsmin.sysmri.core.security.SastRule;
import io.github.drsmin.sysmri.core.security.SastScan;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 파이썬 코드 보안 점검 규칙 표(D-119). */
class PySastTest {

  private static List<SastScan.Hit> scan(String src) {
    return SastScan.scan(PySast.SPEC, src);
  }

  @Test
  void sqlFStringWithRequestIsStatementAndParamBindingIsClean() {
    List<SastScan.Hit> hits =
        scan(
            """
            from flask import request
            def find(cur):
                cur.execute(f"SELECT * FROM acct WHERE id = '{request.args['id']}'")
                cur.execute("SELECT * FROM acct WHERE id = %s", (request.args["id"],))
                name = request.form.get("name")
                q = "SELECT * FROM cust WHERE name = '%s'" % name
                cur.execute(q)
            """);
    assertThat(hits)
        .extracting(SastScan.Hit::rule, SastScan.Hit::line, SastScan.Hit::certainty)
        .containsExactly(
            tuple(SastRule.SQL_INJECTION, 3, Certainty.STATEMENT),
            tuple(SastRule.SQL_INJECTION, 7, Certainty.INFERRED));
    assertThat(hits.get(1).note()).contains("조합한 SQL 변수 q").contains("입력 변수 name");
  }

  @Test
  void dictPercentFormatAcrossLinesIsDynamicSql() {
    List<SastScan.Hit> hits =
        scan(
            """
            async def create(conn, name):
                q = ("INSERT INTO students (name) "
                     "VALUES ('%(name)s')" % {'name': name})
                await cur.execute(q)
                p = ("INSERT INTO marks VALUES (%(id)s)")
                await cur.execute(p, {'id': name})
            """);
    assertThat(hits)
        .extracting(SastScan.Hit::rule, SastScan.Hit::line)
        .containsExactly(tuple(SastRule.SQL_INJECTION, 4));
  }

  @Test
  void commandsDeserializationTlsCryptoSecretsDebug() {
    List<SastScan.Hit> hits =
        scan(
            """
            import os, subprocess, pickle, yaml, hashlib, requests
            # os.system(cmd)
            def run(cmd, data, url):
                os.system(cmd)
                subprocess.run(["ls", "-al"])
                subprocess.run(cmd, shell=True)
                obj = pickle.loads(data)
                cfg = yaml.load(data, Loader=yaml.SafeLoader)
                requests.get(url, verify=False)
                h = hashlib.md5(data).hexdigest()
                ok = hashlib.md5(data, usedforsecurity=False)
            OPENAI_API_KEY = "sk-proj-abcdefghijklmnopqrstuvwxyz0123"
            DB_PASSWORD = "bank_pw_1234"
            app.run(host="0.0.0.0", debug=True)
            """);
    assertThat(hits)
        .extracting(SastScan.Hit::rule, SastScan.Hit::line)
        .containsExactly(
            tuple(SastRule.CMD_INJECTION, 4),
            tuple(SastRule.CMD_INJECTION, 6),
            tuple(SastRule.DESERIALIZE, 7),
            tuple(SastRule.TLS_INSECURE, 9),
            tuple(SastRule.CRYPTO_WEAK, 10),
            tuple(SastRule.SECRET, 12),
            tuple(SastRule.SECRET, 13),
            tuple(SastRule.DEBUG_ON, 14));
    assertThat(hits.get(5).variant()).isEqualTo("key");
    assertThat(hits.get(5).evidence()).doesNotContain("abcdefghij");
    assertThat(hits.get(6).variant()).isEqualTo("name");
  }

  @Test
  void commandLineArgumentsAreNotRemoteInput() { // D-126: 운영자가 셸에서 주는 인자는 경로 조작 입력이 아니다
    List<SastScan.Hit> hits =
        scan(
            """
            import sys
            from pathlib import Path
            from flask import request
            def main():
                out = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
                src, dst = Path(sys.argv[1]), Path(sys.argv[2])
            def download():
                return open(request.args["name"]).read()
            """);
    assertThat(hits)
        .extracting(SastScan.Hit::rule, SastScan.Hit::line)
        .containsExactly(tuple(SastRule.PATH_TRAVERSAL, 8));
  }
}
