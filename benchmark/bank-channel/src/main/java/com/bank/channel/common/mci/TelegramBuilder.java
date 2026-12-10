package com.bank.channel.common.mci;

import java.io.UnsupportedEncodingException;

/**
 * 고정길이 전문 조립기. 문자는 왼쪽 정렬 + 공백, 숫자는 오른쪽 정렬 + '0'. 길이는 EUC-KR 바이트 기준.
 * 레이아웃 원본은 bank-core mci/layout/*.xml — 채널은 길이를 코드에 박아 둔다(레거시 관행).
 */
public class TelegramBuilder {

    public static final String CHARSET = "EUC-KR";

    private final StringBuffer buf = new StringBuffer();

    public TelegramBuilder text(String value, int length) {
        buf.append(pad(value == null ? "" : value, length));
        return this;
    }

    public TelegramBuilder number(long value, int length) {
        String s = String.valueOf(value);
        StringBuffer sb = new StringBuffer();
        for (int i = s.length(); i < length; i++) {
            sb.append('0');
        }
        buf.append(sb).append(s);
        return this;
    }

    public byte[] toBytes() {
        try {
            return buf.toString().getBytes(CHARSET);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String pad(String value, int length) {
        try {
            byte[] b = value.getBytes(CHARSET);
            if (b.length >= length) {
                return new String(b, 0, length, CHARSET);
            }
            StringBuffer sb = new StringBuffer(value);
            for (int i = b.length; i < length; i++) {
                sb.append(' ');
            }
            return sb.toString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
