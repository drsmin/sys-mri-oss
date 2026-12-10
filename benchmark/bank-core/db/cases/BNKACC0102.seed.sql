-- 계좌 개설(BNKACC0102)만 쓰는 추가 시드(D-029·D-036). 공용 seed.sql 에 넣으면 다른 거래의 자동 케이스 값 후보가 바뀐다.
-- 가상 대외계 실명확인(KftcRealNameVerifier)은 고객번호 끝자리 9 = 불일치(01), 8 = 확인 불가(02) — 그 갈래를 가르는 고객이다.
INSERT INTO TB_CUSTOMER (CUST_NO, CUST_NM, REG_DT) VALUES ('C000000009', '정가상', '20240105');
INSERT INTO TB_CUSTOMER (CUST_NO, CUST_NM, REG_DT) VALUES ('C000000008', '한가상', '20240210');
