"""was-datasource/check.sh 용: bank-core 사본을 JEUS·WebLogic·코드 조회 판(D-071)과, WAS 설정을 모듈 밖 ../ops 에 둔
JEUS 클러스터·Tomcat 전역 자원 판(D-072)으로 바꾼다. 값은 가상이다."""
import os, re, sys

v, m = sys.argv[1], sys.argv[2]
f = m + '/src/main/resources/spring/context-common.xml'
s = open(f, encoding='utf-8').read()


def put(rel, text):
    p = os.path.normpath(os.path.join(m, rel))
    os.makedirs(os.path.dirname(p), exist_ok=True)
    open(p, 'w', encoding='utf-8').write(text)


if v == 'code':
    s = re.sub(r'<bean id="dataSource".*?</bean>', '', s, flags=re.S)
    put('src/main/java/com/vbank/core/common/DataSources.java', '''package com.vbank.core.common;
import javax.naming.InitialContext;
import javax.sql.DataSource;
public final class DataSources {
  public static final String BANK_DS = "jdbc/bankDS";
  public static DataSource bank() throws Exception {
    return (DataSource) new InitialContext().lookup(BANK_DS);
  }
}
''')
else:
    s = re.sub(r'<bean id="dataSource".*?</bean>', '<jee:jndi-lookup id="dataSource" jndi-name="jdbc/bankDS"/>', s, flags=re.S)
    s = s.replace('xmlns:context=', 'xmlns:jee="http://www.springframework.org/schema/jee"\n       xmlns:context=', 1)
open(f, 'w', encoding='utf-8').write(s)

if v == 'jeus':
    put('src/main/webapp/WEB-INF/jeus-web-dd.xml', '''<jeus-web-dd xmlns="http://www.tmaxsoft.com/xml/ns/jeus">
  <res-ref><jndi-info><ref-name>jdbc/bankDS</ref-name><export-name>BANK_DS</export-name></jndi-info></res-ref>
</jeus-web-dd>
''')
    put('was/domain.xml', '''<domain xmlns="http://www.tmaxsoft.com/xml/ns/jeus" version="8.0">
  <resources><data-source><database>
    <data-source-id>BANK_DS</data-source-id><export-name>BANK_DS</export-name>
    <vendor>oracle</vendor><server-name>bank-db.internal</server-name><port-number>1521</port-number>
    <database-name>BANK</database-name><user>vbank_app</user><password>{DES}c2VjcmV0</password>
    <connection-pool>
      <pooling><min>4</min><max>24</max><step>2</step><period>600000</period></pooling>
      <wait-free-connection><enable-wait>true</enable-wait><wait-time>7000</wait-time></wait-free-connection>
      <max-use-count>0</max-use-count>
      <connection-validation><check-query>SELECT 1 FROM DUAL</check-query><check-query-timeout>2000</check-query-timeout></connection-validation>
    </connection-pool>
  </database></data-source></resources>
</domain>
''')
elif v == 'cluster':
    # 앱 저장소에는 이름 대응만, 도메인 설정은 운영 저장소(모듈 밖 ../ops) — BANK_DS 는 구성 둘의 클러스터
    put('src/main/webapp/WEB-INF/jeus-web-dd.xml', '''<jeus-web-dd xmlns="http://www.tmaxsoft.com/xml/ns/jeus">
  <res-ref><jndi-info><ref-name>jdbc/bankDS</ref-name><export-name>BANK_DS</export-name></jndi-info></res-ref>
</jeus-web-dd>
''')
    pool = '''<connection-pool>
      <pooling><min>6</min><max>30</max></pooling>
      <wait-free-connection><enable-wait>true</enable-wait><wait-time>5000</wait-time></wait-free-connection>
      <connection-validation><check-query>SELECT 1 FROM DUAL</check-query></connection-validation>
    </connection-pool>'''

    def db(n, host):
        return (f'<database><data-source-id>{n}</data-source-id><export-name>{n}</export-name>'
                f'<vendor>oracle</vendor><server-name>{host}</server-name><user>vbank_app</user>'
                f'<password>{{DES}}c2VjcmV0</password>{pool}</database>')
    put('../ops/jeus/domain.xml', f'''<domain xmlns="http://www.tmaxsoft.com/xml/ns/jeus" version="8.0">
  <resources><data-source>
    {db('BANK_DS1', 'bank-db.internal')}
    {db('BANK_DS2', 'bank-db2.internal')}
    <cluster-ds><data-source-id>BANK_DS</data-source-id><export-name>BANK_DS</export-name>
      <data-source-selector><use-failback>true</use-failback></data-source-selector>
      <component-data-sources><data-source>BANK_DS1</data-source><data-source>BANK_DS2</data-source></component-data-sources>
    </cluster-ds>
  </data-source></resources>
</domain>
''')
elif v == 'tomcat':
    # 앱 context.xml 은 ResourceLink 만, 자원은 Tomcat conf/server.xml 전역(모듈 밖 ../ops)
    put('src/main/webapp/META-INF/context.xml', '''<Context>
  <ResourceLink name="jdbc/bankDS" global="jdbc/BankGlobal" type="javax.sql.DataSource"/>
</Context>
''')
    put('../ops/tomcat/conf/server.xml', '''<Server port="8005" shutdown="SHUTDOWN">
  <GlobalNamingResources>
    <Resource name="jdbc/BankGlobal" auth="Container" type="javax.sql.DataSource"
              driverClassName="oracle.jdbc.OracleDriver" url="jdbc:oracle:thin:@bank-db.internal:1521/BANK"
              username="vbank_app" password="changeit"
              maxTotal="40" maxIdle="10" minIdle="5" maxWaitMillis="8000"
              validationQuery="SELECT 1 FROM DUAL" testOnBorrow="true"/>
  </GlobalNamingResources>
  <Service name="Catalina"/>
</Server>
''')
elif v == 'weblogic':
    put('src/main/webapp/WEB-INF/weblogic.xml', '''<weblogic-web-app xmlns="http://xmlns.oracle.com/weblogic/weblogic-web-app">
  <resource-description><res-ref-name>jdbc/bankDS</res-ref-name><jndi-name>jdbc.bankDS</jndi-name></resource-description>
</weblogic-web-app>
''')
    put('wls/config/config.xml', '''<domain xmlns="http://xmlns.oracle.com/weblogic/domain">
  <jdbc-system-resource><name>bankDS</name><target>bankServer</target><descriptor-file-name>jdbc/bankDS-jdbc.xml</descriptor-file-name></jdbc-system-resource>
</domain>
''')
    put('wls/config/jdbc/bankDS-jdbc.xml', '''<jdbc-data-source xmlns="http://xmlns.oracle.com/weblogic/jdbc-data-source">
  <name>bankDS</name>
  <jdbc-driver-params><url>jdbc:oracle:thin:@bank-db.internal:1521/BANK</url>
    <properties><property><name>user</name><value>vbank_app</value></property></properties>
    <password-encrypted>{AES}c2VjcmV0</password-encrypted></jdbc-driver-params>
  <jdbc-connection-pool-params>
    <initial-capacity>3</initial-capacity><max-capacity>32</max-capacity><min-capacity>3</min-capacity>
    <connection-reserve-timeout-seconds>6</connection-reserve-timeout-seconds>
    <test-connections-on-reserve>true</test-connections-on-reserve><test-table-name>SQL SELECT 1 FROM DUAL</test-table-name>
    <statement-cache-size>10</statement-cache-size>
  </jdbc-connection-pool-params>
  <jdbc-data-source-params><jndi-name>jdbc/bankDS</jndi-name></jdbc-data-source-params>
</jdbc-data-source>
''')
