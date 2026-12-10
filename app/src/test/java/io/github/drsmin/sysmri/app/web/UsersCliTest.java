package io.github.drsmin.sysmri.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.app.cli.CliHarness;
import io.github.drsmin.sysmri.web.Passwords;
import io.github.drsmin.sysmri.web.UserFile;
import io.github.drsmin.sysmri.web.WebAuth;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code sysmri users}(FR-76, D-090): 계정 파일 만들기·바꾸기·빼기, 비밀번호는 표준 입력으로만, 로그인 옵션 검사. */
class UsersCliTest {

  @TempDir Path dir;

  @Test
  void 계정을_더하고_바꾸고_뺀다() throws Exception {
    Path f = dir.resolve("users.txt");
    CliHarness add = CliHarness.withInput("가상비밀번호-0001\n");
    assertThat(add.run("users", "add", "--users", f.toString(), "--id", "kim", "--role", "editor"))
        .as(add.err())
        .isZero();
    assertThat(add.out()).contains("더함: kim (editor)");
    assertThat(Files.readString(f)).startsWith("# format = " + UserFile.FORMAT);
    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(f)))
        .isEqualTo("rw-------");
    UserFile.User kim = new UserFile(f).find("kim");
    assertThat(kim.role()).isEqualTo(WebAuth.Role.EDITOR);
    assertThat(Passwords.verify("가상비밀번호-0001".toCharArray(), kim.hash())).isTrue();
    assertThat(Passwords.verify("가상비밀번호-0002".toCharArray(), kim.hash())).isFalse();
    assertThat(kim.hash()).startsWith("pbkdf2-sha256$600000$");

    assertThat(
            CliHarness.withInput("")
                .run("users", "add", "--users", f.toString(), "--id", "sso1", "--sso"))
        .isZero();
    CliHarness again = CliHarness.withInput("가상비밀번호-0003\n");
    assertThat(again.run("users", "add", "--users", f.toString(), "--id", "kim")).isZero();
    assertThat(again.out()).contains("바꿈: kim (viewer)");

    CliHarness list = CliHarness.withInput("");
    assertThat(list.run("users", "list", "--users", f.toString())).isZero();
    assertThat(list.out())
        .contains("kim\tviewer\t비밀번호")
        .contains("sso1\tviewer\tSSO 전용")
        .contains("(2명)");
    assertThat(list.out()).doesNotContain("pbkdf2");

    assertThat(
            CliHarness.withInput("").run("users", "remove", "--users", f.toString(), "--id", "kim"))
        .isZero();
    assertThat(new UserFile(f).find("kim")).isNull();
  }

  @Test
  void 틀린_입력은_거절한다() throws Exception {
    Path f = dir.resolve("users.txt");
    CliHarness shortPw = CliHarness.withInput("짧음\n");
    assertThat(shortPw.run("users", "add", "--users", f.toString(), "--id", "kim")).isEqualTo(2);
    assertThat(shortPw.err()).contains("8자 이상");
    CliHarness badRole = CliHarness.withInput("가상비밀번호-0001\n");
    assertThat(
            badRole.run("users", "add", "--users", f.toString(), "--id", "kim", "--role", "admin"))
        .isEqualTo(2);
    assertThat(badRole.err()).contains("viewer·editor");
    assertThat(Files.exists(f)).isFalse();

    Files.writeString(f, "# format = sysmri-users/1\nkim editor 평문비밀번호\n");
    CliHarness plain = CliHarness.withInput("");
    assertThat(plain.run("users", "list", "--users", f.toString())).isEqualTo(2);
    assertThat(plain.err()).contains("users.txt:2").contains("pbkdf2-sha256");

    CliHarness half = CliHarness.withInput("");
    assertThat(half.run("serve", "--web", "--db", "x.db", "--auth-proxy-header", "X-Remote-User"))
        .isEqualTo(2);
    assertThat(half.err()).contains("--auth-proxy-from");
    CliHarness idle = CliHarness.withInput("");
    assertThat(idle.run("serve", "--web", "--db", "x.db", "--session-idle", "10")).isEqualTo(2);
    assertThat(idle.err()).contains("--users");
  }
}
