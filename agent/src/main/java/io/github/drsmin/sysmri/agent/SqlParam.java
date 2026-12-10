package io.github.drsmin.sysmri.agent;

/**
 * SQL 매퍼 문장의 바인드 변수 하나.
 *
 * @param name 변수 이름(iBATIS {@code #custNo#}, MyBatis {@code #{custNo}})
 * @param column 비교 대상 컬럼(대문자, 별칭 뺌). 못 찾으면 null
 */
public record SqlParam(String name, String column) {}
