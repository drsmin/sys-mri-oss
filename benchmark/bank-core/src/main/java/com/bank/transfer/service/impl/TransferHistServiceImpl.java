package com.bank.transfer.service.impl;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.bank.common.exception.BizException;
import com.bank.common.util.StringUtil;
import com.bank.transfer.dao.TransferDao;
import com.bank.transfer.service.TransferHistService;

/**
 * 이체 내역 서비스 구현. TB_TRANSFER_HIST 만 읽는다(TB_ACCOUNT 와 무관 — 영향도 오탐 검사용).
 */
public class TransferHistServiceImpl implements TransferHistService {

    private TransferDao transferDao;

    public void setTransferDao(TransferDao transferDao) {
        this.transferDao = transferDao;
    }

    public List getTransferHistList(Map input) {
        String acctNo = StringUtil.nvl((String) input.get("acctNo"), "");
        if (acctNo.length() == 0) {
            throw new BizException("E2001", "계좌번호를 입력하세요.");
        }
        Map param = new HashMap();
        param.put("acctNo", acctNo);
        param.put("fromDt", StringUtil.nvl((String) input.get("fromDt"), "19000101"));
        param.put("toDt", StringUtil.nvl((String) input.get("toDt"), "99991231"));
        return transferDao.selectTransferHistList(param);
    }
}
