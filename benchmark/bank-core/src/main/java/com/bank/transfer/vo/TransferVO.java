package com.bank.transfer.vo;

import java.io.Serializable;

/**
 * 이체 내역 VO. TB_TRANSFER_HIST 한 행.
 */
public class TransferVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private long trnSeq;
    private String fromAcctNo;
    private String toAcctNo;
    private long amount;
    private String memo;

    public long getTrnSeq() {
        return trnSeq;
    }

    public void setTrnSeq(long trnSeq) {
        this.trnSeq = trnSeq;
    }

    public String getFromAcctNo() {
        return fromAcctNo;
    }

    public void setFromAcctNo(String fromAcctNo) {
        this.fromAcctNo = fromAcctNo;
    }

    public String getToAcctNo() {
        return toAcctNo;
    }

    public void setToAcctNo(String toAcctNo) {
        this.toAcctNo = toAcctNo;
    }

    public long getAmount() {
        return amount;
    }

    public void setAmount(long amount) {
        this.amount = amount;
    }

    public String getMemo() {
        return memo;
    }

    public void setMemo(String memo) {
        this.memo = memo;
    }
}
