import { describe, expect, it } from "vitest";
import { addDays, apiUrl } from "./api";

describe("apiUrl", () => {
  it("같은 이름 인자를 여러 번 붙이고 빈 값은 뺀다", () => {
    expect(apiUrl("impact-report/export", { change: ["column:TB_A.X", "tx:AC0101"], base: "", format: "xlsx" })).toBe(
      "api/impact-report/export?change=column%3ATB_A.X&change=tx%3AAC0101&format=xlsx",
    );
    expect(apiUrl("crud-matrix", {})).toBe("api/crud-matrix");
  });
});

describe("addDays", () => {
  it("달·해 넘김을 시간대와 무관하게 센다", () => {
    expect(addDays("2026-11-28", 90)).toBe("2027-02-26");
    expect(addDays("2026-12-31", 1)).toBe("2027-01-01");
  });
});
