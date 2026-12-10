package com.bank.channel.account.xsvc;

import java.io.UnsupportedEncodingException;
import java.util.HashMap;
import java.util.Map;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import com.bank.channel.common.mci.MciTcpClient;
import com.bank.channel.common.mci.TelegramBuilder;

/**
 * XML 화면(B형)용 채널 서비스. 화면은 HTTP 로 오고, 백엔드는 MCI TCP 고정길이 전문으로 간다.
 */
@Controller
public class AccountOpenController {

    @Resource(name = "mciTcpClient")
    private MciTcpClient mciTcpClient;

    /** 계좌 개설. 개별부 레이아웃 ACC0102: 고객번호(10) 계좌명(50) 최초입금액(15). */
    @RequestMapping("/xsvc/account/open.do")
    @ResponseBody
    public Map open(HttpServletRequest request) throws UnsupportedEncodingException {
        byte[] body = new TelegramBuilder()
                .text(request.getParameter("custNo"), 10)
                .text(request.getParameter("acctNm"), 50)
                .number(Long.parseLong(request.getParameter("initAmt")), 15)
                .toBytes();
        String guid = "VBK" + System.currentTimeMillis();
        byte[] rsp = mciTcpClient.send("BNKACC0102", guid, body);
        return parseResponse(rsp);
    }

    /** 응답 개별부(레이아웃 ACC0102R): 계좌번호(14) 개설일시(14). 헤더의 응답코드(43~44) 가 "00" 이면 정상. */
    private Map parseResponse(byte[] rsp) throws UnsupportedEncodingException {
        String all = new String(rsp, TelegramBuilder.CHARSET);
        Map result = new HashMap();
        result.put("rspCode", all.substring(43, 45));
        result.put("acctNo", all.substring(MciTcpClient.HEADER_LENGTH, MciTcpClient.HEADER_LENGTH + 14).trim());
        result.put("openDtm", all.substring(MciTcpClient.HEADER_LENGTH + 14).trim());
        return result;
    }
}
