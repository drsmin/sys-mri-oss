package io.github.drsmin.sysmri.core.stack;

import io.github.drsmin.sysmri.core.vuln.BomTable;
import io.github.drsmin.sysmri.core.vuln.JarHashes;
import io.github.drsmin.sysmri.core.vuln.VulnBundle;
import io.github.drsmin.sysmri.core.vuln.VulnExceptions;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 알려진 EOL·취약 버전 목록(FR-94, 폐쇄망이라 오프라인 파일). 언어 플러그인이 {@value #BUNDLE_RESOURCE} 로 싣고, 은행이 더 붙일 목록은
 * {@link #load} 로 앞에 겹친다. 형식은 탭 구분 {@code 이름 버전 상태 시점 메모}, {@code #} 줄은 주석이고 {@code # as-of = 날짜} 가
 * 목록 기준일이다. 버전 칸: {@code *}(전부) · {@code <X}(X 미만, 숫자 단위 비교) · 그 밖은 앞부분 일치(점 경계, {@code 4.3} 은
 * {@code 4.3.30.RELEASE} 에 맞고 {@code 4.30} 에는 안 맞는다).
 */
public final class EolTable {

  /** 언어 플러그인이 싣는 기본 목록 자원 이름. */
  public static final String BUNDLE_RESOURCE = "META-INF/sysmri/stack-eol.tsv";

  private record Entry(String name, String spec, String status, String since, String note) {}

  private final List<Entry> entries;
  private final List<String> asOf;
  private final Extras x;
  private final ArtifactLabels labels;

  /** 목록 위에 덧싣는 반입 파일들. */
  private record Extras(
      VulnBundle vulns,
      VulnBundle previousVulns,
      JarHashes jarHashes,
      VulnExceptions exceptions,
      BomTable boms) {

    static final Extras NONE =
        new Extras(
            VulnBundle.empty(),
            VulnBundle.empty(),
            JarHashes.empty(),
            VulnExceptions.empty(),
            BomTable.empty());
  }

  private EolTable(List<Entry> entries, List<String> asOf, ArtifactLabels labels) {
    this(entries, asOf, labels, Extras.NONE);
  }

  private EolTable(List<Entry> entries, List<String> asOf, ArtifactLabels labels, Extras x) {
    this.entries = List.copyOf(entries);
    this.asOf = List.copyOf(asOf);
    this.labels = labels;
    this.x = x;
  }

  /** 좌표 → 분류·이름(언어 플러그인 판정 목록의 artifact 줄). BOM 이 끌어온 라이브러리에 이름을 붙인다. */
  public ArtifactLabels labels() {
    return labels;
  }

  /** 같은 목록 + 오프라인 취약점 번들(D-066). 스택 근거의 패키지 좌표·버전을 번들과 맞춘다. */
  public EolTable withVulns(VulnBundle bundle) {
    return new EolTable(
        entries,
        asOf,
        labels,
        new Extras(bundle, x.previousVulns, x.jarHashes, x.exceptions, x.boms));
  }

  /** 견줄 지난 번들(D-068). 실리면 {@link TechStack#vulnChanges()} 가 새로 걸림·해소를 낸다. 판정·색칠에는 안 쓴다. */
  public EolTable withPreviousVulns(VulnBundle bundle) {
    return new EolTable(
        entries, asOf, labels, new Extras(x.vulns, bundle, x.jarHashes, x.exceptions, x.boms));
  }

  /** jar SHA-1 → 좌표 대응표(D-069). 해시가 맞은 jar 근거는 정확한 좌표·버전으로 맞춘다. */
  public EolTable withJarHashes(JarHashes hashes) {
    return new EolTable(
        entries, asOf, labels, new Extras(x.vulns, x.previousVulns, hashes, x.exceptions, x.boms));
  }

  /** 은행이 받아들인 취약점 예외 목록(D-070). 유효한 예외는 판정에서 빠지고 따로 보인다. */
  public EolTable withExceptions(VulnExceptions list) {
    return new EolTable(
        entries, asOf, labels, new Extras(x.vulns, x.previousVulns, x.jarHashes, list, x.boms));
  }

  /**
   * BOM 관리 버전 표(D-094). Spring Boot 부모·BOM 이 대신 정하는 버전 없는 의존성에 버전을 채우고, 스타터가 끌어오는 라이브러리를 근거로 더한다.
   */
  public EolTable withBoms(BomTable table) {
    return new EolTable(
        entries,
        asOf,
        labels,
        new Extras(x.vulns, x.previousVulns, x.jarHashes, x.exceptions, table));
  }

  /** BOM 관리 버전 표(없으면 빈 표). */
  public BomTable boms() {
    return x.boms;
  }

  /** jar 해시 대응표(없으면 빈 표). */
  public JarHashes jarHashes() {
    return x.jarHashes;
  }

  /** 예외 목록(없으면 빈 목록). */
  public VulnExceptions exceptions() {
    return x.exceptions;
  }

  /** 견줄 지난 번들(없으면 빈 번들). */
  public VulnBundle previousVulns() {
    return x.previousVulns;
  }

  /** 붙은 취약점 번들(없으면 빈 번들). */
  public VulnBundle vulns() {
    return x.vulns;
  }

  /** 빈 목록(판정 없음). */
  public static EolTable empty() {
    return new EolTable(List.of(), List.of(), ArtifactLabels.empty());
  }

  /** 클래스패스의 기본 목록 전부. */
  public static EolTable bundled(ClassLoader loader) throws IOException {
    return load(loader, List.of());
  }

  /** 덧붙일 파일들(앞에 둔다) + 기본 목록. */
  public static EolTable load(ClassLoader loader, List<Path> extra) throws IOException {
    List<Entry> entries = new ArrayList<>();
    List<String> asOf = new ArrayList<>();
    for (Path p : extra) {
      parse(Files.readString(p, StandardCharsets.UTF_8), p.toString(), entries, asOf);
    }
    for (URL url : Collections.list(loader.getResources(BUNDLE_RESOURCE))) {
      try (InputStream in = url.openStream()) {
        parse(
            new String(in.readAllBytes(), StandardCharsets.UTF_8), BUNDLE_RESOURCE, entries, asOf);
      }
    }
    return new EolTable(entries, asOf, ArtifactLabels.load(loader));
  }

  /** 문자열 하나(시험·도구용). */
  public static EolTable parse(String text) {
    List<Entry> entries = new ArrayList<>();
    List<String> asOf = new ArrayList<>();
    parse(text, "(문자열)", entries, asOf);
    return new EolTable(entries, asOf, ArtifactLabels.empty());
  }

  private static void parse(String text, String source, List<Entry> out, List<String> asOf) {
    int no = 0;
    for (String line : text.split("\r?\n", -1)) {
      no++;
      String t = line.strip();
      if (t.startsWith("#")) {
        String c = t.substring(1).strip();
        if (c.startsWith("as-of")) {
          asOf.add(c.substring(c.indexOf('=') + 1).strip());
        }
        continue;
      }
      if (t.isEmpty()) {
        continue;
      }
      String[] f = line.split("\t", -1);
      if (f.length < 4) {
        throw new IllegalArgumentException(source + ":" + no + " 칸이 모자란다(이름 버전 상태 시점 [메모])");
      }
      out.add(
          new Entry(
              f[0].strip(),
              f[1].strip(),
              f[2].strip(),
              f[3].strip(),
              f.length > 4 ? f[4].strip() : ""));
    }
  }

  /** 목록 기준일(파일마다 하나, 없으면 빈 목록). */
  public List<String> asOf() {
    return asOf;
  }

  /** 이름·버전에 맞는 줄 전부(목록 순). 버전을 모르면({@code -}) {@code *} 줄만 맞는다. */
  public List<EolStatus> lookup(String name, String version) {
    List<EolStatus> out = new ArrayList<>();
    for (Entry e : entries) {
      if (e.name().equalsIgnoreCase(name) && matches(e.spec(), version)) {
        out.add(new EolStatus(version, e.status().toUpperCase(Locale.ROOT), e.since(), e.note()));
      }
    }
    return out;
  }

  static boolean matches(String spec, String version) {
    if (spec.equals("*")) {
      return true;
    }
    if (version == null || version.equals("-") || version.isBlank()) {
      return false;
    }
    if (spec.startsWith("<")) {
      return compare(version, spec.substring(1).strip()) < 0;
    }
    if (!version.startsWith(spec)) {
      return false;
    }
    return version.length() == spec.length()
        || spec.endsWith(".")
        || !Character.isDigit(version.charAt(spec.length()));
  }

  /** 숫자 마디 단위 비교({@code 1.10 > 1.9}). 숫자 아닌 꼬리({@code .RELEASE})는 무시한다. */
  static int compare(String a, String b) {
    List<Integer> x = numbers(a);
    List<Integer> y = numbers(b);
    for (int i = 0; i < Math.max(x.size(), y.size()); i++) {
      int p = i < x.size() ? x.get(i) : 0;
      int q = i < y.size() ? y.get(i) : 0;
      if (p != q) {
        return Integer.compare(p, q);
      }
    }
    return 0;
  }

  /** 정렬용: 숫자 비교, 같으면 글자 비교(결정적). */
  static int compareThenText(String a, String b) {
    int c = compare(a, b);
    return c != 0 ? c : a.compareTo(b);
  }

  private static List<Integer> numbers(String v) {
    List<Integer> out = new ArrayList<>();
    for (String part : v.split("[^0-9]+")) {
      if (part.isEmpty()) {
        continue;
      }
      out.add(Integer.parseInt(part.length() > 9 ? part.substring(0, 9) : part));
    }
    return out;
  }
}
