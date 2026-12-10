package com.bank.account.dao;

import java.util.List;
import java.util.Map;

import com.bank.account.vo.AccountVO;
import com.bank.common.dao.BaseDao;

/**
 * 계좌 DAO. SQL ID 는 "네임스페이스.문장ID" 문자열이다.
 */
public class AccountDao extends BaseDao {

    public List selectAccountList(Map param) {
        return list("account.selectAccountList", param);
    }

    /** 이체용. 행 잠금(SELECT ... FOR UPDATE). */
    public AccountVO selectAccountForUpdate(String acctNo) {
        return (AccountVO) select("account.selectAccountForUpdate", acctNo);
    }

    /** amount 가 음수면 출금, 양수면 입금. */
    public int updateBalance(Map param) {
        return update("account.updateBalance", param);
    }

    /**
     * [AC0103] 잔액 조회. 비정형: 거래코드 표가 서비스가 아니라 이 DAO 를 바로 가리킨다(서비스 계층 생략).
     * 그래서 게이트웨이 규약대로 Map 을 받는다.
     */
    public Map selectBalance(Map input) {
        return (Map) select("account.selectBalance", input.get("acctNo"));
    }

    public int selectCustomerCount(String custNo) {
        Integer cnt = (Integer) select("account.selectCustomerCount", custNo);
        return cnt.intValue();
    }

    /** 계좌번호 채번: 지점 3자리 + 시퀀스 11자리. 시퀀스는 테이블이 아니다. */
    public String selectNextAcctNo() {
        return (String) select("account.selectNextAcctNo", null);
    }

    public void insertAccount(AccountVO vo) {
        insert("account.insertAccount", vo);
    }
}
