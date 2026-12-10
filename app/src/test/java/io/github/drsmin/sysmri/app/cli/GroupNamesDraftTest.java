package io.github.drsmin.sysmri.app.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.mri.MriGroupNames;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 업무명 대응표 초안(D-101, AC-50): 후보·근거·초안 표시, 그리고 결과서에 그대로 바꿔 끼우기. */
class GroupNamesDraftTest {

  @TempDir Path dir;

  @Test
  void 근거_조각을_읽는다() {
    assertThat(GroupNamesDraftCommand.expr("\"[\" + API_DIV.인증 + \"] 인증 API\""))
        .isEqualTo("[인증] 인증 API");
    assertThat(GroupNamesDraftCommand.tagName("[인증] 인증 API")).isEqualTo("인증");
    Map<String, String> d = new LinkedHashMap<>();
    GroupNamesDraftCommand.parseDict("acct = 계좌\n수신,dep\n\"이체\",\"trsf\"\n# 주석\n", d);
    assertThat(d)
        .containsEntry("acct", "계좌")
        .containsEntry("dep", "수신")
        .containsEntry("trsf", "이체");
    d.put("mng", "관리");
    assertThat(GroupNamesDraftCommand.expand("AcctMng", d)).isEqualTo("계좌 관리");
    assertThat(GroupNamesDraftCommand.expand("AcctXyz", d)).isNull();
    assertThat(
            GroupNamesDraftCommand.classDoc(
                "package a;\n/**\n * 계좌 이체 컨트롤러. 자세히는\n * @author x\n */\n@Controller\npublic class A {}"))
        .isEqualTo("계좌 이체 컨트롤러");
  }

  @Test
  void 초안을_만들고_사람이_고친_표로_결과서_묶음_이름을_바꾼다() throws Exception {
    CliHarness h = CliHarness.withInput("");
    Path draft = dir.resolve("bench.groups");
    assertThat(h.run("group-names-draft", "--src", "../benchmark", "--out", draft.toString()))
        .isEqualTo(0);
    String text = Files.readString(draft, StandardCharsets.UTF_8);
    assertThat(text)
        .contains("format = sysmri-group-names/1")
        .contains("status = 초안")
        .contains("# 후보 근거:");
    MriGroupNames parsed = MriGroupNames.load(java.util.List.of(draft));
    assertThat(parsed.draft()).isTrue();
    assertThat(parsed.names()).isNotEmpty();

    // 사람이 확인: status 줄을 지우고 첫 묶음 이름을 고친다
    String first = parsed.names().keySet().iterator().next();
    String confirmed =
        text.replace("status = 초안\n", "")
            .replaceFirst(
                "(?m)^" + java.util.regex.Pattern.quote(first) + " = .*$",
                java.util.regex.Matcher.quoteReplacement(first + " = 확인한업무명"));
    Path ok = dir.resolve("ok.groups");
    Files.writeString(ok, confirmed, StandardCharsets.UTF_8);
    Path md = dir.resolve("r.md");
    CliHarness r = CliHarness.withInput("");
    assertThat(
            r.run(
                "mri-report",
                "--src",
                "../benchmark",
                "--detail",
                "standard",
                "--out",
                md.toString(),
                "--no-digest",
                "--group-names",
                ok.toString()))
        .isEqualTo(0);
    String report = Files.readString(md, StandardCharsets.UTF_8);
    assertThat(report).contains("| 확인한업무명 |").contains("업무명 대응").doesNotContain("확인 전 초안");

    // 초안 그대로면 결과서에 밝히고 경고
    CliHarness d = CliHarness.withInput("");
    Path md2 = dir.resolve("d.html");
    assertThat(
            d.run(
                "mri-report",
                "--src",
                "../benchmark",
                "--detail",
                "standard",
                "--out",
                md2.toString(),
                "--no-digest",
                "--group-names",
                draft.toString()))
        .isEqualTo(0);
    assertThat(d.err()).contains("초안");
    assertThat(Files.readString(md2, StandardCharsets.UTF_8)).contains("확인 전 초안");

    // 잘못된 대응표는 파일:줄
    Path bad = dir.resolve("bad.groups");
    Files.writeString(bad, "format = sysmri-group-names/1\nx =\n", StandardCharsets.UTF_8);
    CliHarness e = CliHarness.withInput("");
    assertThat(
            e.run(
                "mri-report",
                "--src",
                "../benchmark",
                "--out",
                dir.resolve("e.md").toString(),
                "--group-names",
                bad.toString()))
        .isEqualTo(2);
    assertThat(e.err()).contains("bad.groups:2");
  }
}
