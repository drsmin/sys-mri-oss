package io.github.drsmin.sysmri.core.text;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** 결과서 영어 판(D-148) 사전·바꾸기 규칙. */
class TrTest {

  private static final Pattern SLOT = Pattern.compile("\\{[^{}]*}");

  /** 영어 쪽에 한국어가 남아도 되는 항목(설정 값 이름을 그대로 보여 주는 문장). */
  private static final Set<String> KOREAN_OK = Set.of("초안", "확정");

  @Test
  void 사전은_자리가_맞고_영어에_한글이_없다() {
    Map<String, String> d = Tr.dictionary();
    assertThat(d).hasSizeGreaterThan(900);
    List<String> bad = new ArrayList<>();
    d.forEach(
        (ko, en) -> {
          if (!slots(ko).equals(slots(en))) {
            bad.add("자리 다름: " + ko);
          }
          String rest = en;
          for (String w : KOREAN_OK) {
            rest = rest.replace(w, "");
          }
          if (Tr.hangul(rest)) {
            bad.add("영어에 한글: " + ko);
          }
        });
    assertThat(bad).isEmpty();
  }

  @Test
  void 꺼져_있으면_한국어_그대로() {
    assertThat(Tr.active()).isFalse();
    assertThat(Tr.t("거래")).isEqualTo("거래");
    assertThat(Tr.f("{0}건", 3)).isEqualTo("3건");
  }

  @Test
  void 바로_쓰기_모드는_영어를_내고_자리_값도_사전으로_바꾼다() {
    String s = Tr.direct(() -> Tr.f("원문 {0}", "읽기만"));
    assertThat(s).isEqualTo("Source Read only");
    assertThat(Tr.direct(() -> Tr.t("사전에 없는 문장"))).isEqualTo("사전에 없는 문장");
  }

  @Test
  void 모은_쌍과_사전_틀로_사본을_만든다() {
    Tr.Recorded<String> r = Tr.record(() -> Tr.f("테이블 쓰기 {0}", 2));
    assertThat(r.value()).isEqualTo("테이블 쓰기 2");
    Tr.Translator t = Tr.translator(r.pairs());
    assertThat(t.apply("테이블 쓰기 2")).isEqualTo("Writes 2 tables");
    // 모으지 못한 값(분석기 근거)도 사전 틀로 맞춘다
    assertThat(t.apply("배치 테이블 쓰기 5")).isEqualTo("Batch writes 5 tables");
    // 이어 붙인 값은 조각마다
    assertThat(t.apply("JSP 화면 → 컨트롤러 → 데이터 접근")).doesNotContainPattern("[가-힣]");
    // 이름(원문 값)은 그대로 두고 틀이 안 맞으면 손대지 않는다
    assertThat(t.apply("계좌 이체")).isEqualTo("계좌 이체");
    // 자리 값이 영어로 못 바뀌는 한국어면 틀을 쓰지 않는다
    assertThat(t.apply("이체 내역 10분")).isEqualTo("이체 내역 10분");
  }

  /** 감싼 문장(t·f 의 첫 글자열)은 모두 사전에 있어야 한다 — 빠지면 영어 결과서에 한국어가 샌다. */
  @Test
  void 감싼_문장은_모두_사전에_있다() throws IOException {
    Path root = Path.of("src/main/java/io/github/drsmin/sysmri/core");
    Pattern call = Pattern.compile("(?<![\\w.])(?:Tr\\.)?[tf]\\(\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    Map<String, String> d = Tr.dictionary();
    Set<String> missing = new TreeSet<>();
    List<Path> files;
    try (Stream<Path> s = Files.walk(root)) {
      files = s.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList());
    }
    for (Path p : files) {
      String src = Files.readString(p, StandardCharsets.UTF_8);
      if (!src.contains("core.text.Tr") && !p.getFileName().toString().equals("Tr.java")) {
        continue;
      }
      if (p.getFileName().toString().equals("Tr.java")) {
        continue;
      }
      Matcher m = call.matcher(src);
      while (m.find()) {
        String ko = m.group(1).replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\");
        if (Tr.hangul(ko) && !d.containsKey(ko)) {
          missing.add(p.getFileName() + ": " + ko);
        }
      }
    }
    assertThat(missing).isEmpty();
  }

  /** 결과서 기준·말투 기본 파일의 한국어 문장은 사전에 있다(영어 결과서 소견 문장). */
  @Test
  void 기본_기준과_말투_문장은_사전에_있다() throws IOException {
    Map<String, String> d = Tr.dictionary();
    Set<String> missing = new TreeSet<>();
    for (String res :
        List.of(
            "/io/github/drsmin/sysmri/core/mri/default.criteria",
            "/io/github/drsmin/sysmri/core/mri/default.voice")) {
      try (InputStream in = TrTest.class.getResourceAsStream(res)) {
        assertThat(in).as(res).isNotNull();
        for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
          String v = sentence(line.strip());
          if (v != null && !d.containsKey(v)) {
            missing.add(v);
          }
        }
      }
    }
    assertThat(missing).isEmpty();
  }

  /** 기준·말투 한 줄의 한국어 문장 값. 주석·절 머리·이름 목록·용어집·정규식은 null. */
  private static String sentence(String l) {
    if (l.startsWith("#") || l.startsWith("[") || !l.contains("=")) {
      return null;
    }
    String key = l.substring(0, l.indexOf('=')).strip();
    String v = l.substring(l.indexOf('=') + 1).replaceAll("\\s+#\\s.*$", "").strip();
    boolean skip =
        !Tr.hangul(v)
            || key.endsWith(".names")
            || key.startsWith("glossary.")
            || key.contains("pattern")
            || v.contains("|")
            || v.contains("\\");
    return skip ? null : v;
  }

  private static Set<String> slots(String s) {
    Set<String> out = new TreeSet<>();
    Matcher m = SLOT.matcher(s);
    while (m.find()) {
      out.add(m.group());
    }
    return out;
  }
}
