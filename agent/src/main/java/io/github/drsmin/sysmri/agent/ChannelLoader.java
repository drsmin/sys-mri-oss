package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * MCI HTTP 채널이 응답을 역직렬화하는 클래스로더(D-031). 경계를 부른 채널 모듈의 {@code src/main/java} 를 채널 라이브러리로 그대로
 * 컴파일하고(--release 8), 그 클래스 + 라이브러리를 플랫폼 로더 위에 얹는다 — 운영 채널 WAR 의 {@code WEB-INF/classes}·{@code
 * lib} 에 해당한다. 원본 백엔드 모듈은 넣지 않는다(채널 빌드 선언에 없으면 채널에도 없다).
 */
final class ChannelLoader {

  private ChannelLoader() {}

  /**
   * @param libs 채널 라이브러리({@code --channel-cp}). 비면 null(근사 판정, D-030)
   * @return MCI HTTP 경계가 아니거나 라이브러리가 없으면 null
   * @throws IllegalStateException 채널 모듈이 그 라이브러리로 컴파일되지 않는다
   */
  static URLClassLoader prepare(Boundary b, List<Path> libs, Path out) throws IOException {
    if (b.kind() != Boundary.Kind.MCI_HTTP || libs.isEmpty()) {
      return null;
    }
    List<Path> cp = new ArrayList<>();
    Path src = b.channelModule() == null ? null : b.channelModule().resolve("src/main/java");
    if (src != null && Files.isDirectory(src)) {
      Path classes = out.resolve("classes");
      JavaBuild.Result r =
          JavaBuild.compile(JavaBuild.javaFiles(src), libs, classes, LegacyHarness.RELEASE);
      Files.createDirectories(out);
      Files.writeString(out.resolve("compile.log"), r.log(), StandardCharsets.UTF_8);
      if (!r.ok()) {
        throw new IllegalStateException("채널 모듈이 컴파일되지 않는다(--channel-cp 확인):\n" + r.log());
      }
      cp.add(classes);
    }
    cp.addAll(libs);
    List<URL> urls = new ArrayList<>();
    for (Path p : cp) {
      urls.add(p.toUri().toURL());
    }
    return new URLClassLoader(
        "sysmri-channel", urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
  }
}
