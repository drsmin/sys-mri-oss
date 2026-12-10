package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.mri.MriDigest;
import io.github.drsmin.sysmri.core.mri.MriTrend;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * 추이 회차(D-077) 읽기: {@code --trend <요지 파일>[,…] | <요지 폴더>}. 폴더면 그 안의 {@code *.mri-digest.txt} 를 이름
 * 순으로 모두(하위 폴더는 보지 않는다). 회차 순서는 요지의 작성일 순으로 core 가 다시 정한다.
 */
final class TrendRounds {

  private TrendRounds() {}

  /** {@code --trend} 를 주지 않았으면 빈 목록. */
  static List<MriDigest> load(Args a) throws IOException {
    String v = a.get("trend");
    if (v == null) {
      return List.of();
    }
    List<Path> files = new ArrayList<>();
    for (String part : v.split(",")) {
      String p = part.trim();
      if (p.isEmpty()) {
        continue;
      }
      Path path = Path.of(p);
      if (Files.isDirectory(path)) {
        try (Stream<Path> s = Files.list(path)) {
          s.filter(f -> f.getFileName().toString().endsWith(MriDigest.SUFFIX))
              .filter(Files::isRegularFile)
              .sorted()
              .forEach(files::add);
        }
      } else if (MriDigest.isDigest(path)) {
        files.add(path);
      } else {
        throw new CliException("--trend 는 결과서 요지 파일(*" + MriDigest.SUFFIX + ")·그 폴더다: " + p);
      }
    }
    if (files.isEmpty()) {
      throw new CliException("--trend 에 요지 파일이 없다: " + v);
    }
    List<MriDigest> out = new ArrayList<>();
    for (Path f : files) {
      try {
        out.add(MriDigest.load(f));
      } catch (IllegalArgumentException e) {
        throw new CliException(e.getMessage());
      }
    }
    return out;
  }

  /**
   * 이번 분석과 함께 쓸 때 회차 수를 미리 본다.
   *
   * @param withCurrent 이번 분석도 회차인가
   */
  static List<MriDigest> checked(List<MriDigest> rounds, boolean withCurrent) {
    int n = rounds.size() + (withCurrent ? 1 : 0);
    if (!rounds.isEmpty() && n < MriTrend.MIN_ROUNDS) {
      throw new CliException(
          "--trend 는 "
              + (withCurrent ? "이번 분석을 더해 " : "")
              + MriTrend.MIN_ROUNDS
              + "회차 이상이어야 한다(지금 "
              + n
              + "회차). 지난 요지가 하나면 --prev 로 \"지난 분석 대비\"를 본다");
    }
    return rounds;
  }
}
