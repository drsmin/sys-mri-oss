package io.github.drsmin.sysmri.lang.js;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class JsClientTest {

  private static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<JsAnalyzer.Parsed> p = new JsAnalyzer().pipeline();
    List<JsAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(p.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return p.link(parsed);
  }

  private static CodeNode node(LanguageAnalyzer.Result r, String id) {
    return r.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
  }

  @Test
  void Next_는_use_client_와_훅_쓴_파일만_브라우저_코드이고_비밀값과_반복_호출을_싣는다() {
    StringBuilder big = new StringBuilder("'use client'\nimport { useState } from 'react'\n");
    big.append("const stripeKey = 'sk_live_abcdefghijklmnop1234'\n");
    big.append("export default function Cart({ ids }) {\n  const [s] = useState(0)\n");
    big.append("  const key = process.env.NEXT_PUBLIC_STRIPE_SECRET_KEY\n");
    big.append("  ids.map(id => fetch(`/api/items/${id}`))\n");
    for (int i = 0; i < 310; i++) {
      big.append("  console.log(").append(i).append(")\n");
    }
    big.append("  return <div>{s}</div>\n}\n");
    var r =
        analyze(
            "package.json",
            "{\"dependencies\":{\"next\":\"15.1.0\",\"react\":\"19.0.0\"}}",
            "app/cart/Cart.tsx",
            big.toString(),
            "app/page.tsx",
            "const token = 'ghp_abcdefghijklmnopqrstuvwxyz0123'\n"
                + "export default async function Page() { return <div/> }\n");
    assertThat(node(r, "file:app/cart/Cart.tsx").attributes())
        .containsEntry("ui.client", "true")
        .containsKey("ui.secrets");
    assertThat(node(r, "file:app/cart/Cart.tsx").attributes().get("ui.secrets"))
        .contains("stripeKey=sk_l", "NEXT_PUBLIC_STRIPE_SECRET_KEY=(공개 환경 변수)");
    CodeNode cart = node(r, "js:app/cart/Cart#Cart");
    assertThat(cart.attributes())
        .containsEntry("ui.client", "true")
        .containsEntry("http.loop", "GET /api/items/{} @7 map");
    assertThat(Integer.parseInt(cart.attributes().get("ui.lines"))).isGreaterThan(300);
    // 서버 컴포넌트(app/ 기본)는 브라우저로 가지 않는다 — 비밀값이 있어도 ui.secrets 가 아니다
    assertThat(node(r, "file:app/page.tsx").attributes())
        .doesNotContainKey("ui.client")
        .doesNotContainKey("ui.secrets")
        .containsKey("js.secrets");
  }

  @Test
  void Vite_React_앱은_모든_파일이_브라우저_코드이고_Express_는_아니다() {
    var r =
        analyze(
            "web/package.json",
            "{\"dependencies\":{\"react\":\"18.2.0\",\"axios\":\"1\"}}",
            "web/src/api.ts",
            "import axios from 'axios'\nexport const load = () => axios.get('/api/x')\n",
            "server/package.json",
            "{\"dependencies\":{\"express\":\"4.19.2\"}}",
            "server/app.js",
            "const express = require('express')\nconst app = express()\n"
                + "app.get('/api/x', (req, res) => res.json([]))\n");
    assertThat(node(r, "file:web/src/api.ts").attributes()).containsEntry("ui.client", "true");
    assertThat(node(r, "file:server/app.js").attributes()).doesNotContainKey("ui.client");
  }
}
