package com.bank.channel.account.web;

import java.util.HashMap;
import java.util.Map;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.RequestMapping;

import com.bank.channel.common.tx.TxClient;
import com.bank.channel.common.tx.TxCodes;

/**
 * 계좌 조회 화면(JSP) 컨트롤러. 업무 로직 없이 백엔드 거래만 부른다.
 */
@Controller
@RequestMapping("/account")
public class AccountController {

    @Resource(name = "txClient")
    private TxClient txClient;

    @RequestMapping("/list.do")
    public String list(HttpServletRequest request, ModelMap model) {
        String custNo = request.getParameter("custNo");
        Map input = new HashMap();
        input.put("custNo", custNo);
        Map result = txClient.call(TxCodes.ACCOUNT_LIST, input);
        model.addAttribute("custNo", custNo);
        model.addAttribute("errMsg", result.get("errMsg"));
        model.addAttribute("accountList", result.get("data"));
        return "account/accountList";
    }

    @RequestMapping("/balance.do")
    public String balance(HttpServletRequest request, ModelMap model) {
        Map input = new HashMap();
        input.put("acctNo", request.getParameter("acctNo"));
        Map result = txClient.call(TxCodes.ACCOUNT_BALANCE, input);
        model.addAttribute("balance", result.get("data"));
        return "account/balance";
    }
}
