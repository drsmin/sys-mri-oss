package com.bank.common.ibatis;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.util.Properties;

import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.io.Resource;

import com.ibatis.sqlmap.client.SqlMapClient;
import com.ibatis.sqlmap.client.SqlMapClientBuilder;

/**
 * iBATIS SqlMapClient 를 만드는 FactoryBean.
 * Spring 4 는 iBATIS 지원을 뺐으므로 사내에서 직접 만든 최소 구현.
 */
public class SqlMapClientFactory implements FactoryBean, InitializingBean {

    private Resource configLocation;

    private Properties sqlMapProperties;

    private SqlMapClient sqlMapClient;

    public void setConfigLocation(Resource configLocation) {
        this.configLocation = configLocation;
    }

    public void setSqlMapProperties(Properties sqlMapProperties) {
        this.sqlMapProperties = sqlMapProperties;
    }

    public void afterPropertiesSet() throws Exception {
        InputStream is = configLocation.getInputStream();
        Reader reader = new InputStreamReader(is, "UTF-8");
        try {
            sqlMapClient = SqlMapClientBuilder.buildSqlMapClient(reader, sqlMapProperties);
        } finally {
            reader.close();
        }
    }

    public Object getObject() {
        return sqlMapClient;
    }

    public Class getObjectType() {
        return SqlMapClient.class;
    }

    public boolean isSingleton() {
        return true;
    }
}
