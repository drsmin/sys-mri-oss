package com.bank.common.dao;

import java.sql.SQLException;
import java.util.List;

import com.bank.common.exception.DaoException;
import com.ibatis.sqlmap.client.SqlMapClient;

/**
 * 모든 DAO 의 부모. SqlMapClient 를 직접 들고 SQL ID 문자열로 실행한다.
 * (Spring 4 에서 SqlMapClientDaoSupport 가 빠져 사내 공통으로 다시 만든 형태.)
 *
 * 분석기 주의: 실제 SQL ID 는 이 클래스가 아니라 하위 DAO 의 문자열 리터럴에 있다.
 */
public abstract class BaseDao {

    private SqlMapClient sqlMapClient;

    public void setSqlMapClient(SqlMapClient sqlMapClient) {
        this.sqlMapClient = sqlMapClient;
    }

    protected List list(String sqlId, Object param) {
        try {
            return sqlMapClient.queryForList(sqlId, param);
        } catch (SQLException e) {
            throw new DaoException(sqlId, e);
        }
    }

    protected Object select(String sqlId, Object param) {
        try {
            return sqlMapClient.queryForObject(sqlId, param);
        } catch (SQLException e) {
            throw new DaoException(sqlId, e);
        }
    }

    protected int update(String sqlId, Object param) {
        try {
            return sqlMapClient.update(sqlId, param);
        } catch (SQLException e) {
            throw new DaoException(sqlId, e);
        }
    }

    protected Object insert(String sqlId, Object param) {
        try {
            return sqlMapClient.insert(sqlId, param);
        } catch (SQLException e) {
            throw new DaoException(sqlId, e);
        }
    }
}
