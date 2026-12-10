package io.github.drsmin.sysmri.core.fix;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 코드 에이전트 작업 지시서(D-125): 안정 ID·지난 판 대비·거르기·JSON 왕복·원문 조각 가림. */
class FixPlanTest {

  @TempDir Path tmp;

  private static FixTask sast(String loc, String evidence, String level) {
    return new FixDraft(FixArea.SAST, "sql.injection")
        .rule("SQL 인젝션", "CWE-89", "왜", "바인드로")
        .grade(level, "확정(문장)")
        .at(loc, "Dao.find")
        .evidence(evidence, "")
        .build();
  }

  private static FixTask quality(String loc, String evidence) {
    return new FixDraft(FixArea.QUALITY, "method.complex")
        .rule("복잡한 메서드", "", "왜", "쪼갠다")
        .grade("중간", "확정(문장)")
        .at(loc, "Svc.run")
        .evidence(evidence, "")
        .build();
  }

  private static FixPlan plan(FixTask... ts) {
    return FixPlan.of(List.of(ts), Map.of("시스템", "s", "src", "--src x"));
  }

  @Test
  void ID_는_줄_번호가_밀려도_같고_근거가_다르면_다르다() {
    FixTask a = sast("a/Dao.java:10", "q = \"x\" + id; a/Dao.java:10-20", "높음");
    FixTask b = sast("a/Dao.java:14", "q = \"x\" + id; a/Dao.java:14-24", "높음");
    FixTask c = sast("a/Dao.java:14", "q = \"y\" + id;", "높음");
    assertThat(a.id()).isEqualTo(b.id()).startsWith("sast-sql.injection-");
    assertThat(c.id()).isNotEqualTo(a.id());
    assertThat(a.key()).isEqualTo(c.key());
    assertThat(b.line()).isEqualTo(14);
    assertThat(b.path()).isEqualTo("a/Dao.java");
  }

  @Test
  void 같은_ID_둘이면_뒤에_번호를_붙이고_중요도_순으로_선다() {
    FixPlan p =
        plan(
            quality("b/Svc.java:3", "복잡도 20"),
            sast("a/Dao.java:10", "same", "높음"),
            sast("a/Dao.java:30", "same", "높음"));
    assertThat(p.tasks()).extracting(FixTask::level).containsExactly("높음", "높음", "중간");
    assertThat(p.tasks().get(1).id()).isEqualTo(p.tasks().get(0).id() + "-2");
  }

  @Test
  void 지난_판과_견주면_남음_근거바뀜_새로_해소를_가린다() {
    FixTask keep = sast("a/Dao.java:10", "keep", "높음");
    FixTask fixed = sast("a/Other.java:5", "gone", "높음");
    FixTask before = quality("b/Svc.java:3", "순환 복잡도 26");
    FixPlan prev = plan(keep, fixed, before);

    FixTask after = quality("b/Svc.java:3", "순환 복잡도 18");
    FixTask added = sast("a/New.java:1", "new", "중간");
    FixPlan cur = plan(sast("a/Dao.java:12", "keep", "높음"), after, added).compare("p.json", prev);

    assertThat(cur.hasPrevious()).isTrue();
    assertThat(cur.tasks())
        .extracting(t -> t.id() + "=" + t.status())
        .contains(keep.id() + "=open", after.id() + "=changed", added.id() + "=new");
    assertThat(cur.changedFrom()).containsEntry(after.id(), before.id());
    assertThat(cur.resolved()).extracting(FixTask::id).containsExactly(fixed.id());
    assertThat(cur.count("new")).isEqualTo(1);
  }

  @Test
  void 분야와_중요도로_거른다() {
    FixPlan p = plan(sast("a/Dao.java:1", "x", "높음"), quality("b/S.java:2", "y"));
    assertThat(p.filter(Set.of(FixArea.QUALITY), "").tasks()).hasSize(1);
    assertThat(p.filter(Set.of(), "높음").tasks())
        .extracting(t -> t.area())
        .containsExactly(FixArea.SAST);
    assertThat(p.filter(Set.of(), "높음").filter()).containsEntry("level", "높음");
    assertThatThrownBy(() -> p.filter(Set.of(), "최고")).hasMessageContaining("높음·중간·참고");
    assertThat(FixArea.parse("sast, quality"))
        .containsExactlyInAnyOrder(FixArea.SAST, FixArea.QUALITY);
    assertThatThrownBy(() -> FixArea.parse("nope")).hasMessageContaining("모르는 분야");
  }

  @Test
  void JSON_으로_쓰고_다시_읽으면_ID_와_자리_열쇠가_같다() {
    FixPlan p = plan(sast("a/Dao.java:10", "x", "높음"), quality("b/S.java:2", "y"));
    String json = FixJson.write(p, FixSource.none());
    assertThat(json)
        .contains("\"format\": \"sysmri-fix-plan/1\"", "\"verify\"", "\"code_security\"");
    FixPlan back = FixJson.parse(json);
    assertThat(back.tasks())
        .extracting(FixTask::id)
        .containsExactlyElementsOf(p.tasks().stream().map(FixTask::id).toList());
    assertThat(back.tasks())
        .extracting(FixTask::key)
        .containsExactlyElementsOf(p.tasks().stream().map(FixTask::key).toList());
    assertThat(plan(sast("a/Dao.java:11", "x", "높음")).compare("p", back).tasks().get(0).status())
        .isEqualTo("open");
    assertThatThrownBy(() -> FixJson.parse("{\"format\":\"sysmri-mri-digest/1\"}"))
        .hasMessageContaining("sysmri-fix-plan/1");
  }

  @Test
  void 원문_조각은_찾을_줄과_앞뒤를_싣고_비밀값은_가리거나_뺀다() throws IOException {
    Path f = tmp.resolve("a/Dao.java");
    Files.createDirectories(f.getParent());
    Files.writeString(
        f,
        "class Dao {\n  String password = \"s3cr3t\";\n  void find(String id) {\n"
            + "    String q = \"select\" + id;\n  }\n}\n",
        StandardCharsets.UTF_8);
    FixSource src = FixSource.of(tmp);
    FixTask t = sast("a/Dao.java:4", "q", "높음");
    assertThat(src.anchor(t)).isEqualTo("String q = \"select\" + id;");
    assertThat(String.join("\n", src.snippet(t)))
        .contains("> 4 |", "password = ***")
        .doesNotContain("s3cr3t");
    FixTask secret =
        new FixDraft(FixArea.SAST, "secret.hardcoded")
            .grade("높음", "확정(문장)")
            .at("a/Dao.java:2", "")
            .build();
    assertThat(src.snippet(secret)).isEmpty();
    assertThat(src.anchor(sast("../outside.java:1", "q", "높음"))).isEmpty();

    String md =
        FixMarkdown.write(
            plan(t, secret), src, 10, new FixMarkdown.Links("x.json", "p.r2.md", "--area sast"));
    assertThat(md)
        .startsWith("---\nformat: sysmri-fix-plan/1\n")
        .contains("## 0. 작업 규칙", "## 1. 작업 목록 (2건)", "- [ ] `" + t.id() + "`", "## 3. 다시 분석해 확인")
        .contains(
            "sysmri fix-plan --src x --area sast --prev x.json --out p.r2.md",
            "**찾을 줄**",
            "비밀값 소견이라 싣지 않는다")
        .contains("sysmri sast --src x --rule sql.injection --q Dao.java --json")
        .doesNotContain("s3cr3t");
    assertThat(FixMarkdown.write(plan(t, secret), src, 1, FixMarkdown.Links.none()))
        .contains("나머지 1건은 카드를 줄였다");
  }

  @Test
  void 판단_파일의_오탐_줄은_작업을_판단_끝남으로_내린다() {
    FixTask a = sast("a/Dao.java:10", "x", "높음");
    FixTask b = quality("b/S.java:2", "y");
    FixTask c = sast("c/Q.java:1", "z", "중간");
    var d =
        FixDecisions.parse(
            "# 보고\n- `"
                + a.id()
                + "`: 오탐 — 상수만 붙는다\n"
                + b.id()
                + ": 해소 — 쪼갬\n아무 말\n"
                + c.id()
                + ": 사람 확인 필요 - 결과가 바뀐다\n");
    assertThat(d).containsOnlyKeys(a.id(), c.id()).containsEntry(a.id(), "오탐 — 상수만 붙는다");
    FixPlan p = plan(a, b, c).withDecisions(d);
    assertThat(p.count("human")).isEqualTo(1);
    assertThat(p.open()).extracting(FixTask::id).containsExactly(b.id());
    assertThat(p.decision(p.tasks().get(0))).isEqualTo("오탐 — 상수만 붙는다");
    String md = FixMarkdown.write(p, FixSource.none(), 10, FixMarkdown.Links.none());
    assertThat(md)
        .contains("## 1. 작업 목록 (1건)", "### 판단 끝난 소견 (1건", "open: 1")
        .contains("### 사람 확인 대기 (1건", "사람 확인 필요 — 결과가 바뀐다");
    assertThat(FixJson.write(p, FixSource.none())).contains("\"decision\": \"오탐 — 상수만 붙는다\"");
  }
}
