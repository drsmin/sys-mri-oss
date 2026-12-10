package com.bank.common.exception;

/**
 * SQL 실행 실패를 감싸는 런타임 예외.
 */
public class DaoException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String sqlId;

    public DaoException(String sqlId, Throwable cause) {
        super("SQL 실행 실패: " + sqlId, cause);
        this.sqlId = sqlId;
    }

    public String getSqlId() {
        return sqlId;
    }
}
