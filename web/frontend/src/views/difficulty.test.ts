import { describe, expect, it } from "vitest";
import { heatColor, short } from "./Difficulty";

describe("heatColor", () => {
  it("0~100 을 옅은 색에서 짙은 색으로, 짙은 칸은 흰 글자로", () => {
    expect(heatColor(0).background).toBe("#eef5fe");
    expect(heatColor(100).background).toBe("#0f4a96");
    expect(heatColor(100).color).toBe("#ffffff");
    expect(heatColor(10).color).toBe("#1d2430");
    expect(heatColor(-5).background).toBe(heatColor(0).background);
  });
});

describe("short", () => {
  it("메서드는 클래스#메서드, 나머지는 접두만 뺀다", () => {
    expect(short("java:com.bank.a.AccountDao#select")).toBe("AccountDao#select");
    expect(short("table:TB_ACCOUNT")).toBe("TB_ACCOUNT");
    expect(short("jsp:/WEB-INF/jsp/a.jsp")).toBe("/WEB-INF/jsp/a.jsp");
  });
});
