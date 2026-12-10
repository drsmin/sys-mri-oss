package io.github.drsmin.sysmri.core.contrib;

/**
 * 기여로 세지 않을 커밋·파일(D-127): 대량 변경(파일 수·줄 수 기준), 포맷·이관·라이선스 같은 제목 낱말 + 여러 파일, 생성 코드·외부 라이브러리·잠금 파일. 이런
 * 커밋은 {@code git blame --ignore-rev} 로 건너뛰고, 그래도 그 커밋에 남은 줄은 "대량 변경" 줄(주인 모름)로 센다.
 */
public final class ContribBulk {

  private ContribBulk() {}

  /** 뺄 커밋이면 까닭, 아니면 null. 뺄 파일은 먼저 걸러 센다. */
  public static String reason(GitHistory.Commit c, ContribConfig cfg) {
    int files = 0;
    int lines = 0;
    java.util.regex.Pattern skip = cfg.skipPaths();
    for (GitHistory.Change f : c.changes()) {
      if (skip.matcher(f.path()).find()) {
        continue;
      }
      files++;
      lines += Math.max(0, f.added()) + Math.max(0, f.deleted());
    }
    if (files >= cfg.bulkFiles()) {
      return "파일 " + files + "개를 한 번에";
    }
    if (lines >= cfg.bulkLines()) {
      return lines + "줄을 한 번에";
    }
    if (files >= cfg.bulkKeywordFiles() && cfg.bulkWords().matcher(c.subject()).find()) {
      return "포맷·이관 커밋(제목 낱말, 파일 " + files + "개)";
    }
    return null;
  }

  /** 기여로 세지 않을 파일인가. */
  public static boolean skip(String path, ContribConfig cfg) {
    return cfg.skipPaths().matcher(path).find();
  }
}
