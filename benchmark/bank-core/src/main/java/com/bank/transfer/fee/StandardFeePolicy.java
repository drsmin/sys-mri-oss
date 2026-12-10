package com.bank.transfer.fee;

import java.util.Map;

import com.bank.transfer.dao.TransferDao;

/**
 * 기본 수수료: 금액 구간별 표(TB_FEE_RULE). 운영 중인 정책.
 */
public class StandardFeePolicy implements FeePolicy {

    private TransferDao transferDao;

    public void setTransferDao(TransferDao transferDao) {
        this.transferDao = transferDao;
    }

    public long calculate(String acctNo, long amount) {
        Map rule = transferDao.selectFeeRule(amount);
        if (rule == null) {
            return 0L;
        }
        return ((Number) rule.get("FEE_AMT")).longValue();
    }
}
