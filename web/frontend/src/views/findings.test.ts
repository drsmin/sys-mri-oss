import { describe, expect, it } from "vitest";
import { parse } from "../router";
import { FINDING_KINDS, findingKind, flatRows, ruleOptions } from "./Findings";

describe("분석 결과 소견 화면(D-131)", () => {
  it("여섯 종류가 모두 라우트로 열린다", () => {
    expect(FINDING_KINDS.map((k) => k.view)).toEqual(["sast", "privacy", "sql-tuning", "batch", "infra", "quality"]);
    for (const k of FINDING_KINDS) {
      const r = parse(`#/${k.view}?level=높음&certainty=추정`);
      expect(r.view).toBe(k.view);
      expect(findingKind(r.view)?.label).toBe(k.label);
      expect(r.params.get("certainty")).toBe("추정");
    }
    expect(findingKind("summary")).toBeUndefined();
  });

  it("규칙 고르개는 소견 제목을 붙이고 많은 순, 0건은 뺀다", () => {
    const opts = ruleOptions({
      byRule: { "sql.injection": 1, "path.traversal": 3, "cmd.exec": 0 },
      findings: [
        {
          rule: "path.traversal",
          title: "경로 조작",
          level: "높음",
          certainty: "추정",
        },
      ],
    });
    expect(opts).toEqual([
      { id: "path.traversal", label: "경로 조작", count: 3 },
      { id: "sql.injection", label: "sql.injection", count: 1 },
    ]);
  });

  it("덧붙는 표는 배열·객체를 글자로 편다", () => {
    expect(flatRows([{ job: "nightly", tables: ["A", "B"], at: { h: 2 }, n: 3, x: null }])).toEqual([
      { job: "nightly", tables: "A, B", at: '{"h":2}', n: "3", x: "" },
    ]);
    expect(flatRows(undefined)).toEqual([]);
  });

  it("범위 타일은 답에 키가 없어도 깨지지 않는다", () => {
    const empty = {
      total: 0,
      matched: 0,
      byLevel: {},
      byCertainty: {},
      byRule: {},
      findings: [],
      truncated: false,
    };
    for (const k of FINDING_KINDS) expect(k.scope(empty).label).toBeTruthy();
  });
});

describe("범위 칸 수 세기", () => {
  it("종류별 수 맵은 합과 나눔으로, 수는 그대로", async () => {
    const { countOf } = await import("./Findings");
    expect(countOf({ java: 84, js: 3 })).toEqual({ value: "87", parts: "java 84 · js 3" });
    expect(countOf(5)).toEqual({ value: "5" });
  });
});
