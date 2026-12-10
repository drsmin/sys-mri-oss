package io.github.drsmin.sysmri.core.stack;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Maven 좌표 → 기술 스택 분류·이름(D-094). 언어 플러그인이 싣는 판정 목록 {@value #RESOURCE} 의 {@code artifact} 줄만 읽는다.
 * BOM 표가 끌어온 라이브러리(빌드 파일에 안 적힌 것)를 적힌 것과 같은 항목으로 묶으려고 쓴다 — 예 {@code spring-webmvc} → FRAMEWORK
 * "Spring Framework". 목록이 없으면 LIBRARY {@code artifactId}.
 */
public final class ArtifactLabels {

  /** 판정 목록 자원 이름(언어 플러그인 쪽 파일, 형식은 그 파일 머리 주석). */
  public static final String RESOURCE = "META-INF/sysmri/stack-catalog.tsv";

  /** 판정 결과. */
  public record Label(String category, String name) {}

  private record Glob(Pattern match, String category, String name) {}

  private final List<Glob> globs;

  private ArtifactLabels(List<Glob> globs) {
    this.globs = List.copyOf(globs);
  }

  /** 빈 목록(전부 LIBRARY artifactId). */
  public static ArtifactLabels empty() {
    return new ArtifactLabels(List.of());
  }

  /** 클래스패스의 판정 목록 전부(먼저 실린 것이 앞). */
  public static ArtifactLabels load(ClassLoader loader) throws IOException {
    List<Glob> all = new ArrayList<>();
    for (URL url : Collections.list(loader.getResources(RESOURCE))) {
      try (InputStream in = url.openStream()) {
        all.addAll(parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)).globs);
      }
    }
    return new ArtifactLabels(all);
  }

  /** 판정 목록 문자열에서 {@code artifact} 줄만(다른 종류·모자란 줄은 건너뛴다). */
  public static ArtifactLabels parse(String text) {
    List<Glob> out = new ArrayList<>();
    for (String line : text.split("\r?\n")) {
      String[] f = line.split("\t", -1);
      if (line.startsWith("#") || f.length < 5 || !f[0].strip().equals("artifact")) {
        continue;
      }
      out.add(new Glob(glob(f[1].strip()), f[3].strip(), f[4].strip()));
    }
    return new ArtifactLabels(out);
  }

  /** {@code Maven:group:artifact} 의 분류·이름. */
  public Label of(String coord) {
    String[] p = coord.split(":", -1);
    String group = p.length > 2 ? p[1] : "";
    String artifact = p[p.length - 1];
    String withGroup = group + ":" + artifact;
    for (Glob g : globs) {
      if (g.match().matcher(artifact).matches() || g.match().matcher(withGroup).matches()) {
        return new Label(g.category(), g.name().replace("{artifact}", artifact));
      }
    }
    return new Label("LIBRARY", artifact);
  }

  private static Pattern glob(String glob) {
    StringBuilder re = new StringBuilder();
    for (char ch : glob.toCharArray()) {
      switch (ch) {
        case '*' -> re.append(".*");
        case '?' -> re.append('.');
        default -> re.append(Pattern.quote(String.valueOf(ch)));
      }
    }
    return Pattern.compile(re.toString(), Pattern.CASE_INSENSITIVE);
  }
}
