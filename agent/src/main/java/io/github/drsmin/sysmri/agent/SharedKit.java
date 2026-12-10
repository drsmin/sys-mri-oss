package io.github.drsmin.sysmri.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 여러 거래를 모을 때 거래마다 똑같이 실린 특성 테스트 지원 파일(비교 정규화 원문·실행기, {@link CharacterizationTests#SUPPORT})을 공통
 * 테스트 패키지 하나로 줄인다(D-064). 거래 테스트 클래스는 제자리에 두고 그 파일들만 import 해 쓰게 한다 — 테스트 클래스 이름·기대값·판정은 그대로다.
 *
 * <p>줄이는 조건: 거래 테스트 패키지({@code <거래>.characterization})의 지원 파일 다섯이 패키지만 빼고 기준 원문과 같다. 기준은 프로젝트에 이미
 * 있는 공통 지원 파일, 없으면 지금 에이전트가 싣는 원문이다(다른 패키지에서 쓰려면 public 이어야 하므로 옛 판은 거래 안에 둔다). 처음 줄일 때는 거래가 둘
 * 이상이어야 하고, 이미 있으면 하나라도 그것을 쓴다. 바꾸는 것은 거래 테스트 패키지 파일 머리의 import 줄뿐이라 {@link #inflate} 로 정확히 되돌린다 —
 * {@code --into}·{@code --replace} 는 이미 모은 거래를 처음 모양으로 되돌려 다시 줄인다(한 번에 모은 것과 같은 원문).
 */
final class SharedKit {

  /** 공통 상위 패키지 아래 테스트 지원 패키지 이름. */
  static final String PACKAGE = "characterization";

  private static final Pattern PACKAGE_LINE = Pattern.compile("(?m)^package\\s+[\\w.]+\\s*;");
  private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);

  private SharedKit() {}

  /**
   * @param users 공통 지원 파일을 쓰는 거래(모은 순서)
   * @param separate 지원 파일을 거래 안에 둔 거래 → 까닭(지원 파일이 없는 거래는 적지 않는다)
   * @param files 공통 지원 파일(경로 → 원문). 쓰는 거래가 없으면 빈 지도
   */
  record Result(List<String> users, Map<String, String> separate, Map<String, String> files) {

    Result {
      users = List.copyOf(users);
      separate = java.util.Collections.unmodifiableMap(new TreeMap<>(separate));
      files = java.util.Collections.unmodifiableMap(new TreeMap<>(files));
    }
  }

  /** 공통 지원 파일 경로(프로젝트 기준). */
  static String path(String kitPkg, String name) {
    return "src/test/java/" + kitPkg.replace('.', '/') + "/" + name + ".java";
  }

  /** 지금 에이전트가 싣는 공통 지원 파일. */
  static Map<String, String> current(String kitPkg) {
    Map<String, String> out = new TreeMap<>();
    for (String k : CharacterizationTests.SUPPORT) {
      out.put(path(kitPkg, k), CharacterizationTests.support(k, kitPkg));
    }
    return out;
  }

  /** 프로젝트(경로 → 원문)에 있는 공통 지원 파일. 다섯이 다 있지 않으면 빈 지도. */
  static Map<String, String> existing(Map<String, String> disk, String kitPkg) {
    Map<String, String> out = new TreeMap<>();
    for (String k : CharacterizationTests.SUPPORT) {
      String src = disk.get(path(kitPkg, k));
      if (src == null) {
        return Map.of();
      }
      out.put(path(kitPkg, k), src);
    }
    return out;
  }

  /**
   * 모듈 파일을 고쳐 공통 지원 파일을 쓰게 한다.
   *
   * @param existing 프로젝트에 이미 있는 공통 지원 파일({@link #existing}, 없으면 빈 지도)
   */
  static Result share(
      List<SharedPorts.Module> modules, String kitPkg, Map<String, String> existing) {
    Map<String, String> ref = existing.isEmpty() ? current(kitPkg) : existing;
    List<SharedPorts.Module> same = new ArrayList<>();
    Map<String, String> separate = new LinkedHashMap<>();
    for (SharedPorts.Module m : modules) {
      String why = differs(m, kitPkg, ref);
      if (why == null) {
        same.add(m);
      } else if (!why.isEmpty()) {
        separate.put(m.manifest().tx(), why);
      }
    }
    if (same.size() < (existing.isEmpty() ? 2 : 1)) {
      return new Result(List.of(), separate, Map.of());
    }
    for (SharedPorts.Module m : same) {
      String dir = dir(m);
      CharacterizationTests.SUPPORT.forEach(k -> m.files().remove(dir + k + ".java"));
      for (Map.Entry<String, String> f : m.files().entrySet()) {
        if (inDir(f.getKey(), dir)) {
          f.setValue(addImports(f.getValue(), kitPkg));
        }
      }
    }
    return new Result(same.stream().map(m -> m.manifest().tx()).toList(), separate, ref);
  }

  /** {@link #share} 를 되돌린다: 공통 지원 파일을 쓰는 모듈이면 지원 파일을 거래 테스트 패키지에 다시 넣고 넣었던 import 줄을 뗀다. */
  static void inflate(SharedPorts.Module m, String kitPkg, Map<String, String> existing) {
    if (!uses(m.files(), m.manifest(), kitPkg)) {
      return;
    }
    if (existing.isEmpty()) {
      throw new IllegalArgumentException(
          m.manifest().tx() + " 테스트가 쓰는 공통 테스트 지원 파일이 없다: " + path(kitPkg, "TargetTxProbe"));
    }
    String dir = dir(m);
    for (Map.Entry<String, String> f : m.files().entrySet()) {
      if (inDir(f.getKey(), dir)) {
        f.setValue(removeImports(f.getValue(), kitPkg));
      }
    }
    String testPkg = m.manifest().pkg() + "." + PACKAGE;
    for (String k : CharacterizationTests.SUPPORT) {
      m.files()
          .put(
              dir + k + ".java",
              CharacterizationTests.repackage(existing.get(path(kitPkg, k)), testPkg));
    }
  }

  /** 거래 파일(경로 → 원문) 중 테스트 패키지 파일이 공통 지원 파일을 import 하나. */
  static boolean uses(Map<String, String> files, ProjectManifest mf, String kitPkg) {
    String dir = "src/test/java/" + (mf.pkg() + "." + PACKAGE).replace('.', '/') + "/";
    String mark = "\nimport " + kitPkg + ".";
    return files.entrySet().stream()
        .anyMatch(f -> inDir(f.getKey(), dir) && f.getValue().contains(mark));
  }

  /** 기준과 같으면 null, 지원 파일이 하나도 없으면 빈 문자열, 다르면 까닭. */
  private static String differs(SharedPorts.Module m, String kitPkg, Map<String, String> ref) {
    String dir = dir(m);
    int have = 0;
    for (String k : CharacterizationTests.SUPPORT) {
      String src = m.files().get(dir + k + ".java");
      if (src == null) {
        continue;
      }
      have++;
      if (!CharacterizationTests.repackage(src, kitPkg).equals(ref.get(path(kitPkg, k)))) {
        return "테스트 지원 원문(" + k + ")이 공통 것과 다르다(다른 에이전트 판으로 생성했거나 고쳤다) — 거래 안에 둔다";
      }
    }
    if (have == 0) {
      return "";
    }
    return have < CharacterizationTests.SUPPORT.size() ? "테스트 지원 파일이 일부만 있다 — 거래 안에 둔다" : null;
  }

  private static String dir(SharedPorts.Module m) {
    return "src/test/java/" + (m.manifest().pkg() + "." + PACKAGE).replace('.', '/') + "/";
  }

  /** 그 패키지 폴더 바로 아래 Java 파일(하위 패키지 제외). */
  private static boolean inDir(String rel, String dir) {
    return rel.startsWith(dir) && rel.endsWith(".java") && rel.indexOf('/', dir.length()) < 0;
  }

  /** 원문이 단순 이름으로 쓰는 지원 클래스마다 package 줄 바로 뒤에 import 를 넣는다. */
  static String addImports(String src, String kitPkg) {
    Matcher pk = PACKAGE_LINE.matcher(src);
    if (!pk.find()) {
      return src;
    }
    String code = COMMENTS.matcher(src).replaceAll(" ");
    StringBuilder block = new StringBuilder();
    for (String k : CharacterizationTests.SUPPORT) {
      if (Pattern.compile("\\b" + k + "\\b").matcher(code).find()) {
        block.append("\nimport ").append(kitPkg).append('.').append(k).append(';');
      }
    }
    if (block.isEmpty()) {
      return src;
    }
    return src.substring(0, pk.end()) + "\n" + block + src.substring(pk.end());
  }

  /** {@link #addImports} 가 넣은 줄을 뗀다. */
  static String removeImports(String src, String kitPkg) {
    Matcher pk = PACKAGE_LINE.matcher(src);
    if (!pk.find()) {
      return src;
    }
    Matcher block =
        Pattern.compile("\\n(?:\\nimport " + Pattern.quote(kitPkg) + "\\.\\w+;)+")
            .matcher(src)
            .region(pk.end(), src.length());
    if (!block.lookingAt()) {
      return src;
    }
    return src.substring(0, pk.end()) + src.substring(block.end());
  }
}
