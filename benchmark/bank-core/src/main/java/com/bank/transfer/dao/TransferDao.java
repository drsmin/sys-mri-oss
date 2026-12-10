package com.bank.transfer.dao;

import java.util.List;
import java.util.Map;

import com.bank.common.dao.BaseDao;
import com.bank.transfer.vo.TransferVO;

/**
 * 이체 내역 DAO.
 */
public class TransferDao extends BaseDao {

    /** 시퀀스 채번. 테이블이 아니라 SEQ_TRANSFER 를 읽는다(DUAL 은 테이블로 치지 않는다). */
    public long selectNextTrnSeq() {
        Long seq = (Long) select("transfer.selectNextTrnSeq", null);
        return seq.longValue();
    }

    public void insertTransferHist(TransferVO vo) {
        insert("transfer.insertTransferHist", vo);
    }

    /** 출금·입금 어느 쪽이든 acctNo 가 낀 내역. */
    public List selectTransferHistList(Map param) {
        return list("transfer.selectTransferHistList", param);
    }

    /** 금액 구간 수수료 규칙 한 줄(StandardFeePolicy). */
    public Map selectFeeRule(long amount) {
        return (Map) select("transfer.selectFeeRule", new Long(amount));
    }

    /** 계좌 고객의 VIP 등급(VipFeePolicy). */
    public String selectVipGrade(String acctNo) {
        return (String) select("transfer.selectVipGrade", acctNo);
    }
}
