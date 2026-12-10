package io.github.drsmin.sysmri.core.mri;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * PDF 에 넣을 한글 글꼴 찾기(D-063). 순서: 명시({@code --font a.ttf,b.ttf}) → 환경 변수 {@code SYSMRI_FONT} → 운영체제
 * 기본 위치(Windows 맑은 고딕, 리눅스·macOS 나눔고딕). TTF 만 받는다(TTC 는 렌더러가 못 읽는다). 저장소에 글꼴을 넣지 않는다.
 */
public final class MriFonts {

  /** 환경 변수 이름. */
  public static final String ENV = "SYSMRI_FONT";

  /** 보통·굵게 쌍(굵게는 없어도 된다). */
  static final List<List<String>> CANDIDATES =
      List.of(
          List.of("C:/Windows/Fonts/malgun.ttf", "C:/Windows/Fonts/malgunbd.ttf"),
          List.of(
              "/usr/share/fonts/truetype/nanum/NanumGothic.ttf",
              "/usr/share/fonts/truetype/nanum/NanumGothicBold.ttf"),
          List.of(
              "/usr/share/fonts/nanum/NanumGothic.ttf",
              "/usr/share/fonts/nanum/NanumGothicBold.ttf"),
          List.of("/Library/Fonts/NanumGothic.ttf", "/Library/Fonts/NanumGothicBold.ttf"),
          List.of(
              System.getProperty("user.home", "") + "/Library/Fonts/NanumGothic.ttf",
              System.getProperty("user.home", "") + "/Library/Fonts/NanumGothicBold.ttf"));

  private MriFonts() {}

  /**
   * @param spec 쉼표로 이은 TTF 경로. null·빈 값이면 환경 변수, 그다음 기본 위치
   * @return 찾은 글꼴(보통[, 굵게]). 못 찾으면 빈 목록
   * @throws IllegalArgumentException 명시한 파일이 없거나 TTF 가 아니다
   */
  public static List<Path> resolve(String spec, Map<String, String> env) {
    String s = spec != null && !spec.isBlank() ? spec : env.get(ENV);
    if (s != null && !s.isBlank()) {
      List<Path> out = new ArrayList<>();
      for (String part : Arrays.stream(s.split(",")).map(String::trim).toList()) {
        if (part.isEmpty()) {
          continue;
        }
        Path p = Path.of(part);
        if (!Files.isRegularFile(p) || !part.toLowerCase(Locale.ROOT).endsWith(".ttf")) {
          throw new IllegalArgumentException("한글 글꼴은 있는 .ttf 파일이어야 한다: " + part);
        }
        out.add(p);
      }
      return out;
    }
    for (List<String> pair : CANDIDATES) {
      Path regular = Path.of(pair.get(0));
      if (Files.isRegularFile(regular)) {
        Path bold = Path.of(pair.get(1));
        return Files.isRegularFile(bold) ? List.of(regular, bold) : List.of(regular);
      }
    }
    return List.of();
  }

  /** 못 찾았을 때 안내. */
  public static String missingMessage() {
    return "PDF 에 넣을 한글 글꼴(.ttf)을 찾지 못했다. --font <보통.ttf>[,<굵게.ttf>] 또는 환경 변수 "
        + ENV
        + " 로 준다(예: 맑은 고딕 malgun.ttf, 나눔고딕 NanumGothic.ttf). 글꼴 없이는 --format html 로 받아 브라우저에서 인쇄한다.";
  }
}
