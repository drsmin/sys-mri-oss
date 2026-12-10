package com.bank.common.util;

/**
 * 문자열 유틸. 사내 공통 라이브러리를 흉내 낸 정적 메서드 모음.
 */
public final class StringUtil {

    private StringUtil() {
    }

    public static boolean isEmpty(String str) {
        return str == null || str.trim().length() == 0;
    }

    public static String nvl(String str, String defaultValue) {
        if (isEmpty(str)) {
            return defaultValue;
        }
        return str.trim();
    }
}
