package io.github.drsmin.sysmri.agent;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * 생성 결과: 상대 경로 → 내용(예 {@code src/main/java/com/bank/modern/ac0101/AccountListService.java}).
 *
 * @param files 파일
 * @param note 생성기가 남긴 말(출처·가정). 없으면 빈 문자열
 */
public record GeneratedCode(Map<String, String> files, String note) {

  public GeneratedCode {
    files = Collections.unmodifiableMap(new TreeMap<>(files));
  }
}
