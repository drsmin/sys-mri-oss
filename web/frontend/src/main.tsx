import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
// 폰트는 jar 안에 넣는다(폐쇄망, D-014) — 외부 폰트 서버를 부르지 않는다.
import "pretendard/dist/web/variable/pretendardvariable.css";
import { App } from "./App";
import "./i18n";
import { initTheme } from "./theme";
import "./styles.css";

initTheme();

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
