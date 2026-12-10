// 화면 글자 한/영 전환(D-132). 한국어 원문이 열쇠다 — 영어 사전(en.ts)에 없으면 한국어 그대로 보인다.
// 바꾸면 다시 불러온다: 모듈 상수(탭 이름·라벨 표)까지 한 번에 바뀌고, 화면마다 문맥을 둘 필요가 없다.
import { EN } from "./en";

export type Lang = "ko" | "en";
const KEY = "sysmri.lang";

/** 고른 말(localStorage) → 없으면 브라우저 말(한국어가 아니면 영어). */
export function detectLang(stored: string | null, browser: readonly string[]): Lang {
  if (stored === "ko" || stored === "en") return stored;
  const first = (browser[0] ?? "ko").toLowerCase();
  return first.startsWith("ko") ? "ko" : "en";
}

function initial(): Lang {
  if (typeof document === "undefined") return "ko"; // 시험(node)은 한국어 원문 그대로
  try {
    const nav = typeof navigator !== "undefined" ? (navigator.languages?.length ? navigator.languages : [navigator.language]) : [];
    return detectLang(typeof localStorage !== "undefined" ? localStorage.getItem(KEY) : null, nav);
  } catch {
    return "ko";
  }
}

export const LANG: Lang = initial();
if (typeof document !== "undefined") document.documentElement.lang = LANG;

/** 말을 바꾸고 다시 불러온다. */
export function setLang(l: Lang) {
  localStorage.setItem(KEY, l);
  window.location.reload();
}

/** 한국어 원문 → 고른 말. {이름} 자리는 vars 로 채운다. */
export function tr(ko: string, vars?: Record<string, unknown>, lang: Lang = LANG): string {
  const s = lang === "en" ? EN[ko] ?? ko : ko;
  return vars ? s.replace(/\{(\w+)\}/g, (m, k: string) => (k in vars ? String(vars[k]) : m)) : s;
}

/** 서버와 주고받는 한국어 값(중요도 "높음"·확인 수준 "확정" 등) — 번역하지 않는다. 보일 때만 tr(값). */
export const ko = (s: string) => s;

/** 서버가 준 날짜·수 표기는 고른 말 형식으로. */
export const LOCALE = LANG === "en" ? "en-US" : "ko-KR";
