// 상단 한/영·다크 모드 전환(D-132). 로그인 칸에도 같은 것을 둔다.
import { useState } from "react";
import { LANG, setLang, tr } from "../i18n";
import { nextPref, setThemePref, themePref, type ThemePref } from "../theme";

const THEME_ICON: Record<ThemePref, string> = { system: "◐", light: "☀", dark: "☾" };
const THEME_LABEL: Record<ThemePref, string> = { system: tr("시스템 설정 따름"), light: tr("밝게"), dark: tr("어둡게") };

/** 말은 다시 불러오고(모듈 상수 라벨까지), 색은 바로 바뀐다. */
export function LangTheme() {
  const [pref, setPref] = useState<ThemePref>(themePref());
  const next = nextPref(pref);
  return (
    <span className="theme-lang">
      <button
        className="small"
        title={tr("화면 모드: {now} — 누르면 {next}", { now: THEME_LABEL[pref], next: THEME_LABEL[next] })}
        aria-label={tr("화면 모드")}
        onClick={() => {
          setThemePref(next);
          setPref(next);
        }}
      >
        {THEME_ICON[pref]}
      </button>
      <button
        className="small"
        lang={LANG === "ko" ? "en" : "ko"}
        title={LANG === "ko" ? "Switch to English" : "한국어로 바꾸기"}
        onClick={() => setLang(LANG === "ko" ? "en" : "ko")}
      >
        {LANG === "ko" ? "EN" : "한"}
      </button>
    </span>
  );
}
