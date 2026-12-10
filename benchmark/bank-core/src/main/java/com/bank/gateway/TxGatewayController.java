package com.bank.gateway;

import java.io.ObjectOutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import com.bank.common.exception.BizException;

/**
 * 채널 → 백엔드 단일 진입점. 헤더 X-TX-CODE 의 거래코드로 서비스 메서드를 리플렉션 호출한다.
 *
 * 분석기 주의: 여기서 서비스로 가는 정적 호출은 없다. 연결은 tx-mapping.xml 에만 있다.
 * 정답셋은 이 컨트롤러를 건너뛰고 "채널 호출 지점 → 서비스 메서드" 를 바로 잇는다.
 */
@Controller
public class TxGatewayController {

    public static final String TX_HEADER = "X-TX-CODE";

    @Resource(name = "txMappingRegistry")
    private TxMappingRegistry registry;

    @Resource
    private ApplicationContext applicationContext;

    @RequestMapping(value = "/tx.do", method = RequestMethod.POST)
    public void handle(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String txCode = request.getHeader(TX_HEADER);
        TxMapping mapping = registry.find(txCode);
        Map result = new HashMap();
        if (mapping == null) {
            result.put("errCode", "E9001");
            result.put("errMsg", "등록되지 않은 거래코드: " + txCode);
        } else {
            invoke(mapping, toMap(request), result);
        }
        response.setContentType("application/x-java-serialized-object");
        ObjectOutputStream out = new ObjectOutputStream(response.getOutputStream());
        out.writeObject(result);
        out.flush();
    }

    private void invoke(TxMapping mapping, Map input, Map result) throws Exception {
        Object bean = applicationContext.getBean(mapping.getBeanName());
        Method method = bean.getClass().getMethod(mapping.getMethodName(), new Class[] {Map.class});
        try {
            result.put("data", method.invoke(bean, new Object[] {input}));
            result.put("errCode", "0000");
        } catch (InvocationTargetException e) {
            if (e.getTargetException() instanceof BizException) {
                BizException be = (BizException) e.getTargetException();
                result.put("errCode", be.getMsgCode());
                result.put("errMsg", be.getMessage());
            } else {
                throw e;
            }
        }
    }

    private Map toMap(HttpServletRequest request) {
        Map input = new HashMap();
        Enumeration names = request.getParameterNames();
        while (names.hasMoreElements()) {
            String name = (String) names.nextElement();
            input.put(name, request.getParameter(name));
        }
        return input;
    }
}
