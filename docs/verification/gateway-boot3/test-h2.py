# 게이트웨이 업그레이드 시험(D-054): Boot pom 에 H2 런타임 의존성을 넣는다(이미 있으면 그대로). 시험 DB 용 — 운영 드라이버는 원본 pom 그대로
import sys
p = sys.argv[1]; s = open(p, encoding='utf-8').read()
if '<artifactId>h2</artifactId>' not in s:
    s = s.replace('</dependencies>', '''    <dependency><groupId>com.h2database</groupId><artifactId>h2</artifactId><scope>runtime</scope></dependency>
    </dependencies>''', 1)
    open(p, 'w', encoding='utf-8').write(s)
