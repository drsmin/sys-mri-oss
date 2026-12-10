package com.bank.gateway;

/**
 * 거래코드 한 건의 매핑: 거래코드 → 빈 이름 + 메서드 이름.
 */
public class TxMapping {

    private final String txCode;
    private final String beanName;
    private final String methodName;

    public TxMapping(String txCode, String beanName, String methodName) {
        this.txCode = txCode;
        this.beanName = beanName;
        this.methodName = methodName;
    }

    public String getTxCode() {
        return txCode;
    }

    public String getBeanName() {
        return beanName;
    }

    public String getMethodName() {
        return methodName;
    }
}
