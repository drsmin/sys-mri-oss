-- 가상 예시(D-103 시험용): 벤치마크 schema.sql 위에 더하는 인덱스
CREATE INDEX IX_TRANSFER_HIST_01 ON TB_TRANSFER_HIST (TRN_DTM, FROM_ACCT_NO);
