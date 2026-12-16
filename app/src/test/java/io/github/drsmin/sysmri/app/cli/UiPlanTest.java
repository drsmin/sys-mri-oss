package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 실행 화면(D-139): 화면 선택 → sysmri 명령들. 체크 하나가 옵션 하나, LLM 키는 그 단계 환경 변수로만. */
class UiPlanTest {

  @TempDir Path tmp;

  @Test
  void 선택을_명령으로_바꾸고_키는_기록에_남기지_않는다() throws Exception {
    Path src = Files.createDirectories(tmp.resolve("My App"));
    Files.createDirectories(src.resolve(".git"));
    Path crit = Files.writeString(tmp.resolve("bank.criteria"), "# x\n");
    UiWorkspace ws = new UiWorkspace(tmp.resolve("work"));
    Map<String, Object> req = new LinkedHashMap<>();
    req.put("src", src.toString());
    req.put("anonymize", true);
    req.put("criteria", crit.toString());
    req.put("formats", List.of("pdf"));
    req.put("sets", List.of("vulns", "fix-plan"));
    req.put("llm", "openai");
    req.put("llmModel", "qwen");
    req.put("llmBaseUrl", "http://llm.intra/v1");
    req.put("llmKey", "secret");
    String snap = UiPlan.snapshotId(LocalDateTime.of(2026, 12, 9, 9, 15, 30));
    UiPlan p = UiPlan.of(req, ws, snap, "r20261201-000000");

    assertThat(snap).isEqualTo("r20261209-091530");
    assertThat(p.id()).isEqualTo("My-App");
    assertThat(p.steps())
        .extracting(UiPlan.Step::key)
        .containsExactly("analyze", "contrib", "report-pdf", "vulns", "fix-plan", "llm");
    assertThat(p.context())
        .containsSequence("--criteria", crit.toString())
        .contains("--anonymize")
        .containsSequence("--prev-snapshot", "r20261201-000000");
    UiPlan.Step contrib = p.steps().get(1);
    assertThat(contrib.argv()).containsSequence("--git", src.toString()).contains("--anonymize");
    UiPlan.Step vulns = p.steps().get(3);
    assertThat(vulns.stdout()).hasFileName("vulns.txt");
    UiPlan.Step llm = p.steps().get(5);
    assertThat(llm.env())
        .containsEntry("OPENAI_BASE_URL", "http://llm.intra/v1")
        .containsEntry("OPENAI_API_KEY", "secret");
    assertThat(String.join(" ", llm.argv())).doesNotContain("secret");
    assertThat(p.choice()).doesNotContainKey("llmKey").containsEntry("system", "My-App");
    assertThat(p.steps().get(2).argv()).doesNotContain("--lang");
    // 화면 말이 영어면 결과서도 영어(D-148)
    req.put("lang", "en");
    assertThat(UiPlan.of(req, ws, snap, null).steps().get(2).argv())
        .containsSequence("--lang", "en");
    assertThat(UiPlan.commandLine(List.of("analyze", src.toString())))
        .isEqualTo("sysmri analyze \"" + src + "\"");
  }

  @Test
  void 틀린_선택은_까닭과_함께_거절한다() throws Exception {
    UiWorkspace ws = new UiWorkspace(tmp.resolve("work"));
    Path src = Files.createDirectories(tmp.resolve("app"));
    assertThatThrownBy(() -> UiPlan.of(Map.of(), ws, "r1", null)).hasMessageContaining("소스 폴더");
    assertThatThrownBy(
            () -> UiPlan.of(Map.of("src", src.toString(), "system", "한글"), ws, "r1", null))
        .hasMessageContaining("시스템 id");
    assertThatThrownBy(
            () -> UiPlan.of(Map.of("src", src.toString(), "ddl", "/no/such.sql"), ws, "r1", null))
        .hasMessageContaining("파일이 없다(ddl)");
    assertThatThrownBy(
            () -> UiPlan.of(Map.of("src", src.toString(), "sets", List.of("x")), ws, "r1", null))
        .hasMessageContaining("모르는 분석 세트");
    assertThatThrownBy(
            () -> UiPlan.of(Map.of("src", src.toString(), "llm", "openai"), ws, "r1", null))
        .hasMessageContaining("모델");
    assertThat(UiPlan.of(Map.of("src", src.toString(), "git", false), ws, "r1", null).steps())
        .extracting(UiPlan.Step::key)
        .containsExactly("analyze");
  }
}
