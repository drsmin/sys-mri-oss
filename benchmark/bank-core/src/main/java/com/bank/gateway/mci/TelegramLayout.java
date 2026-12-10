package com.bank.gateway.mci;

import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * 고정길이 전문 개별부 레이아웃(mci/layout/{ID}.xml). 필드 순서대로 바이트를 잘라 Map 으로 만든다.
 */
public class TelegramLayout {

    public static final String CHARSET = "EUC-KR";

    private final List<String[]> fields = new ArrayList<String[]>();

    public static TelegramLayout load(String layoutId) throws Exception {
        InputStream is = TelegramLayout.class.getClassLoader()
                .getResourceAsStream("mci/layout/" + layoutId + ".xml");
        try {
            TelegramLayout layout = new TelegramLayout();
            NodeList list = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(is)
                    .getElementsByTagName("field");
            for (int i = 0; i < list.getLength(); i++) {
                Element el = (Element) list.item(i);
                layout.fields.add(new String[] {el.getAttribute("name"), el.getAttribute("length"), el.getAttribute("type")});
            }
            return layout;
        } finally {
            is.close();
        }
    }

    public Map parse(byte[] data, int offset) throws UnsupportedEncodingException {
        Map map = new HashMap();
        int pos = offset;
        for (int i = 0; i < fields.size(); i++) {
            String[] f = fields.get(i);
            int len = Integer.parseInt(f[1]);
            map.put(f[0], new String(data, pos, len, CHARSET).trim());
            pos += len;
        }
        return map;
    }

    /**
     * 응답 개별부 조립: 필드 순서대로 값(없으면 빈 값)을 싣는다. 문자(AN)는 왼쪽 정렬 + 공백, 숫자(N)는 정수면 오른쪽 정렬 + '0'.
     * 길이는 EUC-KR 바이트, 넘으면 자른다(숫자는 뒤 자리).
     */
    public String format(Map values) throws UnsupportedEncodingException {
        StringBuffer body = new StringBuffer();
        for (int i = 0; i < fields.size(); i++) {
            String[] f = fields.get(i);
            int len = Integer.parseInt(f[1]);
            Object v = values.get(f[0]);
            String s = v == null ? "" : String.valueOf(v).trim();
            if (f[2].startsWith("N") && s.matches("-?\\d+")) {
                body.append(zeros(s, len));
            } else {
                body.append(text(s, len));
            }
        }
        return body.toString();
    }

    private static String zeros(String s, int len) {
        boolean negative = s.startsWith("-");
        String digits = (negative ? s.substring(1) : s).replaceFirst("^0+(?=\\d)", "");
        String v = (negative ? "-" : "") + digits;
        if (v.length() >= len) {
            return v.substring(v.length() - len);
        }
        StringBuffer out = new StringBuffer();
        for (int i = v.length(); i < len; i++) {
            out.append('0');
        }
        return out.append(v).toString();
    }

    private static String text(String s, int len) throws UnsupportedEncodingException {
        byte[] b = s.getBytes(CHARSET);
        if (b.length >= len) {
            return new String(b, 0, len, CHARSET);
        }
        StringBuffer out = new StringBuffer(s);
        for (int i = b.length; i < len; i++) {
            out.append(' ');
        }
        return out.toString();
    }
}
