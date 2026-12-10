-- SYS-MRI 스냅샷 스키마 v1 (D-010·D-011, FR-71). 이식 가능한 SQL 로 쓰고, SQLite 방언은 FTS 하나뿐이다.
-- 모든 키에 system_id·snapshot_id 가 들어간다: 한 DB 에 여러 시스템·여러 시점을 둔다.
-- 외부 도구(DB 브라우저·엑셀)로 열어 볼 수 있게 테이블·컬럼 이름을 풀어 쓴다(FR-38).

CREATE TABLE snapshots (
  system_id   VARCHAR(128) NOT NULL,
  snapshot_id VARCHAR(128) NOT NULL,
  saved_at    VARCHAR(40)  NOT NULL,
  node_count  INTEGER      NOT NULL,
  edge_count  INTEGER      NOT NULL,
  PRIMARY KEY (system_id, snapshot_id)
);

CREATE TABLE nodes (
  system_id   VARCHAR(128)  NOT NULL,
  snapshot_id VARCHAR(128)  NOT NULL,
  node_id     VARCHAR(1024) NOT NULL,
  kind        VARCHAR(32)   NOT NULL,
  language    VARCHAR(32)   NOT NULL,
  name        VARCHAR(1024) NOT NULL,
  location    VARCHAR(1024) NOT NULL,
  PRIMARY KEY (system_id, snapshot_id, node_id)
);
CREATE INDEX nodes_by_kind ON nodes (system_id, snapshot_id, kind);

CREATE TABLE node_attributes (
  system_id   VARCHAR(128)  NOT NULL,
  snapshot_id VARCHAR(128)  NOT NULL,
  node_id     VARCHAR(1024) NOT NULL,
  attr_key    VARCHAR(128)  NOT NULL,
  attr_value  TEXT          NOT NULL,
  PRIMARY KEY (system_id, snapshot_id, node_id, attr_key)
);
CREATE INDEX node_attributes_by_key ON node_attributes (system_id, snapshot_id, attr_key, attr_value);

CREATE TABLE edges (
  system_id   VARCHAR(128)  NOT NULL,
  snapshot_id VARCHAR(128)  NOT NULL,
  from_id     VARCHAR(1024) NOT NULL,
  kind        VARCHAR(32)   NOT NULL,
  to_id       VARCHAR(1024) NOT NULL,
  origin      VARCHAR(16)   NOT NULL,
  PRIMARY KEY (system_id, snapshot_id, from_id, kind, to_id)
);
CREATE INDEX edges_by_target ON edges (system_id, snapshot_id, to_id);

CREATE TABLE edge_attributes (
  system_id   VARCHAR(128)  NOT NULL,
  snapshot_id VARCHAR(128)  NOT NULL,
  from_id     VARCHAR(1024) NOT NULL,
  kind        VARCHAR(32)   NOT NULL,
  to_id       VARCHAR(1024) NOT NULL,
  attr_key    VARCHAR(128)  NOT NULL,
  attr_value  TEXT          NOT NULL,
  PRIMARY KEY (system_id, snapshot_id, from_id, kind, to_id, attr_key)
);

-- 방언: 전문검색(FR-28). 노드 하나의 필드 하나가 한 행(SearchFields 규칙). trigram 이라 이름 중간 낱말·한국어도
-- 부분 문자열로 찾는다. 서버 DB 는 pg_trgm·Oracle Text 로 같은 계약을 채운다(D-011).
CREATE VIRTUAL TABLE search_text USING fts5 (
  system_id UNINDEXED,
  snapshot_id UNINDEXED,
  node_id UNINDEXED,
  field UNINDEXED,
  body,
  tokenize = 'trigram'
);
