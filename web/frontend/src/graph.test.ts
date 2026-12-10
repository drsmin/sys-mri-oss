import { describe, expect, it } from "vitest";
import type { Hop, NodeSummary } from "./api";
import { impactCsv, nodeLabel, pathIds, splitLocation, toElements } from "./graph";

const nodes: Record<string, NodeSummary> = {
  "jsp:/a/balance.jsp": { id: "jsp:/a/balance.jsp", kind: "ENTRYPOINT", name: "/a/balance.jsp", location: "a.jsp:1" },
  "java:C#m": { id: "java:C#m", kind: "FUNCTION", name: "AccountController.balance", location: "C.java:3" },
  "table:T": { id: "table:T", kind: "TABLE", name: "TB_ACCOUNT", location: "s.sql:1" },
};

const hop = (from: string, kind: string, to: string, confidence: Hop["confidence"], tx?: string): Hop => ({
  from,
  kind,
  to,
  location: "x:1",
  confidence,
  ...(tx ? { tx } : {}),
});

describe("toElements", () => {
  it("같은 엣지는 하나로 합치고 가장 강한 신뢰도를 남긴다", () => {
    const p1 = [hop("jsp:/a/balance.jsp", "ROUTES_TO", "java:C#m", "low"), hop("java:C#m", "READS", "table:T", "high")];
    const p2 = [hop("jsp:/a/balance.jsp", "ROUTES_TO", "java:C#m", "high", "AC0103")];
    const el = toElements([p1, p2], nodes, { "table:T": "R" }, { "jsp:/a/balance.jsp": "entry" });
    expect(el.nodes).toHaveLength(3);
    expect(el.edges).toHaveLength(2);
    const route = el.edges.find((e) => e.data.kind === "ROUTES_TO")!;
    expect(route.data.confidence).toBe("high");
    expect(route.data.label).toBe("AC0103");
    expect(route.classes).toContain("conf-high");
    const table = el.nodes.find((n) => n.data.id === "table:T")!;
    expect(table.data.label).toBe("TB_ACCOUNT\n(R)");
    expect(el.nodes[0].classes).toBe("ENTRYPOINT entry");
  });

  it("낮은 신뢰도 엣지는 conf-low 클래스(점선 후보)", () => {
    const el = toElements([[hop("java:C#m", "CALLS", "java:X#y", "low")]], nodes);
    expect(el.edges[0].classes).toBe("CALLS conf-low");
    // 그래프에 요약이 없는 노드도 id 로 그린다
    expect(el.nodes.find((n) => n.data.id === "java:X#y")!.data.label).toBe("X#y");
  });
});

describe("라벨·위치", () => {
  it("메서드는 두 줄, 화면은 파일 이름", () => {
    expect(nodeLabel(nodes["java:C#m"], "java:C#m")).toBe("AccountController\n.balance");
    expect(nodeLabel(nodes["jsp:/a/balance.jsp"], "jsp:/a/balance.jsp")).toBe("balance.jsp");
  });
  it("파일:줄 을 나눈다", () => {
    expect(splitLocation("a/b.xml:47")).toEqual(["a/b.xml", 47]);
    expect(splitLocation("a/b.xml:47:3")).toEqual(["a/b.xml", 47]);
    expect(splitLocation("a/b.xml")).toEqual(["a/b.xml", 1]);
  });
  it("경로 id 에 엣지 키가 든다", () => {
    const ids = pathIds([hop("a", "CALLS", "b", "high")]);
    expect([...ids]).toEqual(["a", "b", "a|CALLS|b"]);
  });
});

describe("impactCsv", () => {
  it("BOM·따옴표 이스케이프·경로 요약", () => {
    const csv = impactCsv({
      target: "table:T",
      total: 1,
      truncated: false,
      nodes,
      hits: [{ ...nodes["java:C#m"], confidence: "low", candidate: true, path: [hop("java:C#m", "READS", "table:T", "high")] }],
    });
    expect(csv.startsWith("\uFEFF\"대상\"")).toBe(true);
    const row = csv.split("\r\n")[1];
    expect(row).toContain('"Y"');
    expect(row).toContain('"READS → TB_ACCOUNT (x:1)"');
  });
});
