package com.bank.account.service.impl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.bank.account.dao.AccountDao;
import com.bank.account.service.AccountService;
import com.bank.account.vo.AccountVO;
import com.bank.common.code.AccountStatus;
import com.bank.common.exception.BizException;
import com.bank.common.realname.RealNameVerifier;
import com.bank.common.util.StringUtil;

/**
 * 계좌 서비스 구현. 빈 정의와 주입은 context-service.xml (setter 주입).
 * 계좌 개설은 대외계 실명확인(RealNameVerifier)으로 값을 돌려받아 판단한다.
 */
public class AccountServiceImpl implements AccountService {

    private AccountDao accountDao;

    private RealNameVerifier realNameVerifier;

    public void setAccountDao(AccountDao accountDao) {
        this.accountDao = accountDao;
    }

    public void setRealNameVerifier(RealNameVerifier realNameVerifier) {
        this.realNameVerifier = realNameVerifier;
    }

    public List getAccountList(Map input) {
        String custNo = (String) input.get("custNo");
        if (StringUtil.isEmpty(custNo)) {
            return new ArrayList();
        }
        Map param = new HashMap();
        param.put("custNo", custNo.trim());
        param.put("excludeStatus", AccountStatus.CLOSED);
        return accountDao.selectAccountList(param);
    }

    public Map openAccount(Map input) {
        String custNo = StringUtil.nvl((String) input.get("custNo"), "");
        if (accountDao.selectCustomerCount(custNo) == 0) {
            throw new BizException("E3001", "고객이 없습니다: " + custNo);
        }
        String realName = realNameVerifier.verify(custNo);
        if (!"00".equals(realName)) {
            throw new BizException("E3002", "실명확인 결과가 일치하지 않습니다(" + realName + "): " + custNo);
        }
        AccountVO vo = new AccountVO();
        vo.setAcctNo(accountDao.selectNextAcctNo());
        vo.setCustNo(custNo);
        vo.setAcctNm(StringUtil.nvl((String) input.get("acctNm"), "보통예금"));
        vo.setBalance(Long.parseLong(StringUtil.nvl((String) input.get("initAmt"), "0")));
        vo.setStatus(AccountStatus.ACTIVE);
        accountDao.insertAccount(vo);
        Map output = new HashMap();
        output.put("acctNo", vo.getAcctNo());
        output.put("openDtm", new java.text.SimpleDateFormat("yyyyMMddHHmmss").format(new java.util.Date()));
        return output;
    }
}
