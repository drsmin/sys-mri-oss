package com.bank.common.exception;

/**
 * 업무 오류. 메시지 코드로 채널에 돌려준다.
 */
public class BizException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String msgCode;

    public BizException(String msgCode, String message) {
        super(message);
        this.msgCode = msgCode;
    }

    public String getMsgCode() {
        return msgCode;
    }
}
