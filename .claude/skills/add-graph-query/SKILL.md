---
name: add-graph-query
description: 코드 그래프에 새 질의(영향도·경로·이웃 등)를 더하고 MCP 도구와 시각화에 함께 노출할 때 쓴다.
---

# 그래프 질의 추가

근거: D-005. 질의는 **core 에 한 번** 구현하고 mcp·web 은 감싸기만 한다.

1. core 에 질의 메서드 + 테스트(작은 그래프를 손으로 만들어 기대 결과 단언).
2. 결과는 노드 id 목록 + 필요한 최소 필드. 그래프 전체나 원문 전체를 돌려주지 않는다.
3. mcp: 도구 이름은 동사_대상(`find_impact`), 입력은 노드 id 또는 검색어, 출력은 작은 JSON +
   각 노드 `location`. 결과 상한(기본 50개)과 "더 있음" 표시를 둔다.
4. web: 같은 질의를 API 로 내보내고 화면은 그 결과만 그린다.
5. `bash scripts/check.sh` 초록 → `docs/architecture.md` §LLM 친화 출력에 질의 이름 한 줄.
