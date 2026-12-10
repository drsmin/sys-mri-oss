package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.lang.java.WebModel.AppProps;
import io.github.drsmin.sysmri.lang.java.WebModel.ViewResolver;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spring Boot 설정 파일의 뷰 리졸버 키(D-058): {@code spring.mvc.view.prefix·suffix}(JSP {@code
 * InternalResourceViewResolver})와 {@code spring.thymeleaf.prefix·suffix}(Boot 기본 {@code
 * classpath:/templates/ .html} 을 바꾼다). 프로필 파일({@code application-dev.yml})보다 기본 파일이 앞선다 — 어느 프로필로
 * 뜰지 모르니 기본값을 쓴다.
 */
final class BootViews {

  static final Set<String> KEYS =
      Set.of(
          "spring.mvc.view.prefix",
          "spring.mvc.view.suffix",
          "spring.thymeleaf.prefix",
          "spring.thymeleaf.suffix");

  private static final Pattern CONFIG =
      Pattern.compile("(?:application|bootstrap)(-[\\w-]+)?\\.(?:properties|ya?ml)");
  private static final Pattern YAML_LINE =
      Pattern.compile("^( *)(?:- )?([\\w.\\-\\[\\]]+)\\s*:\\s*(.*?)\\s*$");

  /** 모듈 → 키 → 값(기본 파일이 프로필 파일을 이긴다). */
  private final Map<String, Map<String, String>> modules = new LinkedHashMap<>();

  private final Map<String, Set<String>> fromBase = new LinkedHashMap<>();

  static boolean isAppConfig(String fileName) {
    return CONFIG.matcher(fileName).matches();
  }

  static AppProps parse(SourceFile file) {
    boolean yaml = !file.path().endsWith(".properties");
    Map<String, String> out = new TreeMap<>();
    List<String[]> stack = new ArrayList<>(); // [들여쓰기, 키]
    for (String raw : file.content().split("\\R")) {
      String line = raw.replaceFirst("\\s+#.*$", "");
      if (line.isBlank() || line.strip().startsWith("#") || line.strip().startsWith("!")) {
        continue;
      }
      String key;
      String value;
      if (yaml) {
        Matcher m = YAML_LINE.matcher(line);
        if (!m.matches()) {
          continue;
        }
        int indent = m.group(1).length();
        while (!stack.isEmpty() && Integer.parseInt(stack.get(stack.size() - 1)[0]) >= indent) {
          stack.remove(stack.size() - 1);
        }
        StringBuilder full = new StringBuilder();
        stack.forEach(e -> full.append(e[1]).append('.'));
        key = full.append(m.group(2)).toString();
        value = m.group(3);
        if (value.isEmpty()) {
          stack.add(new String[] {String.valueOf(indent), m.group(2)});
          continue;
        }
      } else {
        int eq = indexOfSeparator(line);
        if (eq < 0) {
          continue;
        }
        key = line.substring(0, eq).strip();
        value = line.substring(eq + 1).strip();
      }
      if (KEYS.contains(key)) {
        out.put(key, unquote(value));
      }
    }
    return new AppProps(file.path(), out);
  }

  void add(AppProps p) {
    String module = WebPaths.module(p.path());
    String name = p.path().substring(p.path().lastIndexOf('/') + 1);
    boolean base = !name.contains("-");
    Map<String, String> values = modules.computeIfAbsent(module, k -> new TreeMap<>());
    Set<String> fixed = fromBase.computeIfAbsent(module, k -> new java.util.HashSet<>());
    p.values()
        .forEach(
            (k, v) -> {
              if (base ? fixed.add(k) : !fixed.contains(k) && !values.containsKey(k)) {
                values.put(k, v);
              }
            });
  }

  /**
   * 모듈 → 리졸버 사슬: XML 리졸버(적힌 순서) → Boot JSP 리졸버(키가 있으면) → {@code forward:}·전체 경로 → Boot Thymeleaf(키가
   * 있으면 그 값, 없으면 기본).
   */
  Map<String, List<ViewResolver>> chains(Map<String, List<ViewResolver>> xml) {
    Map<String, List<ViewResolver>> out = new LinkedHashMap<>();
    Set<String> all = new java.util.LinkedHashSet<>(xml.keySet());
    all.addAll(modules.keySet());
    for (String module : all) {
      Map<String, String> v = modules.getOrDefault(module, Map.of());
      List<ViewResolver> chain = new ArrayList<>(xml.getOrDefault(module, List.of()));
      if (v.containsKey("spring.mvc.view.prefix") || v.containsKey("spring.mvc.view.suffix")) {
        chain.add(
            new ViewResolver(
                v.getOrDefault("spring.mvc.view.prefix", ""),
                v.getOrDefault("spring.mvc.view.suffix", ""),
                0));
      }
      chain.add(new ViewResolver("", "", 0));
      chain.add(
          new ViewResolver(
              v.getOrDefault("spring.thymeleaf.prefix", "classpath:/templates/"),
              v.getOrDefault("spring.thymeleaf.suffix", ".html"),
              0));
      out.put(module, List.copyOf(chain));
    }
    return out;
  }

  private static int indexOfSeparator(String line) {
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (c == '\\') {
        i++;
      } else if (c == '=' || c == ':') {
        return i;
      }
    }
    return -1;
  }

  private static String unquote(String v) {
    if (v.length() >= 2
        && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("'") && v.endsWith("'"))) {
      return v.substring(1, v.length() - 1);
    }
    return v;
  }
}
