package io.github.drsmin.sysmri.lang.java;

import java.util.List;

/**
 * 경로 규칙. 웹앱 루트({@code src/main/webapp/}·{@code WebContent/}·{@code WebRoot/}) 아래가 웹 경로이고, 그 앞이
 * 모듈이다. 화면 URL 은 같은 모듈의 컨트롤러로만 푼다 — 채널 화면이 백엔드 게이트웨이 URL 을 직접 불러도 백엔드 컨트롤러로 잇지 않는다(D-009, D-017).
 */
final class WebPaths {

  private static final List<String> WEB_ROOTS =
      List.of("src/main/webapp/", "WebContent/", "WebRoot/");
  private static final List<String> MODULE_ENDS =
      List.of("src/main/", "src/test/", "WebContent/", "WebRoot/", "src/");

  private WebPaths() {}

  /** 웹 경로({@code /WEB-INF/jsp/a.jsp}). 웹앱 루트 밖이면 null. */
  static String webPath(String path) {
    for (String root : WEB_ROOTS) {
      int i = at(path, root);
      if (i >= 0) {
        return "/" + path.substring(i + root.length());
      }
    }
    return null;
  }

  /** 모듈 접두({@code bank-channel/}). 표지가 없으면 빈 문자열(루트 하나 = 모듈 하나). */
  static String module(String path) {
    int best = -1;
    for (String end : MODULE_ENDS) {
      int i = at(path, end);
      if (i >= 0 && (best < 0 || i < best)) {
        best = i;
      }
    }
    return best < 0 ? "" : path.substring(0, best);
  }

  /** 웹앱 루트 바로 아래(WEB-INF·META-INF 밖)인가 — 화면 XML 후보. */
  static boolean isPublicWebFile(String path) {
    String web = webPath(path);
    return web != null && !web.startsWith("/WEB-INF/") && !web.startsWith("/META-INF/");
  }

  private static int at(String path, String marker) {
    if (path.startsWith(marker)) {
      return 0;
    }
    int i = path.indexOf("/" + marker);
    return i < 0 ? -1 : i + 1;
  }
}
