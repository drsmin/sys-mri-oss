package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.mri.MriEnglish;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.text.Tr;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 명령줄 영어 판(D-149): {@code --lang en} 이나 환경 변수 {@code SYSMRI_LANG=en} 이면 사용법·오류 문장·표
 * 파일(md·html·xlsx·csv)을 영어로. 기본은 한국어. 표는 결과서와 같은 사전(core {@code text/en})으로 바꾼 사본이고 원문 값(이름·경로)은
 * 그대로다.
 */
final class CliLang {

  /** 영어 사용법(사용법 줄 모양은 {@link SysmriCli#USAGE} 와 같다 — {@link CliUsage} 가 명령 부분을 자른다). */
  static final String USAGE_EN = load("usage-en.txt");

  private CliLang() {}

  /** 명령줄({@code --lang en}·{@code --lang=en}) 또는 환경 변수 SYSMRI_LANG. */
  static boolean english(String[] argv) {
    for (int i = 0; i < argv.length; i++) {
      if (argv[i].equals("--lang") && i + 1 < argv.length) {
        return Tr.english(argv[i + 1]);
      }
      if (argv[i].startsWith("--lang=")) {
        return Tr.english(argv[i].substring(7));
      }
    }
    return Tr.english(System.getenv("SYSMRI_LANG"));
  }

  static boolean english(Args a) {
    String l = a.get("lang");
    return l != null ? Tr.english(l) : Tr.english(System.getenv("SYSMRI_LANG"));
  }

  /** 오류 한 줄(입력 오류면 그 명령 사용법도). 종료 코드: 입력 오류 2, 실행 실패 1. */
  static int fail(PrintStream err, String[] argv, Exception e, boolean input) {
    boolean en = english(argv);
    String msg = text(en, e.getMessage());
    err.println((en ? (input ? "Error: " : "Failed: ") : (input ? "오류: " : "실패: ")) + msg);
    if (input) {
      err.print(CliUsage.forArgs(argv, en));
    }
    return input ? 2 : 1;
  }

  static String usage(boolean en) {
    return en ? USAGE_EN : SysmriCli.USAGE;
  }

  /** 표 파일 사본. */
  static List<Sheet> sheets(boolean en, List<Sheet> sheets) {
    return en ? MriEnglish.exported(sheets) : sheets;
  }

  /** 영어 판이면 안에서 감싼 문장({@code Tr.t}·{@code Tr.f})이 영어로 나온다(D-151 글 출력). */
  static <T> T in(Args a, java.util.function.Supplier<T> build) {
    return english(a) ? Tr.direct(build) : build.get();
  }

  /** 만들어진 한국어 값(까닭·근거 문장)의 영어: 영어 범위({@link #in}) 안에서만 사전·규칙 영어 판으로 바꾼다. */
  static String v(String ko) {
    return Tr.active() && ko != null ? MriEnglish.exported(ko) : ko;
  }

  /** 표를 만드는 일: 입출력 예외를 넘기는 것. */
  interface Build<T> {
    T get() throws IOException;
  }

  /** {@link #in} 의 입출력 예외 판(명령 하나를 통째로). */
  static <T> T in(boolean en, Build<T> build) throws IOException {
    return en ? direct(build) : build.get();
  }

  /** 안에서 감싼 문장({@code Tr.t}·{@code Tr.f})이 영어로 바로 나온다(요약 한 줄 등). */
  static <T> T direct(Build<T> build) throws IOException {
    try {
      return io.github.drsmin.sysmri.core.text.Tr.direct(
          () -> {
            try {
              return build.get();
            } catch (IOException e) {
              throw new UncheckedIOException(e);
            }
          });
    } catch (UncheckedIOException e) {
      throw e.getCause();
    }
  }

  /**
   * 표준 출력이 기계가 읽는 것이라 줄 바꾸기를 하지 않는 명령(D-151): MCP 는 stdio 프로토콜, 요지 파일은 한국어 열쇠로 비교한다(결정). 업무명 대응표
   * 초안은 {@code 폴더 = 업무명} 값이 원문이라 주석만 영어로 직접 쓴다.
   */
  private static final java.util.Set<String> MACHINE =
      java.util.Set.of("mcp", "mri-digest", "group-names-draft");

  /** 영어 판의 글 출력이면 줄마다 바꾸는 출력, 아니면 null(이미 바꾸는 출력이어도). */
  static PrintStream textOut(String[] argv, PrintStream out) {
    if (out instanceof Lines || argv.length == 0 || MACHINE.contains(argv[0]) || !english(argv)) {
      return null;
    }
    for (String s : argv) {
      if (s.equals("--json") || s.equals("json")) {
        return null;
      }
    }
    return new Lines(out);
  }

  /** 진행·오류 줄(표준 오류): 영어 판이면 명령과 상관없이 줄마다 바꾼다(D-151). */
  static PrintStream errOut(String[] argv, PrintStream err) {
    return err instanceof Lines || argv.length == 0 || !english(argv) ? null : new Lines(err);
  }

  /** 영어 판이면 줄마다 바꾸는 출력·오류를 주고(아니면 원래 것) 끝에 남은 줄을 내보낸다. */
  static int run(
      String[] argv,
      PrintStream out,
      PrintStream err,
      java.util.function.BiFunction<PrintStream, PrintStream, Integer> go) {
    PrintStream o = textOut(argv, out);
    PrintStream e = errOut(argv, err);
    int code = go.apply(o == null ? out : o, e == null ? err : e);
    for (PrintStream p : new PrintStream[] {o, e}) {
      if (p instanceof Lines l) {
        l.drain();
      }
    }
    return code;
  }

  /** 줄 단위로 영어로 바꿔 원래 출력(콘솔 인코딩)에 찍는다. 들여쓰기는 둔다. */
  static final class Lines extends PrintStream {
    private final LineOut lines;

    Lines(PrintStream target) {
      this(new LineOut(target));
    }

    private Lines(LineOut lines) {
      super(lines, true, StandardCharsets.UTF_8);
      this.lines = lines;
    }

    /** 줄바꿈 없이 남은 끝 조각까지 내보낸다. */
    void drain() {
      flush();
      lines.emit();
      lines.target.flush();
    }
  }

  /** 줄바꿈에서만 내보낸다(printf 가 조각조각 쓰고 중간에 flush 해도 한 줄을 통째로 바꾸게). */
  private static final class LineOut extends java.io.OutputStream {
    private final PrintStream target;
    private final java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();

    LineOut(PrintStream target) {
      this.target = target;
    }

    @Override
    public void write(int b) {
      buf.write(b);
      if (b == '\n') {
        emit();
      }
    }

    @Override
    public void flush() {
      target.flush();
    }

    private void emit() {
      if (buf.size() == 0) {
        return;
      }
      String s = buf.toString(StandardCharsets.UTF_8);
      buf.reset();
      target.print(line(s));
    }
  }

  /** 한 줄(끝 줄바꿈·앞 들여쓰기는 그대로). */
  static String line(String s) {
    if (!Tr.hangul(s)) {
      return s;
    }
    int end = s.length();
    while (end > 0 && (s.charAt(end - 1) == '\n' || s.charAt(end - 1) == '\r')) {
      end--;
    }
    int start = 0;
    while (start < end && s.charAt(start) == ' ') {
      start++;
    }
    return s.substring(0, start) + MriEnglish.exported(s.substring(start, end)) + s.substring(end);
  }

  /** 저장했다는 진행 줄. */
  static String saved(boolean en, String file) {
    return (en ? "Saved: " : "저장: ") + file;
  }

  /** 중요도별 수 {높음=1, …}(영어 판이면 열쇠도 영어). */
  static String levels(boolean en, java.util.Map<String, Long> m) {
    return en ? Tr.direct(() -> SastCommand.lv(m)) : SastCommand.lv(m);
  }

  /** 제목·한 줄 문장. */
  static String text(boolean en, String ko) {
    return en && ko != null ? MriEnglish.exported(ko) : ko;
  }

  private static String load(String name) {
    try (InputStream in = CliLang.class.getResourceAsStream(name)) {
      return in == null ? SysmriCli.USAGE : new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
