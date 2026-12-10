import { describe, expect, it } from "vitest";
import { clean, defaultChoice, elapsed, idFrom, ID_PATTERN, progress, viewable, type LaunchJob } from "./launch";

describe("실행 화면(D-139)", () => {
  it("폴더 이름에서 서버와 같은 규칙으로 시스템 id 후보", () => {
    expect(idFrom("D:\\src\\bank-core\\")).toBe("bank-core");
    expect(idFrom("/home/a/여신 코어 v2")).toBe("v2");
    expect(idFrom("/home/a/여신")).toBe("system");
    expect(idFrom("/x/My App")).toBe("My-App");
    expect(ID_PATTERN.test(idFrom("/x/_a.b"))).toBe(true);
  });
  it("빈 칸은 보내지 않고, LLM 을 끄면 그 칸도 뺀다", () => {
    const c = { ...defaultChoice(), src: " /s ", criteria: "", llm: "", llmModel: "m", llmKey: "k" };
    expect(clean(c)).toEqual({ src: "/s", git: true, anonymize: false, compare: true, formats: ["pdf", "xlsx"], detail: "auto", sets: ["vulns", "sast", "privacy", "sql-tuning"] });
    expect(clean({ ...c, llm: "openai" })).toMatchObject({ llm: "openai", llmModel: "m", llmKey: "k" });
  });
  it("지난 선택을 기본으로 쓰되 키는 늘 비운다", () => {
    expect(defaultChoice({ formats: ["md"], llmKey: "secret" })).toMatchObject({ formats: ["md"], llmKey: "" });
  });
  it("진행 막대·시간·볼 수 있는가", () => {
    const job = {
      steps: [
        { key: "analyze", state: "done" },
        { key: "report-pdf", state: "running" },
        { key: "sast", state: "queued" },
        { key: "vulns", state: "warned" },
      ],
    } as unknown as LaunchJob;
    expect(progress(job)).toBe(50);
    expect(viewable(job)).toBe(true);
    expect(elapsed(83_000)).toBe("1분 23초");
    expect(elapsed(9_400)).toBe("9초");
  });
});
