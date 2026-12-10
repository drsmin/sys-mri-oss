import { describe, expect, it } from "vitest";
import type { VulnHit } from "../api";
import { joinTarget, scopeChoices, splitTarget } from "./VulnExceptions";

// 모듈 범위 예외(D-080): 대상 칸 끝 [모듈,…] 을 화면 칸 둘로 나누고 다시 합친다.
describe("예외 대상과 모듈 범위", () => {
  it("나누고 합치면 그대로다", () => {
    expect(splitTarget("npm:jquery@1.8.3[bank-batch,ops/tools]")).toEqual({
      coord: "npm:jquery@1.8.3",
      scope: "bank-batch,ops/tools",
    });
    expect(splitTarget("*")).toEqual({ coord: "*", scope: "" });
    expect(joinTarget("npm:jquery@1.8.3", " bank-batch , ops/tools ,")).toBe("npm:jquery@1.8.3[bank-batch,ops/tools]");
    expect(joinTarget("npm:jquery", "  ")).toBe("npm:jquery");
  });

  it("근거 위치에서 모듈과 그 파일 폴더를 고를 거리로 준다", () => {
    const h = { module: "bank-channel", location: "bank-channel/src/main/webapp/a.jsp:8" } as VulnHit;
    expect(scopeChoices(h)).toEqual(["bank-channel", "bank-channel/src/main/webapp"]);
    expect(scopeChoices({ module: "(루트)", location: "pom.xml:3" } as VulnHit)).toEqual(["."]);
  });
});
