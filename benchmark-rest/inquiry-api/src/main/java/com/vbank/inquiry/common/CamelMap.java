package com.vbank.inquiry.common;

import java.util.LinkedHashMap;

/** 결과 Map 의 키를 컬럼 이름(INQ_NO)에서 카멜 표기(inqNo)로 바꿔 담는다. */
public class CamelMap extends LinkedHashMap<String, Object> {

  private static final long serialVersionUID = 1L;

  @Override
  public Object put(String key, Object value) {
    StringBuilder sb = new StringBuilder();
    boolean up = false;
    for (char c : key.toLowerCase().toCharArray()) {
      if (c == '_') {
        up = true;
      } else {
        sb.append(up ? Character.toUpperCase(c) : c);
        up = false;
      }
    }
    return super.put(sb.toString(), value);
  }
}
