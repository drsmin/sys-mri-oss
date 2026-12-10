package io.github.drsmin.sysmri.core.spi;

import java.util.Objects;

/**
 * 분석할 원본 파일 하나.
 *
 * @param path 분석 루트 기준 상대 경로, 구분자는 {@code /}. 노드 location 의 앞부분이 된다
 * @param content 파일 내용
 */
public record SourceFile(String path, String content) {

  public SourceFile {
    Objects.requireNonNull(path, "path");
    Objects.requireNonNull(content, "content");
  }

  /** 노드·엣지 location 표기: {@code 경로:줄}. */
  public String location(int line) {
    return path + ":" + line;
  }
}
