import { describe, expect, it } from "vitest";
import type { SnapshotDiff } from "../api";
import { kindRows, listCount } from "./SnapshotDiff";

const D: SnapshotDiff = {
  available: true,
  base: "v1",
  head: "v2",
  nodes: { added: 3, removed: 1, changed: 0 },
  edges: { added: 2, removed: 0, changed: 1 },
  nodesByKind: {
    ENTRYPOINT: { added: 1, removed: 1, changed: 0 },
    TABLE: { added: 0, removed: 0, changed: 0 },
    QUERY: { added: 2, removed: 0, changed: 0 },
  },
  edgesByKind: { WRITES: { added: 2, removed: 0, changed: 1 } },
  truncated: true,
  addedNodes: [{ id: "sql:x", kind: "QUERY", name: "x", location: "m.xml:3" }],
  removedNodes: [],
};

describe("kindRows", () => {
  it("노드 종류 다음 연결 종류, 셋 다 0 인 종류는 뺀다", () => {
    const rows = kindRows(D);
    expect(rows.map((r) => r.kind)).toEqual(["ENTRYPOINT", "QUERY", "WRITES"]);
    expect(rows[2]).toMatchObject({ label: "쓰기", edge: true });
    expect(rows[0].label).toBe("화면·URL");
  });
});

describe("listCount", () => {
  it("거르개가 없으면 전체 수, 있으면 실린 행 수(잘렸으면 +)", () => {
    expect(listCount(D, "addedNodes", false)).toBe("3");
    expect(listCount(D, "addedNodes", true)).toBe("1+");
    expect(listCount(D, "removedNodes", true)).toBe("0");
    expect(listCount(D, "changedEdges", false)).toBe("1");
  });
});
