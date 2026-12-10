package com.bank.channel.transfer.web;

import java.util.HashMap;
import java.util.Map;

import javax.annotation.Resource;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import com.bank.channel.common.mci.MciClient;

/**
 * 이체 내역 조회 화면. 화면은 JSP, 데이터는 jQuery Ajax 로 JSON 을 받는다. 백엔드는 MCI 경유.
 */
@Controller
@RequestMapping("/transfer")
public class TransferHistController {

    /** MCI 인터페이스 ID. 상수 클래스가 아니라 이 컨트롤러의 필드에 있다. */
    private static final String IF_TRANSFER_HIST = "BNKTRH0301";

    @Resource(name = "mciClient")
    private MciClient mciClient;

    @RequestMapping("/histForm.do")
    public String histForm() {
        return "transfer/transferHistList";
    }

    @RequestMapping(value = "/histList.json", method = RequestMethod.POST)
    @ResponseBody
    public Map histList(@RequestParam("acctNo") String acctNo,
            @RequestParam(value = "fromDt", required = false) String fromDt,
            @RequestParam(value = "toDt", required = false) String toDt) {
        Map body = new HashMap();
        body.put("acctNo", acctNo);
        body.put("fromDt", fromDt);
        body.put("toDt", toDt);
        Map rsp = mciClient.send(IF_TRANSFER_HIST, body);
        Map json = new HashMap();
        json.put("success", Boolean.valueOf("00".equals(rsp.get("rspCode"))));
        json.put("list", rsp.get("body"));
        return json;
    }
}
