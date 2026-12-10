import { describe, expect, it } from "vitest";
import { anyRunning, filterRefs, looksLikeSha, type GitRef, type RevisionJob } from "./revisions";

// 브랜치 분석(D-130): 목록 거르기·작업이 도는지·커밋 해시 모양.
const refs: GitRef[] = [
  { kind: "branch", name: "main", sha: "a1b2c3d4e5", date: null, subject: "릴리스 준비" },
  { kind: "branch", name: "feature/loan-limit", sha: "ffee001122", date: null, subject: "한도 계산 바꿈" },
  { kind: "remote", name: "origin/main", sha: "a1b2c3d4e5", date: null, subject: "릴리스 준비" },
  { kind: "tag", name: "v1.0", sha: "0011223344", date: null, subject: "첫 판" },
];

describe("브랜치 목록 거르기", () => {
  it("종류와 글자(이름·제목·커밋 앞부분)로 거른다", () => {
    expect(filterRefs(refs, "", "").length).toBe(4);
    expect(filterRefs(refs, "branch", "").map((r) => r.name)).toEqual(["main", "feature/loan-limit"]);
    expect(filterRefs(refs, "", "LOAN").map((r) => r.name)).toEqual(["feature/loan-limit"]);
    expect(filterRefs(refs, "", "한도").map((r) => r.name)).toEqual(["feature/loan-limit"]);
    expect(filterRefs(refs, "", "0011").map((r) => r.name)).toEqual(["v1.0"]);
    expect(filterRefs(refs, "tag", "main")).toEqual([]);
  });
});

describe("작업 상태", () => {
  it("끝나지 않은 작업이 하나라도 있으면 돈다", () => {
    const j = (finished: boolean) => ({ finished }) as RevisionJob;
    expect(anyRunning(undefined)).toBe(false);
    expect(anyRunning([j(true)])).toBe(false);
    expect(anyRunning([j(true), j(false)])).toBe(true);
  });

  it("커밋은 16진 7자 이상만", () => {
    expect(looksLikeSha("a1b2c3d")).toBe(true);
    expect(looksLikeSha(" A1B2C3D4E5F6 ")).toBe(true);
    expect(looksLikeSha("a1b2c3")).toBe(false);
    expect(looksLikeSha("main")).toBe(false);
    expect(looksLikeSha("--upload-pack=x")).toBe(false);
  });
});
