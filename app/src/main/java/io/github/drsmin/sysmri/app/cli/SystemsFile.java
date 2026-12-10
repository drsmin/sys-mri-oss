package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 서버가 골라 열 시스템 목록 파일(D-091, {@code --systems}). 한 줄에 {@code 아이디 저장소 [root=원문 루트] [snapshot=스냅샷]
 * [name=보일 이름]}. 저장소는 {@code .db} 파일(이 파일 자리 기준 상대 경로) 또는 {@code sqlite:}·{@code jdbc:} URL. {@code
 * #} 은 주석, 첫 주석 줄에 {@code # format = sysmri-systems/1}. 아이디는 저장소 안의 시스템 id 다.
 */
final class SystemsFile {

  /** 형식 이름. */
  static final String FORMAT = "sysmri-systems/1";

  /** 시스템 한 줄. root·name 은 없으면 null, snapshot 은 없으면 명령줄 {@code --snapshot}(기본 latest). */
  record Entry(String id, String storeUrl, Path root, String snapshot, String name) {}

  private SystemsFile() {}

  static List<Entry> read(Path file) throws IOException {
    if (!Files.isRegularFile(file)) {
      throw new CliException(
          "시스템 목록 파일이 없다: "
              + file
              + " — 첫 줄 \"# format = "
              + FORMAT
              + "\", 그다음 줄마다 \"아이디 스냅샷.db [root=원문 루트] [name=이름]\"");
    }
    Path dir = file.toAbsolutePath().getParent();
    List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
    List<Entry> l = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < lines.size(); i++) {
      String s = lines.get(i).strip();
      if (s.isEmpty() || s.startsWith("#")) {
        continue;
      }
      Entry e = line(file + ":" + (i + 1), s, dir);
      if (!seen.add(e.id())) {
        throw new CliException(file + ":" + (i + 1) + ": 시스템이 두 번 나온다: " + e.id());
      }
      l.add(e);
    }
    if (l.isEmpty()) {
      throw new CliException(file + ": 시스템이 한 줄도 없다");
    }
    return l;
  }

  private static Entry line(String where, String s, Path dir) {
    String[] p = s.split("\\s+");
    if (p.length < 2) {
      throw new CliException(where + ": \"아이디 저장소\" 두 칸이 먼저다");
    }
    try {
      new SnapshotRef(p[0], "latest");
    } catch (IllegalArgumentException e) {
      throw new CliException(where + ": " + e.getMessage(), e);
    }
    Path root = null;
    String snapshot = null;
    String name = null;
    for (int k = 2; k < p.length; k++) {
      int eq = p[k].indexOf('=');
      String key = eq < 0 ? "" : p[k].substring(0, eq);
      String v = eq < 0 ? "" : p[k].substring(eq + 1);
      switch (key) {
        case "root" -> root = dir.resolve(v).normalize();
        case "snapshot" -> snapshot = v;
        case "name" -> name = v.replace('_', ' ');
        default -> throw new CliException(where + ": 모르는 칸 " + p[k] + " (root=·snapshot=·name= 만)");
      }
    }
    return new Entry(p[0], storeUrl(where, p[1], dir), root, snapshot, name);
  }

  private static String storeUrl(String where, String store, Path dir) {
    if (store.startsWith("jdbc:")) {
      return store;
    }
    String path = store.startsWith("sqlite:") ? store.substring("sqlite:".length()) : store;
    Path f = dir.resolve(path).normalize();
    if (!Files.isRegularFile(f)) {
      throw new CliException(where + ": 스냅샷 파일이 없다: " + f);
    }
    return "sqlite:" + f;
  }
}
