import { defineConfig } from "vitest/config";
import react from "@vitejs/plugin-react";

// 개발 중에만: npm run dev → /api 는 sysmri serve --web (기본 7300) 로 넘긴다.
// 빌드물은 Gradle 이 jar 의 static/ 에 넣는다(D-014). 외부 CDN·폰트를 부르지 않는다(폐쇄망).
export default defineConfig({
  plugins: [react()],
  // elkjs 의 선택적 require("web-worker") 가 외부 import 로 남으면 화면이 뜨지 않는다 → 빈 모듈로 바꾼다.
  resolve: { alias: { "web-worker": "/src/web-worker-stub.ts" } },
  base: "./",
  build: { outDir: "dist", emptyOutDir: true, chunkSizeWarningLimit: 2000, sourcemap: false },
  server: { proxy: { "/api": "http://127.0.0.1:7300" } },
  test: { environment: "node", include: ["src/**/*.test.ts"] },
});
