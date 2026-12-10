package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.web.Passwords;
import io.github.drsmin.sysmri.web.UserFile;
import io.github.drsmin.sysmri.web.WebAuth;
import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * {@code sysmri users add|remove|list --users <파일>}(FR-76, D-090): 웹 로그인 계정 파일을 고친다. 비밀번호는 명령줄에 받지
 * 않는다(셸 이력·프로세스 목록에 남는다) — 터미널이면 화면에 안 보이게 두 번 묻고, 아니면 표준 입력 첫 줄을 쓴다. 해시는 PBKDF2-HMAC-SHA256.
 */
final class UsersCommand {

  /** 가장 짧은 비밀번호. */
  static final int MIN_PASSWORD = 8;

  private final InputStream in;
  private final PrintStream out;

  UsersCommand(InputStream in, PrintStream out) {
    this.in = in;
    this.out = out;
  }

  int run(Args a) throws IOException {
    String sub = a.positional.isEmpty() ? "" : a.positional.get(0);
    String f = a.get("users");
    if (f == null) {
      throw new CliException("--users <계정 파일> 이 필요하다");
    }
    Path file = Path.of(f);
    return switch (sub) {
      case "add" -> add(a, file);
      case "remove" -> remove(a, file);
      case "list" -> list(file);
      default ->
          throw new CliException(
              "users 는 add·remove·list 중 하나다: sysmri users add --users <파일> --id <아이디> --role editor");
    };
  }

  private int add(Args a, Path file) throws IOException {
    String id = a.get("id");
    if (!UserFile.validId(id)) {
      throw new CliException("--id 는 영문·숫자·._@- 64자까지: " + id);
    }
    WebAuth.Role role;
    try {
      role = WebAuth.Role.of(a.get("role", "viewer"));
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage(), e);
    }
    String hash = null;
    if (!a.flag("sso")) {
      char[] pw = password();
      try {
        hash = Passwords.hash(pw);
      } finally {
        Arrays.fill(pw, '\0');
      }
    }
    boolean added;
    try {
      added =
          UserFile.upsert(
              file, new UserFile.User(id, role, hash, UserFile.systems(a.get("systems"))));
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage(), e);
    }
    out.println(
        (added ? "더함: " : "바꿈: ")
            + id
            + " ("
            + role.key()
            + (hash == null ? ", SSO 전용 — 비밀번호 로그인 없음" : "")
            + (UserFile.systems(a.get("systems")) == null
                ? ""
                : ", 시스템 " + a.get("systems").strip())
            + ") → "
            + file
            + " — 띄운 서버는 다음 로그인 때 다시 읽는다");
    return 0;
  }

  private int remove(Args a, Path file) throws IOException {
    String id = a.get("id");
    if (id == null) {
      throw new CliException("--id <아이디> 가 필요하다");
    }
    if (!Files.exists(file) || !UserFile.remove(file, id)) {
      throw new CliException("없는 아이디: " + id + " (" + file + ")");
    }
    out.println("뺌: " + id + " — 이미 로그인한 세션은 유휴 만료나 서버를 다시 띄울 때 끝난다");
    return 0;
  }

  private int list(Path file) throws IOException {
    UserFile u;
    try {
      u = new UserFile(file);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage(), e);
    }
    for (String l : Files.readAllLines(file, StandardCharsets.UTF_8)) {
      String s = l.strip();
      if (s.isEmpty() || s.startsWith("#")) {
        continue;
      }
      List<String> p = List.of(s.split("\\s+"));
      out.println(
          p.get(0)
              + "\t"
              + p.get(1)
              + "\t"
              + ("-".equals(p.get(2)) ? "SSO 전용" : "비밀번호")
              + "\t"
              + (p.size() > 3 ? p.get(3) : "시스템 모두"));
    }
    out.println("(" + u.size() + "명)");
    return 0;
  }

  private char[] password() throws IOException {
    Console c = System.console();
    char[] pw;
    if (c != null && in == System.in) {
      pw = c.readPassword("비밀번호: ");
      char[] again = c.readPassword("한 번 더: ");
      if (pw == null || again == null || !Arrays.equals(pw, again)) {
        throw new CliException("두 비밀번호가 다르다");
      }
      Arrays.fill(again, '\0');
    } else {
      String line =
          new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).readLine();
      pw = line == null ? new char[0] : line.toCharArray();
    }
    if (pw.length < MIN_PASSWORD) {
      throw new CliException("비밀번호는 " + MIN_PASSWORD + "자 이상이다(표준 입력 첫 줄 또는 터미널에서 입력)");
    }
    return pw;
  }
}
