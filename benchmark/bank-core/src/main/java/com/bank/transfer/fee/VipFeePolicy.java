package com.bank.transfer.fee;

import com.bank.transfer.dao.TransferDao;

/**
 * VIP 우대 수수료: 고객 등급(TB_VIP_GRADE)별 면제. 빈은 정의돼 있지만 아직 어느 서비스에도 주입하지 않았다
 * (도입 대기). 그래서 TB_VIP_GRADE 를 바꿔도 이체 화면은 영향이 없다.
 */
public class VipFeePolicy implements FeePolicy {

    private TransferDao transferDao;

    public void setTransferDao(TransferDao transferDao) {
        this.transferDao = transferDao;
    }

    public long calculate(String acctNo, long amount) {
        String grade = transferDao.selectVipGrade(acctNo);
        if ("A".equals(grade)) {
            return 0L;
        }
        return amount >= 1000000L ? 500L : 300L;
    }
}
