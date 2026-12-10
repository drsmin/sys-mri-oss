package com.bank.gateway.mci;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import org.springframework.beans.factory.InitializingBean;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * mci-interface.xml 중 protocol="tcp" 인 것만 모은 표. 값 = {서비스 빈, 메서드, 레이아웃 ID, 응답 레이아웃 ID(없으면 "")}.
 * (HTTP 쪽 MciAdapterController 는 같은 파일을 따로 읽는다 — 레거시 중복.)
 */
public class MciInterfaceTable implements InitializingBean {

    private final Map<String, String[]> table = new HashMap<String, String[]>();

    public void afterPropertiesSet() throws Exception {
        InputStream is = getClass().getClassLoader().getResourceAsStream("mci/mci-interface.xml");
        try {
            NodeList list = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(is)
                    .getElementsByTagName("interface");
            for (int i = 0; i < list.getLength(); i++) {
                Element el = (Element) list.item(i);
                if ("tcp".equals(el.getAttribute("protocol"))) {
                    table.put(el.getAttribute("id"), new String[] {
                        el.getAttribute("service"), el.getAttribute("operation"), el.getAttribute("layout"), el.getAttribute("rspLayout")});
                }
            }
        } finally {
            is.close();
        }
    }

    public String[] find(String interfaceId) {
        String[] target = table.get(interfaceId);
        if (target == null) {
            throw new IllegalArgumentException("등록되지 않은 MCI TCP 인터페이스: " + interfaceId);
        }
        return target;
    }
}
