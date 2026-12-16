package io.github.drsmin.sysmri.app.cli;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 오류 뒤에 보일 사용법(그 명령 부분만). */
final class CliUsage {

  private CliUsage() {}

  /** 명령줄 첫 낱말(명령)의 사용법. 비었으면 전체. */
  static String forArgs(String[] argv) {
    return forArgs(argv, false);
  }

  /** 영어 판이면 영어 사용법에서 자른다(D-149). */
  static String forArgs(String[] argv, boolean en) {
    return of(argv.length == 0 ? "" : argv[0], en);
  }

  /** 오류 뒤에 보일 사용법: 그 명령 부분만(전체 200줄을 매번 찍으면 실행 화면 로그가 밀려 정작 원인 줄이 사라진다, 12-16). 모르는 명령이면 전체. */
  static String of(String command) {
    return of(command, false);
  }

  static String of(String command, boolean en) {
    String usage = CliLang.usage(en);
    String[] lines = usage.split("\n", -1);
    StringBuilder b = new StringBuilder(lines[0]).append('\n');
    boolean in = false;
    boolean found = false;
    for (int i = 1; i < lines.length; i++) {
      String l = lines[i];
      if (l.startsWith("  ") && !l.startsWith("   ")) {
        in = names(l.strip()).contains(command);
        found |= in;
      } else if (!l.startsWith("   ")) {
        in = false;
      }
      if (in) {
        b.append(l).append('\n');
      }
    }
    if (!found || command.isEmpty()) {
      return usage;
    }
    return b.append(en ? "Full usage: sysmri help --lang en\n" : "전체 사용법: sysmri help\n")
        .toString();
  }

  /** 사용법 머리 줄의 명령 이름들({@code sast | privacy | …}, {@code serve·server …}). */
  private static Set<String> names(String head) {
    Set<String> n = new HashSet<>();
    String[] w = head.split(" ");
    for (int i = 0; i < w.length; i++) {
      if (i > 0 && !w[i - 1].equals("|")) {
        if (!w[i].equals("|")) {
          break;
        }
        continue;
      }
      if (!w[i].equals("|")) {
        n.addAll(List.of(w[i].split("·")));
      }
    }
    return n;
  }
}
