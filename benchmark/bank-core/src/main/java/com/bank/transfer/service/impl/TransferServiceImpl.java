package com.bank.transfer.service.impl;

import java.util.HashMap;
import java.util.Map;

import com.bank.account.dao.AccountDao;
import com.bank.account.vo.AccountVO;
import com.bank.common.code.AccountStatus;
import com.bank.common.exception.BizException;
import com.bank.common.notice.NoticeSender;
import com.bank.common.util.StringUtil;
import com.bank.transfer.dao.TransferDao;
import com.bank.transfer.fee.FeePolicy;
import com.bank.transfer.service.TransferService;
import com.bank.transfer.vo.TransferVO;

/**
 * 이체 서비스 구현. 트랜잭션은 context-common.xml 의 tx:advice(*ServiceImpl.*).
 * 다른 업무(계좌)의 DAO 를 직접 쓴다 — 레거시에서 흔한 업무 간 결합.
 * 수수료 정책·알림 발송은 인터페이스로 주입받는다(context-service.xml). 수수료는 빈 ref 로 구현체가 정해지고,
 * 알림은 ref 가 실행 환경 설정(${notice.sender})이라 소스만으로는 구현체를 고를 수 없다.
 */
public class TransferServiceImpl implements TransferService {

    private AccountDao accountDao;

    private TransferDao transferDao;

    private FeePolicy feePolicy;

    private NoticeSender noticeSender;

    public void setAccountDao(AccountDao accountDao) {
        this.accountDao = accountDao;
    }

    public void setTransferDao(TransferDao transferDao) {
        this.transferDao = transferDao;
    }

    public void setFeePolicy(FeePolicy feePolicy) {
        this.feePolicy = feePolicy;
    }

    public void setNoticeSender(NoticeSender noticeSender) {
        this.noticeSender = noticeSender;
    }

    public Map transfer(Map input) {
        String fromAcctNo = StringUtil.nvl((String) input.get("fromAcctNo"), "");
        String toAcctNo = StringUtil.nvl((String) input.get("toAcctNo"), "");
        long amount = Long.parseLong(StringUtil.nvl((String) input.get("amount"), "0"));
        if (amount <= 0) {
            throw new BizException("E1001", "이체 금액이 올바르지 않습니다.");
        }
        if (fromAcctNo.equals(toAcctNo)) {
            throw new BizException("E1002", "같은 계좌로 이체할 수 없습니다.");
        }

        AccountVO from = accountDao.selectAccountForUpdate(fromAcctNo);
        AccountVO to = accountDao.selectAccountForUpdate(toAcctNo);
        checkActive(from, "출금");
        checkActive(to, "입금");
        long fee = feePolicy.calculate(fromAcctNo, amount);
        if (from.getBalance() < amount + fee) {
            throw new BizException("E1003", "잔액이 부족합니다.");
        }

        accountDao.updateBalance(balanceParam(fromAcctNo, -(amount + fee)));
        accountDao.updateBalance(balanceParam(toAcctNo, amount));

        TransferVO hist = new TransferVO();
        hist.setTrnSeq(transferDao.selectNextTrnSeq());
        hist.setFromAcctNo(fromAcctNo);
        hist.setToAcctNo(toAcctNo);
        hist.setAmount(amount);
        hist.setMemo((String) input.get("memo"));
        transferDao.insertTransferHist(hist);
        noticeSender.send(fromAcctNo, "출금 " + amount + "원 (수수료 " + fee + "원)");

        Map output = new HashMap();
        output.put("trnSeq", new Long(hist.getTrnSeq()));
        output.put("fee", new Long(fee));
        output.put("balance", new Long(from.getBalance() - amount - fee));
        return output;
    }

    private void checkActive(AccountVO acct, String label) {
        if (acct == null) {
            throw new BizException("E1004", label + " 계좌가 없습니다.");
        }
        if (!AccountStatus.ACTIVE.equals(acct.getStatus())) {
            throw new BizException("E1005", label + " 계좌가 정상 상태가 아닙니다.");
        }
    }

    private Map balanceParam(String acctNo, long amount) {
        Map param = new HashMap();
        param.put("acctNo", acctNo);
        param.put("amount", new Long(amount));
        return param;
    }
}
