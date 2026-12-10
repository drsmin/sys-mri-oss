package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 설정 파일 요지(D-111): tsconfig·jsconfig 경로 별칭, Prisma 스키마 모델, Next 설정 파일 위치. */
final class JsConfig {

  private JsConfig() {}

  /**
   * tsconfig·jsconfig 의 별칭.
   *
   * @param dir 그 파일 폴더
   * @param baseUrl 기준 폴더(분석 루트 기준, 없으면 null)
   * @param paths 별칭 글롭 → 대상 글롭들(분석 루트 기준)
   */
  record Ts(String dir, String baseUrl, Map<String, List<String>> paths) {}

  /**
   * Prisma 모델.
   *
   * @param name 모델 이름
   * @param table 테이블 이름({@code @@map} 이 있으면 그것)
   * @param location 경로:줄
   */
  record Model(String name, String table, String location) {}

  private static final Pattern MODEL = Pattern.compile("^\\s*model\\s+(\\w+)\\s*\\{");
  private static final Pattern MAP = Pattern.compile("@@map\\(\\s*(?:name:\\s*)?\"([^\"]+)\"");

  static Ts ts(SourceFile f) {
    String dir = dir(f.path());
    Map<String, Object> opts =
        JsJson.obj(JsJson.obj(JsJson.parse(f.content())).get("compilerOptions"));
    String base = JsJson.str(opts.get("baseUrl"));
    String baseDir = base == null ? null : join(dir, base);
    Map<String, List<String>> paths = new LinkedHashMap<>();
    JsJson.obj(opts.get("paths"))
        .forEach(
            (k, v) -> {
              List<String> targets = new ArrayList<>();
              if (v instanceof List<?> l) {
                for (Object o : l) {
                  if (o instanceof String s) {
                    targets.add(join(baseDir == null ? dir : baseDir, s));
                  }
                }
              }
              paths.put(k, targets);
            });
    return new Ts(dir, baseDir, paths);
  }

  static List<Model> prisma(SourceFile f) {
    List<Model> out = new ArrayList<>();
    String[] lines = f.content().split("\n", -1);
    for (int i = 0; i < lines.length; i++) {
      Matcher m = MODEL.matcher(lines[i]);
      if (!m.find()) {
        continue;
      }
      String table = m.group(1);
      for (int j = i + 1; j < lines.length && !lines[j].strip().startsWith("}"); j++) {
        Matcher mm = MAP.matcher(lines[j]);
        if (mm.find()) {
          table = mm.group(1);
        }
      }
      out.add(new Model(m.group(1), table, f.location(i + 1)));
    }
    return out;
  }

  static String dir(String path) {
    return path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : "";
  }

  /** 폴더 + 상대 경로 → 정규화한 경로({@code ..}·{@code .} 처리). */
  static String join(String dir, String rel) {
    List<String> parts = new ArrayList<>();
    if (!rel.startsWith("/") && !dir.isEmpty()) {
      parts.addAll(List.of(dir.split("/")));
    }
    for (String p : rel.split("/")) {
      if (p.isEmpty() || p.equals(".")) {
        continue;
      }
      if (p.equals("..")) {
        if (!parts.isEmpty()) {
          parts.remove(parts.size() - 1);
        }
      } else {
        parts.add(p);
      }
    }
    return String.join("/", parts);
  }
}
