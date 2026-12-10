package sysmri.verify;

import java.util.Properties;
import javax.sql.DataSource;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;

import com.ibatis.sqlmap.engine.impl.ExtendedSqlMapClient;
import com.ibatis.sqlmap.engine.transaction.TransactionManager;
import com.ibatis.sqlmap.engine.transaction.external.ExternalTransactionConfig;

/**
 * 검증용(D-048): 벤치 원본 백엔드를 실제 웹앱으로 띄울 때 iBATIS 를 Spring 데이터소스 트랜잭션에 묶는다. 벤치 sql-map-config.xml 은
 * "데이터소스는 Spring 이 넣는다" 고만 적고 연결이 없다 — 에이전트 원본 실행기(LegacyTxProbe, D-028)와 같은 묶음(EXTERNAL 트랜잭션 +
 * TransactionAwareDataSourceProxy, Spring 3 SqlMapClientFactoryBean 과 같다)을 후처리기로 건다. 원본 파일은 고치지 않고 빈 정의 파일
 * spring/context-zz-verify.xml 하나만 더한다.
 */
public class IbatisSpringTx implements BeanPostProcessor, BeanFactoryAware {

    private BeanFactory beanFactory;

    public void setBeanFactory(BeanFactory beanFactory) {
        this.beanFactory = beanFactory;
    }

    public Object postProcessBeforeInitialization(Object bean, String name) {
        return bean;
    }

    public Object postProcessAfterInitialization(Object bean, String name) throws BeansException {
        if (bean instanceof ExtendedSqlMapClient) {
            try {
                ExternalTransactionConfig tx = new ExternalTransactionConfig();
                tx.setDataSource(new TransactionAwareDataSourceProxy(beanFactory.getBean("dataSource", DataSource.class)));
                Properties p = new Properties();
                p.setProperty("SetAutoCommitAllowed", "false");
                tx.setProperties(p);
                ((ExtendedSqlMapClient) bean).getDelegate().setTxManager(new TransactionManager(tx));
            } catch (Exception e) {
                throw new IllegalStateException("iBATIS 트랜잭션 묶기 실패", e);
            }
        }
        return bean;
    }
}
