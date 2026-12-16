package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;
import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Text;
import java.util.ArrayList;
import java.util.List;

/** 부록 "업무명 대응표"(D-101). */
final class MriGroupNamesSection {

  private MriGroupNamesSection() {}

  /** 업무명 대응표(D-101)를 붙였으면 파일·판·해시, 바꿔 끼운 묶음, 표에 없어 폴더 이름 그대로인 묶음, 묶음에 없는 키. 대응표가 없으면 싣지 않는다. */
  static void add(MriInput in, List<Block> b) {
    MriGroupNames n = in.criteria().groupNames();
    if (n.isEmpty()) {
      return;
    }
    MriGroups g = MriGroups.of(in);
    List<String> files =
        n.sources().stream().map(s -> java.nio.file.Path.of(s).getFileName().toString()).toList();
    java.util.Set<String> used = new java.util.TreeSet<>(g.applied().values());
    List<String> unused = n.names().keySet().stream().filter(k -> !used.contains(k)).toList();
    List<String> unmapped =
        g.folders().keySet().stream().filter(f -> !g.applied().containsKey(f)).toList();
    b.add(new Heading("업무명 대응표"));
    b.add(
        new Text(
            f(
                    "업무 묶음 이름은 폴더 이름을 대응표({0})의 업무명으로 바꿔 끼운 것이다. 판 {1} · 해시 {2}. 추정이 아니라 표 그대로이고, 표에 없는 묶음은 폴더 이름을 쓴다.",
                    String.join(", ", files), n.version(), n.hash())
                + (n.draft()
                    ? t(" 이 대응표는 확인 전 초안(status = 초안)이다 — 사람이 확인·고친 뒤 status 줄을 지우거나 확정으로 바꾼다.")
                    : "")));
    List<List<String>> rows = new ArrayList<>();
    g.applied()
        .forEach(
            (folder, key) ->
                rows.add(List.of(folder, g.folders().get(folder), n.name(key), n.origin(key))));
    unmapped.forEach(f -> rows.add(List.of(f, g.folders().get(f), "(표에 없음 — 폴더 이름)", "")));
    b.add(
        MriChapters.table(
            "업무명 대응",
            "폴더 묶음마다 쓴 업무명. 근거는 대응표의 파일:줄.",
            List.of("폴더 묶음", "대표 폴더", "업무명", "근거"),
            rows,
            Integer.MAX_VALUE));
    if (!unused.isEmpty()) {
      MriChapters.text(
          b,
          f("대응표에 있지만 이번 분석의 묶음과 맞지 않은 키: {0}. 폴더 이름이 바뀌었거나 오타일 수 있다.", String.join(", ", unused)));
    }
  }
}
