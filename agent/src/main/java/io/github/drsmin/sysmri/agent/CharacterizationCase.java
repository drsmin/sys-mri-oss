package io.github.drsmin.sysmri.agent;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 특성 케이스 하나: 거래 입력(게이트웨이가 받는 문자열 매개변수). 빠진 키는 "보내지 않음"이다.
 *
 * @param id 케이스 번호(c01…)
 * @param label 사람이 읽는 설명(어느 키를 어떻게 바꿨나)
 * @param input 입력
 */
public record CharacterizationCase(String id, String label, Map<String, String> input) {

  public CharacterizationCase {
    input = Collections.unmodifiableMap(new LinkedHashMap<>(input));
  }
}
