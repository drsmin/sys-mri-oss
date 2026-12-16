// 화면 글자 한/영(D-132): 모든 tr("…") 열쇠가 영어 사전에 있고, tr 밖에 한글 글자가 남지 않았는지 소스를 훑어 본다.
import ts from "typescript";
import { describe, expect, it } from "vitest";
import { EN } from "./en";
import { detectLang, tr } from "./i18n";

const H = /[가-힣]/;
/** 소스 원문(vite 가 글자 그대로 읽어 준다). */
const SOURCES = import.meta.glob<string>(["./**/*.ts", "./**/*.tsx", "!./**/*.test.ts", "!./**/*.d.ts", "!./en.ts", "!./en-later.ts", "!./i18n.ts"], {
  query: "?raw",
  import: "default",
  eager: true,
});
/** 서버 값과 견주는 한글, 늘 한국어로 보일 "한국어로 바꾸기" 단추 — 파일:문자열. */
const ALLOWED = new Set(["components/LangTheme.tsx:한국어로 바꾸기", "components/LangTheme.tsx:한", "views/Review.tsx:미분류", "views/Summary.tsx:같음", "views/VulnExceptions.tsx:(루트)"]);

function scan() {
  const keys: string[] = [];
  const stray: string[] = [];
  for (const [f, text] of Object.entries(SOURCES)) {
    const rel = f.replace(/^\.\//, "");
    const sf = ts.createSourceFile(f, text, ts.ScriptTarget.Latest, true, f.endsWith("x") ? ts.ScriptKind.TSX : ts.ScriptKind.TS);
    const visit = (n: ts.Node): void => {
      if (ts.isLiteralTypeNode(n) || ts.isImportDeclaration(n)) return;
      if (ts.isCallExpression(n) && ts.isIdentifier(n.expression) && (n.expression.text === "tr" || n.expression.text === "ko")) {
        const a = n.arguments[0];
        if (a && (ts.isStringLiteral(a) || ts.isNoSubstitutionTemplateLiteral(a))) keys.push(a.text);
        n.arguments.slice(1).forEach(visit);
        return;
      }
      if ((ts.isStringLiteral(n) || ts.isNoSubstitutionTemplateLiteral(n) || ts.isJsxText(n)) && H.test(n.text)) {
        if (!ALLOWED.has(`${rel}:${n.text}`)) stray.push(`${rel}: ${n.text.trim()}`);
      }
      if (ts.isTemplateExpression(n) && H.test(n.head.text + n.templateSpans.map((s) => s.literal.text).join(""))) stray.push(`${rel}: 템플릿 ${n.getText(sf)}`);
      ts.forEachChild(n, visit);
    };
    visit(sf);
  }
  return { keys, stray };
}

describe("화면 글자 한/영", () => {
  const { keys, stray } = scan();
  it("tr 밖에 한글 글자가 남지 않는다", () => expect(stray).toEqual([]));
  it("모든 열쇠가 영어 사전에 있다", () => expect([...new Set(keys)].filter((k) => !(k in EN))).toEqual([]));
  it("영어 판은 자리 {이름} 을 원문과 같게 둔다", () => {
    const holes = (s: string) => (s.match(/\{\w+\}/g) ?? []).sort().join(",");
    expect(Object.entries(EN).filter(([k, v]) => holes(k) !== holes(v)).map(([k]) => k)).toEqual([]);
  });
  it("영어 판에 한글이 남지 않는다", () => expect(Object.entries(EN).filter(([, v]) => H.test(v)).map(([k]) => k)).toEqual([]));
  it("고른 말 → 브라우저 말 순으로 정한다", () => {
    expect(detectLang("en", ["ko-KR"])).toBe("en");
    expect(detectLang(null, ["ko-KR", "en"])).toBe("ko");
    expect(detectLang(null, ["en-US"])).toBe("en");
    expect(detectLang("x", [])).toBe("ko");
  });
  it("자리를 채우고 사전에 없으면 원문", () => {
    expect(tr("소견 {n}건", { n: 3 }, "ko")).toBe("소견 3건");
    expect(tr("사전에 없는 말", undefined, "en")).toBe("사전에 없는 말");
  });
});
