import { describe, expect, it } from "vitest";
import { fpRows, groupBars, won } from "./Size";
import { byName, noHistory, riskOrder, type ContribAnswer, type ContribUnit } from "./Contrib";
import { presets, setAlias, sortPeople } from "./ContribPeople";

const unit = (name: string, busFactor: number, lines: number): ContribUnit => ({
  kind: "group",
  name,
  files: 1,
  lines,
  knownLines: lines,
  owners: [],
  people: busFactor,
  busFactor,
  activeShare: 1,
  recentCommits: 0,
  lastChange: "2026-12-01",
  writes: false,
});

describe("시스템 규모 화면", () => {
  it("원가는 억·만 원으로 읽힌다", () => {
    expect(won(865_060_000)).toBe("8.7억 원");
    expect(won(36_470_000)).toBe("3,647만 원");
    expect(won(500)).toBe("500원");
  });

  it("기능점수 행은 수 × 가중치, 가중치가 없으면 점수를 비운다", () => {
    const rows = fpRows({ EI: 4, EQ: 2, ILF: 1, weights: { EI: 4.0, EQ: 3.9, ILF: 7.5, EIF: 5.4 } } as never);
    expect(rows.map((r) => r.type)).toEqual(["ILF", "EIF", "EI", "EO", "EQ"]);
    expect(rows.find((r) => r.type === "EI")?.points).toBe(16);
    expect(rows.find((r) => r.type === "EIF")?.points).toBe(0);
    expect(fpRows({ EI: 4 } as never).find((r) => r.type === "EI")?.points).toBeUndefined();
  });

  it("묶음 막대는 큰 것부터, 0 은 뺀다", () => {
    const b = groupBars({ 설정: 0, 코드: 300, 화면: 100 });
    expect(b.map((x) => x.key)).toEqual(["코드", "화면"]);
    expect(b[0].pct).toBe(75);
  });
});

describe("기여도·담당 화면", () => {
  it("버스 팩터 낮은 것부터, 같으면 줄 많은 것, 주인 모름(0)은 맨 뒤", () => {
    const order = riskOrder([unit("c", 3, 10), unit("unknown", 0, 999), unit("a", 1, 5), unit("b", 1, 50)]);
    expect(order.map((u) => u.name)).toEqual(["b", "a", "c", "unknown"]);
  });

  it("사람 표는 순위가 아니라 활동 중 먼저 이름순", () => {
    const p = byName([
      { name: "하", active: true },
      { name: "가", active: false },
      { name: "나", active: true },
    ]);
    expect(p.map((x) => x.name)).toEqual(["나", "하", "가"]);
  });

  it("이력 없이 띄운 서버는 안내를 보인다", () => {
    expect(noHistory({ summary: { commits: 0 }, people: [] } as unknown as ContribAnswer)).toBe(true);
    expect(noHistory({ summary: { commits: 3 }, people: [{}] } as unknown as ContribAnswer)).toBe(false);
  });
});

describe("사람별 기여 요약(D-138)", () => {
  const p = (name: string, commits: number, survival: number | null) => ({
    name, identities: 1, active: true, commits, added: 10, deleted: 0, files: 1, days: 1, first: "", last: "",
    survived: 0, survival, ownedLines: 0, share: 0, testShare: null, modules: [], groups: [], transactions: 0, bulkCommits: 0, merges: 0,
  });
  it("숫자 열은 큰 것부터, 같으면 이름순, 빈 비율은 맨 뒤", () => {
    const rows = [p("나", 3, 0.5), p("가", 3, null), p("다", 9, 1)];
    expect(sortPeople(rows, "commits", true).map((r) => r.name)).toEqual(["다", "가", "나"]);
    expect(sortPeople(rows, "survival", true).map((r) => r.name)).toEqual(["다", "나", "가"]);
    expect(sortPeople(rows, "name", false).map((r) => r.name)).toEqual(["가", "나", "다"]);
  });
  it("별칭 줄은 같은 별칭이면 바꾸고 대표가 비면 뺀다", () => {
    let t = setAlias("", "kim@old", "Kim");
    t = setAlias(t, "KIM@old", "Kim Chul");
    expect(t).toBe("KIM@old = Kim Chul");
    expect(setAlias(t + "\nlee = Lee", "kim@old", "")).toBe("lee = Lee");
  });
  it("기간 고르기는 이력 마지막 날 기준", () => {
    const ps = presets("2026-12-08");
    expect(ps[1]).toMatchObject({ from: "2026-01-01", to: "2026-12-08" });
    expect(ps[2]).toMatchObject({ from: "2025-01-01", to: "2025-12-31" });
    expect(ps[3]).toMatchObject({ from: "2026-06-09", to: "2026-12-08" });
    expect(presets("")).toHaveLength(1);
  });
});
