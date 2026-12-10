// 다크 모드(D-132): 고른 값(밝게·어둡게·시스템)을 localStorage 에, 실제 적용은 html[data-theme].
import { useEffect, useState } from "react";
export type ThemePref = "system" | "light" | "dark";
export type Theme = "light" | "dark";
const KEY = "sysmri.theme";
export const THEME_EVENT = "sysmri-theme";

export function themePref(): ThemePref {
  try {
    const v = localStorage.getItem(KEY);
    return v === "light" || v === "dark" ? v : "system";
  } catch {
    return "system";
  }
}

/** 시스템 설정을 따를 때는 브라우저의 prefers-color-scheme. */
export function resolveTheme(pref: ThemePref, systemDark: boolean): Theme {
  return pref === "system" ? (systemDark ? "dark" : "light") : pref;
}

const media = () => (typeof window !== "undefined" && window.matchMedia ? window.matchMedia("(prefers-color-scheme: dark)") : null);

export function currentTheme(): Theme {
  if (typeof document === "undefined") return "light";
  return document.documentElement.dataset.theme === "dark" ? "dark" : "light";
}

export function applyTheme() {
  if (typeof document === "undefined") return;
  document.documentElement.dataset.theme = resolveTheme(themePref(), media()?.matches ?? false);
  window.dispatchEvent(new Event(THEME_EVENT));
}

/** 시스템 → 밝게 → 어둡게 → 시스템 … */
export function nextPref(p: ThemePref): ThemePref {
  return p === "system" ? "light" : p === "light" ? "dark" : "system";
}

export function setThemePref(p: ThemePref) {
  if (p === "system") localStorage.removeItem(KEY);
  else localStorage.setItem(KEY, p);
  applyTheme();
}

/** 앱을 그리기 전에 한 번: 적용하고 시스템 설정이 바뀌면 따라간다. */
export function initTheme() {
  applyTheme();
  media()?.addEventListener?.("change", () => themePref() === "system" && applyTheme());
}

/** 다크 모드가 바뀌면 다시 그린다(글자색을 JS 로 정하는 화면만 쓴다). */
export function useTheme(): Theme {
  const [t, setT] = useState<Theme>(currentTheme());
  useEffect(() => {
    const on = () => setT(currentTheme());
    window.addEventListener(THEME_EVENT, on);
    return () => window.removeEventListener(THEME_EVENT, on);
  }, []);
  return t;
}
