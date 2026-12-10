# 현대화 난이도

## 현대화 순서 (7)

> 시스템 점수 39 · 가중치 default@2026.11.27 · 규칙 java-default@2026.11.27 (lang-java-0.1.0-SNAPSHOT.jar) — 점수 낮은 것부터 현대화(FR-113)

| 순서 | 진입점 | 이름 | 총점 | 복잡도 | 비정형 | 의존성 | 기술 부채 | 패턴 | 일치율 | 모듈 | 빠른 성과 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | jsp:/WEB-INF/jsp/account/accountList.jsp | 계좌 조회 | 28 | 38 | 0 | 20 | 85 | P01 FULL | 100% | bank-channel, bank-core | Y |
| 2 | jsp:/WEB-INF/jsp/transfer/transferHistList.jsp | 이체 내역 조회 | 30 | 32 | 0 | 30 | 95 | P03 FULL | 100% | bank-channel, bank-core | Y |
| 3 | jsp:/WEB-INF/jsp/account/balance.jsp | 잔액 조회 | 34 | 26 | 34 | 10 | 85 | P01 PARTIAL | 86% | bank-channel, bank-core |  |
| 4 | jsp:/WEB-INF/jsp/main/mainWidget.jsp | mainWidget.jsp | 40 | 32 | 34 | 20 | 95 | P01 PARTIAL | 86% | bank-channel, bank-core |  |
| 5 | xscr:/xscreens/ACC/ACC0102.xml | 계좌 개설 | 41 | 53 | 0 | 60 | 85 | P04 FULL | 100% | bank-channel, bank-core |  |
| 6 | jsp:/WEB-INF/jsp/branch/branchList.jsp | 지점 안내 | 47 | 14 | 100 | 0 | 55 | 미분류 | 50% | bank-channel |  |
| 7 | ria:/screens/TR/TR0201.xml | 계좌 이체 | 51 | 100 | 5 | 30 | 85 | P02 FULL | 100% | bank-channel, bank-core |  |

## 모듈 (2)

> 거래 점수의 가중 평균(가중치 = 그 모듈에 있는 노드 수)

| 모듈 | 점수 | 복잡도 | 비정형 | 의존성 | 기술 부채 | 거래 수 | 최저 | 최고 | 공유 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| bank-channel | 38 | 38 | 26 | 24 | 83 | 7 | 28 | 51 | 공유 — 영향 큼 |
| bank-core | 42 | 66 | 8 | 32 | 87 | 6 | 28 | 51 | 공유 — 영향 큼 |

## 근거 (81)

> 항목 점수 = min(개수 × 단위, 상한)

| 진입점 | 구성 요소 | 항목 | 개수 | 점수 | 내용 |
| --- | --- | --- | --- | --- | --- |
| jsp:/WEB-INF/jsp/account/accountList.jsp | 복잡도 | 경로 수 | 2 | 4 |  |
| jsp:/WEB-INF/jsp/account/accountList.jsp | 복잡도 | 가장 긴 경로(홉) | 5 | 15 |  |
| jsp:/WEB-INF/jsp/account/accountList.jsp | 복잡도 | 메서드 수 | 3 | 9 | java:com.bank.account.dao.AccountDao#selectAccountList, java:com.bank.account.service.impl.AccountServiceImpl#getAccountList, java:com.bank.channel.account.web.AccountController#list |
| jsp:/WEB-INF/jsp/account/accountList.jsp | 복잡도 | SQL 수 | 1 | 6 | sqlmap:account.selectAccountList |
| jsp:/WEB-INF/jsp/account/accountList.jsp | 복잡도 | 동적 SQL 조건 | 1 | 4 |  |
| jsp:/WEB-INF/jsp/account/accountList.jsp | 의존성 | 거래코드 | 1 | 5 | AC0101 |
| jsp:/WEB-INF/jsp/account/accountList.jsp | 의존성 | 공유 테이블 | 1 | 5 | table:TB_ACCOUNT |
| jsp:/WEB-INF/jsp/account/accountList.jsp | 의존성 | 코드를 함께 쓰는 거래 | 2 | 10 | jsp:/WEB-INF/jsp/main/mainWidget.jsp, ria:/screens/TR/TR0201.xml |
| jsp:/WEB-INF/jsp/account/accountList.jsp | 기술 부채 | 취약 버전 | 2 | 30 | Jackson Databind 2.6.7, jQuery 1.8.3 |
| jsp:/WEB-INF/jsp/account/accountList.jsp | 기술 부채 | 지원 종료 | 3 | 30 | Java 1.6, Spring Framework 4.3.30.RELEASE, iBATIS SqlMap 2.3.4.726 |
| jsp:/WEB-INF/jsp/account/accountList.jsp | 기술 부채 | 구식 | 3 | 15 | ojdbc6 11.2.0.4, commons-dbcp 1.4, Servlet API 2.5 |
| jsp:/WEB-INF/jsp/account/accountList.jsp | 기술 부채 | 거래 파일에 직접 | 1 | 10 | iBATIS SqlMap 2.3.4.726 |
| jsp:/WEB-INF/jsp/transfer/transferHistList.jsp | 복잡도 | 경로 수 | 1 | 2 |  |
| jsp:/WEB-INF/jsp/transfer/transferHistList.jsp | 복잡도 | 가장 긴 경로(홉) | 5 | 15 |  |
| jsp:/WEB-INF/jsp/transfer/transferHistList.jsp | 복잡도 | 메서드 수 | 3 | 9 | java:com.bank.channel.transfer.web.TransferHistController#histList, java:com.bank.transfer.dao.TransferDao#selectTransferHistList, java:com.bank.transfer.service.impl.TransferHistServiceImpl#getTransferHistList |
| jsp:/WEB-INF/jsp/transfer/transferHistList.jsp | 복잡도 | SQL 수 | 1 | 6 | sqlmap:transfer.selectTransferHistList |
| jsp:/WEB-INF/jsp/transfer/transferHistList.jsp | 의존성 | MCI 인터페이스 | 1 | 25 | http/BNKTRH0301 |
| jsp:/WEB-INF/jsp/transfer/transferHistList.jsp | 의존성 | 공유 테이블 | 1 | 5 | table:TB_TRANSFER_HIST |
| jsp:/WEB-INF/jsp/transfer/transferHistList.jsp | 기술 부채 | 취약 버전 | 2 | 30 | Jackson Databind 2.6.7, jQuery 1.8.3 |
| jsp:/WEB-INF/jsp/transfer/transferHistList.jsp | 기술 부채 | 지원 종료 | 3 | 30 | Java 1.6, Spring Framework 4.3.30.RELEASE, iBATIS SqlMap 2.3.4.726 |
| jsp:/WEB-INF/jsp/transfer/transferHistList.jsp | 기술 부채 | 구식 | 3 | 15 | ojdbc6 11.2.0.4, commons-dbcp 1.4, Servlet API 2.5 |
| jsp:/WEB-INF/jsp/transfer/transferHistList.jsp | 기술 부채 | 거래 파일에 직접 | 2 | 20 | iBATIS SqlMap 2.3.4.726, jQuery 1.8.3 |
| jsp:/WEB-INF/jsp/account/balance.jsp | 복잡도 | 경로 수 | 1 | 2 |  |
| jsp:/WEB-INF/jsp/account/balance.jsp | 복잡도 | 가장 긴 경로(홉) | 4 | 12 |  |
| jsp:/WEB-INF/jsp/account/balance.jsp | 복잡도 | 메서드 수 | 2 | 6 | java:com.bank.account.dao.AccountDao#selectBalance, java:com.bank.channel.account.web.AccountController#balance |
| jsp:/WEB-INF/jsp/account/balance.jsp | 복잡도 | SQL 수 | 1 | 6 | sqlmap:account.selectBalance |
| jsp:/WEB-INF/jsp/account/balance.jsp | 비정형 | 패턴 불일치(100-일치율) | 14 | 14 | P01 PARTIAL 86% |
| jsp:/WEB-INF/jsp/account/balance.jsp | 비정형 | 필수 단계 누락·순서 | 1 | 20 |  |
| jsp:/WEB-INF/jsp/account/balance.jsp | 의존성 | 거래코드 | 1 | 5 | AC0103 |
| jsp:/WEB-INF/jsp/account/balance.jsp | 의존성 | 공유 테이블 | 1 | 5 | table:TB_ACCOUNT |
| jsp:/WEB-INF/jsp/account/balance.jsp | 기술 부채 | 취약 버전 | 2 | 30 | Jackson Databind 2.6.7, jQuery 1.8.3 |
| jsp:/WEB-INF/jsp/account/balance.jsp | 기술 부채 | 지원 종료 | 3 | 30 | Java 1.6, Spring Framework 4.3.30.RELEASE, iBATIS SqlMap 2.3.4.726 |
| jsp:/WEB-INF/jsp/account/balance.jsp | 기술 부채 | 구식 | 3 | 15 | ojdbc6 11.2.0.4, commons-dbcp 1.4, Servlet API 2.5 |
| jsp:/WEB-INF/jsp/account/balance.jsp | 기술 부채 | 거래 파일에 직접 | 1 | 10 | iBATIS SqlMap 2.3.4.726 |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 복잡도 | 경로 수 | 2 | 4 |  |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 복잡도 | 가장 긴 경로(홉) | 4 | 12 |  |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 복잡도 | 메서드 수 | 2 | 6 | java:com.bank.account.dao.AccountDao#selectAccountList, java:com.bank.account.service.impl.AccountServiceImpl#getAccountList |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 복잡도 | SQL 수 | 1 | 6 | sqlmap:account.selectAccountList |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 복잡도 | 동적 SQL 조건 | 1 | 4 |  |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 비정형 | 패턴 불일치(100-일치율) | 14 | 14 | P01 PARTIAL 86% |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 비정형 | 필수 단계 누락·순서 | 1 | 20 |  |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 의존성 | 거래코드 | 1 | 5 | AC0101 |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 의존성 | 공유 테이블 | 1 | 5 | table:TB_ACCOUNT |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 의존성 | 코드를 함께 쓰는 거래 | 2 | 10 | jsp:/WEB-INF/jsp/account/accountList.jsp, ria:/screens/TR/TR0201.xml |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 기술 부채 | 취약 버전 | 2 | 30 | Jackson Databind 2.6.7, jQuery 1.8.3 |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 기술 부채 | 지원 종료 | 3 | 30 | Java 1.6, Spring Framework 4.3.30.RELEASE, iBATIS SqlMap 2.3.4.726 |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 기술 부채 | 구식 | 3 | 15 | ojdbc6 11.2.0.4, commons-dbcp 1.4, Servlet API 2.5 |
| jsp:/WEB-INF/jsp/main/mainWidget.jsp | 기술 부채 | 거래 파일에 직접 | 2 | 20 | iBATIS SqlMap 2.3.4.726, jQuery 1.8.3 |
| xscr:/xscreens/ACC/ACC0102.xml | 복잡도 | 경로 수 | 2 | 4 |  |
| xscr:/xscreens/ACC/ACC0102.xml | 복잡도 | 가장 긴 경로(홉) | 5 | 15 |  |
| xscr:/xscreens/ACC/ACC0102.xml | 복잡도 | 메서드 수 | 4 | 12 | java:com.bank.account.dao.AccountDao#insertAccount, java:com.bank.account.dao.AccountDao#selectCustomerCount, java:com.bank.account.service.impl.AccountServiceImpl#openAccount, java:com.bank.channel.account.xsvc.AccountOpenController#open |
| xscr:/xscreens/ACC/ACC0102.xml | 복잡도 | SQL 수 | 2 | 12 | sqlmap:account.insertAccount, sqlmap:account.selectCustomerCount |
| xscr:/xscreens/ACC/ACC0102.xml | 복잡도 | 쓰는 테이블 | 1 | 10 | table:TB_ACCOUNT |
| xscr:/xscreens/ACC/ACC0102.xml | 의존성 | MCI 인터페이스 | 1 | 25 | tcp/BNKACC0102 |
| xscr:/xscreens/ACC/ACC0102.xml | 의존성 | 전문 레이아웃 의존 | 3 | 30 | java:com.bank.account.service.impl.AccountServiceImpl#openAccount → file:bank-core/src/main/resources/mci/layout/ACC0102.xml, java:com.bank.account.service.impl.AccountServiceImpl#openAccount → file:bank-core/src/main/resources/mci/layout/ACC0102R.xml, java:com.bank.channel.account.xsvc.AccountOpenController#open → file:bank-core/src/main/resources/mci/layout/ACC0102.xml |
| xscr:/xscreens/ACC/ACC0102.xml | 의존성 | 공유 테이블 | 1 | 5 | table:TB_ACCOUNT |
| xscr:/xscreens/ACC/ACC0102.xml | 기술 부채 | 취약 버전 | 2 | 30 | Jackson Databind 2.6.7, jQuery 1.8.3 |
| xscr:/xscreens/ACC/ACC0102.xml | 기술 부채 | 지원 종료 | 3 | 30 | Java 1.6, Spring Framework 4.3.30.RELEASE, iBATIS SqlMap 2.3.4.726 |
| xscr:/xscreens/ACC/ACC0102.xml | 기술 부채 | 구식 | 3 | 15 | ojdbc6 11.2.0.4, commons-dbcp 1.4, Servlet API 2.5 |
| xscr:/xscreens/ACC/ACC0102.xml | 기술 부채 | 거래 파일에 직접 | 1 | 10 | iBATIS SqlMap 2.3.4.726 |
| jsp:/WEB-INF/jsp/branch/branchList.jsp | 복잡도 | 경로 수 | 1 | 2 |  |
| jsp:/WEB-INF/jsp/branch/branchList.jsp | 복잡도 | 가장 긴 경로(홉) | 2 | 6 |  |
| jsp:/WEB-INF/jsp/branch/branchList.jsp | 복잡도 | SQL 수 | 1 | 6 | jspsql:/WEB-INF/jsp/branch/branchList.jsp#1 |
| jsp:/WEB-INF/jsp/branch/branchList.jsp | 비정형 | 패턴 불일치(100-일치율) | 100 | 100 | 미분류 |
| jsp:/WEB-INF/jsp/branch/branchList.jsp | 기술 부채 | 취약 버전 | 2 | 30 | Jackson Databind 2.6.7, jQuery 1.8.3 |
| jsp:/WEB-INF/jsp/branch/branchList.jsp | 기술 부채 | 지원 종료 | 2 | 20 | Java 1.6, Spring Framework 4.3.30.RELEASE |
| jsp:/WEB-INF/jsp/branch/branchList.jsp | 기술 부채 | 구식 | 1 | 5 | Servlet API 2.5 |
| ria:/screens/TR/TR0201.xml | 복잡도 | 경로 수 | 6 | 12 |  |
| ria:/screens/TR/TR0201.xml | 복잡도 | 가장 긴 경로(홉) | 5 | 15 |  |
| ria:/screens/TR/TR0201.xml | 복잡도 | 메서드 수 | 8 | 24 | java:com.bank.account.dao.AccountDao#selectAccountForUpdate, java:com.bank.account.dao.AccountDao#selectAccountList, java:com.bank.account.dao.AccountDao#updateBalance, java:com.bank.account.service.impl.AccountServiceImpl#getAccountList, java:com.bank.transfer.dao.TransferDao#insertTransferHist, java:com.bank.transfer.dao.TransferDao#selectFeeRule, java:com.bank.transfer.fee.StandardFeePolicy#calculate, java:com.bank.transfer.service.impl.TransferServiceImpl#transfer |
| ria:/screens/TR/TR0201.xml | 복잡도 | SQL 수 | 5 | 30 | sqlmap:account.selectAccountForUpdate, sqlmap:account.selectAccountList, sqlmap:account.updateBalance, sqlmap:transfer.insertTransferHist, sqlmap:transfer.selectFeeRule |
| ria:/screens/TR/TR0201.xml | 복잡도 | 동적 SQL 조건 | 1 | 4 |  |
| ria:/screens/TR/TR0201.xml | 복잡도 | 쓰는 테이블 | 2 | 20 | table:TB_ACCOUNT, table:TB_TRANSFER_HIST |
| ria:/screens/TR/TR0201.xml | 비정형 | 역할 모를 노드 | 1 | 5 | java:com.bank.transfer.fee.StandardFeePolicy#calculate |
| ria:/screens/TR/TR0201.xml | 의존성 | 거래코드 | 2 | 10 | AC0101, TR0201 |
| ria:/screens/TR/TR0201.xml | 의존성 | 공유 테이블 | 2 | 10 | table:TB_ACCOUNT, table:TB_TRANSFER_HIST |
| ria:/screens/TR/TR0201.xml | 의존성 | 코드를 함께 쓰는 거래 | 2 | 10 | jsp:/WEB-INF/jsp/account/accountList.jsp, jsp:/WEB-INF/jsp/main/mainWidget.jsp |
| ria:/screens/TR/TR0201.xml | 기술 부채 | 취약 버전 | 2 | 30 | Jackson Databind 2.6.7, jQuery 1.8.3 |
| ria:/screens/TR/TR0201.xml | 기술 부채 | 지원 종료 | 3 | 30 | Java 1.6, Spring Framework 4.3.30.RELEASE, iBATIS SqlMap 2.3.4.726 |
| ria:/screens/TR/TR0201.xml | 기술 부채 | 구식 | 3 | 15 | ojdbc6 11.2.0.4, commons-dbcp 1.4, Servlet API 2.5 |
| ria:/screens/TR/TR0201.xml | 기술 부채 | 거래 파일에 직접 | 1 | 10 | iBATIS SqlMap 2.3.4.726 |

## 가중치 (28)

> 총점 = (30×복잡도 + 35×비정형 + 20×의존성 + 15×기술 부채) ÷ 100

| 키 | 값 | 뜻 |
| --- | --- | --- |
| version | default@2026.11.27 | version |
| weight.complexity | 30 | 가중치: 복잡도 |
| weight.irregularity | 35 | 가중치: 비정형 |
| weight.dependency | 20 | 가중치: 의존성 |
| weight.debt | 15 | 가중치: 기술 부채 |
| complexity.paths | 2, 20 | 경로 수 |
| complexity.length | 3, 30 | 가장 긴 경로(홉) |
| complexity.functions | 3, 30 | 메서드 수 |
| complexity.sql | 6, 30 | SQL 수 |
| complexity.dynamic | 4, 20 | 동적 SQL 조건 |
| complexity.writes | 10, 30 | 쓰는 테이블 |
| complexity.flows | 10, 30 | 흐름 갈래(흐름 수-1) |
| irregularity.mismatch | 1, 100 | 패턴 불일치(100-일치율) |
| irregularity.missing | 20, 40 | 필수 단계 누락·순서 |
| irregularity.unroled | 5, 20 | 역할 모를 노드 |
| dependency.external | 25, 50 | MCI 인터페이스 |
| dependency.codes | 5, 20 | 거래코드 |
| dependency.layouts | 10, 30 | 전문 레이아웃 의존 |
| dependency.shared_tables | 5, 25 | 공유 테이블 |
| dependency.shared_code | 5, 25 | 코드를 함께 쓰는 거래 |
| debt.vulnerable | 15, 60 | 취약 버전 |
| debt.eol | 10, 60 | 지원 종료 |
| debt.legacy | 5, 30 | 구식 |
| debt.direct | 10, 40 | 거래 파일에 직접 |
| module.markers | pom.xml, build.gradle, build.gradle.kts, build.xml | module.markers |
| module.shared | 3 | module.shared |
| order.quick_win | 30 | order.quick_win |
| order.quick_win_dependency | 30 | order.quick_win_dependency |

