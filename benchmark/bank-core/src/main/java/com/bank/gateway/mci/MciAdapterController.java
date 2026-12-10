package com.bank.gateway.mci;

import java.io.InputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Method;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.xml.parsers.DocumentBuilderFactory;

import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * MCI 허브가 넘겨준 요청을 받는 어댑터. 헤더 X-MCI-IF-ID 의 인터페이스 ID 로 서비스를 리플렉션 호출한다.
 * (거래 게이트웨이와 다른 두 번째 연동 방식. 분석기 주의: 연결은 mci-interface.xml 에만 있다.)
 */
@Controller
public class MciAdapterController {

    public static final String IF_HEADER = "X-MCI-IF-ID";

    @Resource
    private ApplicationContext applicationContext;

    private final Map<String, String[]> interfaces = new HashMap<String, String[]>();

    @PostConstruct
    public void load() throws Exception {
        InputStream is = getClass().getClassLoader().getResourceAsStream("mci/mci-interface.xml");
        try {
            NodeList list = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(is)
                    .getElementsByTagName("interface");
            for (int i = 0; i < list.getLength(); i++) {
                Element el = (Element) list.item(i);
                interfaces.put(el.getAttribute("id"),
                        new String[] {el.getAttribute("service"), el.getAttribute("operation")});
            }
        } finally {
            is.close();
        }
    }

    @RequestMapping("/mci.do")
    public void handle(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String[] target = resolve(request.getHeader(IF_HEADER));
        Object bean = applicationContext.getBean(target[0]);
        Method method = bean.getClass().getMethod(target[1], new Class[] {Map.class});
        Map result = new HashMap();
        result.put("rspCode", "00");
        result.put("body", method.invoke(bean, new Object[] {toMap(request)}));
        ObjectOutputStream out = new ObjectOutputStream(response.getOutputStream());
        out.writeObject(result);
        out.flush();
    }

    private String[] resolve(String interfaceId) {
        String[] target = interfaces.get(interfaceId);
        if (target == null) {
            throw new IllegalArgumentException("등록되지 않은 MCI 인터페이스: " + interfaceId);
        }
        return target;
    }

    private Map toMap(HttpServletRequest request) {
        Map input = new HashMap();
        for (Enumeration e = request.getParameterNames(); e.hasMoreElements();) {
            String name = (String) e.nextElement();
            input.put(name, request.getParameter(name));
        }
        return input;
    }
}
