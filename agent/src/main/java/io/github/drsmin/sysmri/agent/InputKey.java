package io.github.drsmin.sysmri.agent;

/**
 * 거래 입력 키 하나(게이트웨이가 넘기는 문자열 매개변수).
 *
 * @param name 키 이름
 * @param column 같은 이름 바인드 변수가 비교하는 컬럼(대문자). 모르면 null — 값 후보는 이름 끝이 맞는 시드 컬럼에서 찾는다
 * @param numeric 백엔드가 이 값을 숫자로 바꾼다({@code Long.parseLong} 류, VO 바인딩이면 속성 타입)
 * @param boundTo 원본이 입력 Map 을 VO 에 바인딩해 이 키를 받으면 그 VO FQCN(D-038). {@code input.get} 으로 꺼내면 null
 */
public record InputKey(String name, String column, boolean numeric, String boundTo) {

  public InputKey(String name, String column, boolean numeric) {
    this(name, column, numeric, null);
  }
}
