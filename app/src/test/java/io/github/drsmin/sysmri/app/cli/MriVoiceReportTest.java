package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 결과서 말투(D-110): 분석 언어에 맞는 문구 — Python 시스템 결과서엔 Java·JSP·MCI 말이 없고, Java 결과서는 그대로. */
class MriVoiceReportTest {

  @TempDir Path dir;

  @Test
  void Python_시스템_결과서는_Python_말투이고_Java_패턴_행이_없다() throws Exception {
    Path src = dir.resolve("app");
    Files.createDirectories(src.resolve("shop"));
    Files.writeString(src.resolve("shop/__init__.py"), "");
    Files.writeString(src.resolve("requirements.txt"), "Flask==1.1.4\n");
    Files.writeString(
        src.resolve("shop/views.py"),
        """
        from flask import Blueprint
        bp = Blueprint("shop", __name__, url_prefix="/items")

        @bp.route("/<int:id>")
        def show(id):
            return db.execute("SELECT id, name FROM item WHERE id = ?", (id,)).fetchone()
        """);
    String r = report(src);
    assertThat(r).contains("Python 소스(.py)").contains("| 진입점 |").contains("웹 핸들러").contains("PY01");
    for (String java :
        new String[] {"JSP", "MCI", "거래코드", "채널", "DAO", "Spring", "매퍼", "pom.xml", "P01 "}) {
      assertThat(r).as(java).doesNotContain(java);
    }
  }

  @Test
  void JS_시스템_결과서는_React_Next_말투이고_다른_언어_말이_없다() throws Exception {
    Path src = dir.resolve("web");
    Files.createDirectories(src.resolve("app/items"));
    Files.createDirectories(src.resolve("app/lib"));
    Files.writeString(
        src.resolve("package.json"),
        "{\"dependencies\":{\"next\":\"14.2.3\",\"react\":\"18.3.1\",\"postgres\":\"3.4.4\"}}");
    Files.writeString(
        src.resolve("app/lib/data.ts"),
        """
        import postgres from 'postgres';
        const sql = postgres(process.env.POSTGRES_URL!);
        export async function fetchItems() {
          return sql`SELECT id, name FROM items ORDER BY name`;
        }
        """);
    Files.writeString(
        src.resolve("app/items/page.tsx"),
        """
        import { fetchItems } from '../lib/data';
        export default async function Page() {
          const items = await fetchItems();
          return <ul>{items.map((i) => <li key={i.id}>{i.name}</li>)}</ul>;
        }
        """);
    String r = report(src);
    assertThat(r).contains("JavaScript·TypeScript").contains("JS03").contains("Next.js");
    for (String other :
        new String[] {"JSP", "MCI", "거래코드", "DAO", "매퍼", "pom.xml", "Python", "PY0", "P01 "}) {
      assertThat(r).as(other).doesNotContain(other);
    }
  }

  @Test
  void Java_시스템_결과서는_Java_말투를_지킨다() throws Exception {
    String r = report(Path.of("../benchmark"));
    assertThat(r)
        .contains("Java·JSP·화면 XML·SQL 매퍼")
        .contains("| 화면·진입점 |")
        .contains("JSP 화면 → 채널 컨트롤러 → 거래코드")
        .contains("| MCI |")
        .contains("예: Java 21·Spring Boot 3·MyBatis")
        .doesNotContain("PY0") // PY03(배치 → SQL) 50% 가 붙던 문제(D-112)
        .doesNotContain("JS0");
  }

  private String report(Path src) throws Exception {
    Path md = dir.resolve(src.getFileName() + ".html");
    CliHarness h = CliHarness.withInput("");
    assertThat(
            h.run(
                "mri-report",
                "--src",
                src.toString(),
                "--detail",
                "full",
                "--out",
                md.toString(),
                "--no-digest"))
        .isEqualTo(0);
    String html = Files.readString(md, StandardCharsets.UTF_8);
    return html.replaceAll("(?s)<style.*?</style>", "")
        .replaceAll("<t[dh][^>]*>", "| ")
        .replaceAll("</t[dh]>", " |")
        .replaceAll("<[^>]+>", "")
        .replace("&gt;", ">")
        .replace("&lt;", "<")
        .replace("&amp;", "&");
  }
}
