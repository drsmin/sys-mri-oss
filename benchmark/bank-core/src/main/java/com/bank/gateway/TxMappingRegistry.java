package com.bank.gateway;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.io.Resource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * tx-mapping.xml 을 읽어 거래코드 표를 만든다.
 */
public class TxMappingRegistry implements InitializingBean {

    private Resource mappingLocation;

    private final Map<String, TxMapping> mappings = new HashMap<String, TxMapping>();

    public void setMappingLocation(Resource mappingLocation) {
        this.mappingLocation = mappingLocation;
    }

    public void afterPropertiesSet() throws Exception {
        InputStream is = mappingLocation.getInputStream();
        try {
            Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(is);
            NodeList list = doc.getElementsByTagName("tx");
            for (int i = 0; i < list.getLength(); i++) {
                Element el = (Element) list.item(i);
                TxMapping m = new TxMapping(el.getAttribute("code"),
                        el.getAttribute("bean"), el.getAttribute("method"));
                mappings.put(m.getTxCode(), m);
            }
        } finally {
            is.close();
        }
    }

    public TxMapping find(String txCode) {
        return mappings.get(txCode);
    }
}
