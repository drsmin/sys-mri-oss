package io.github.drsmin.sysmri.lang.js;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class JsServerRoutesTest {

  private static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<JsAnalyzer.Parsed> p = new JsAnalyzer().pipeline();
    List<JsAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(p.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return p.link(parsed);
  }

  private static List<String> routes(LanguageAnalyzer.Result r) {
    return r.edges().stream()
        .filter(e -> e.kind() == EdgeKind.ROUTES_TO && e.from().startsWith("api:"))
        .map(e -> e.from() + " -> " + e.to())
        .toList();
  }

  private static CodeNode node(LanguageAnalyzer.Result r, String id) {
    return r.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
  }

  private static final String PKG = "{\"dependencies\":{\"express\":\"4.19.2\",\"pg\":\"8\"}}";

  @Test
  void Express_라우터를_붙인_접두까지_이어_API_진입점으로() {
    var r =
        analyze(
            "package.json",
            PKG,
            "src/app.js",
            "const express = require('express')\nconst app = express()\n"
                + "const users = require('./routes/users')\n"
                + "app.use(express.json())\napp.use('/api/users', users)\n"
                + "app.use('/api/items', require('./routes/items'))\n"
                + "app.get('/health', (req, res) => res.send('ok'))\n"
                + "module.exports = app\n",
            "src/routes/users.js",
            "const router = require('express').Router()\n"
                + "const ctrl = require('../controllers/users')\n"
                + "router.get('/', ctrl.list)\n"
                + "router.get('/:id', auth, async (req, res) => {\n"
                + "  const r = await pool.query('SELECT * FROM users WHERE id = $1', [req.params.id])\n"
                + "  res.json(r.rows[0])\n})\n"
                + "router.route('/:id/roles').get(ctrl.roles).post(ctrl.addRole)\n"
                + "module.exports = router\n",
            "src/routes/items.js",
            "import { Router } from 'express'\nconst r = Router()\n"
                + "r.post('/', asyncHandler(async (req, res) => { res.json({}) }))\n"
                + "export default r\n",
            "src/controllers/users.js",
            "exports.list = async (req, res) => res.json([])\n"
                + "exports.roles = (req, res) => res.json([])\n"
                + "exports.addRole = (req, res) => res.json({})\n");
    assertThat(routes(r))
        .contains(
            "api:/health -> js:src/app#GET /health",
            "api:/api/users -> js:src/controllers/users#list",
            "api:/api/users/{id} -> js:src/routes/users#GET /:id",
            "api:/api/users/{id}/roles#GET -> js:src/controllers/users#roles",
            "api:/api/users/{id}/roles#POST -> js:src/controllers/users#addRole",
            "api:/api/items -> js:src/routes/items#POST /");
    assertThat(node(r, "api:/api/users/{id}").attributes())
        .containsEntry("web.path", "/api/users/{id}")
        .containsEntry("http.verbs", "GET")
        .containsEntry("js.router", "express");
    assertThat(node(r, "js:src/routes/users#GET /:id").attributes())
        .containsEntry("js.handler", "true");
    assertThat(
            r.edges().stream()
                .filter(e -> e.kind() == EdgeKind.EXECUTES)
                .map(e -> e.from())
                .toList())
        .contains("js:src/routes/users#GET /:id")
        .doesNotContain("file:src/routes/users.js");
  }

  @Test
  void NestJS_컨트롤러와_전역_접두() {
    var r =
        analyze(
            "package.json",
            "{\"dependencies\":{\"@nestjs/core\":\"10.3.0\",\"@nestjs/common\":\"10.3.0\"}}",
            "src/main.ts",
            "async function bootstrap() {\n  const app = await NestFactory.create(AppModule)\n"
                + "  app.setGlobalPrefix('api')\n  await app.listen(3000)\n}\nbootstrap()\n",
            "src/cats/cats.controller.ts",
            "import { Controller, Get, Post, Param } from '@nestjs/common'\n"
                + "@Controller('cats')\nexport class CatsController {\n"
                + "  constructor(private readonly cats: CatsService) {}\n"
                + "  @Get()\n  findAll() { return this.cats.findAll() }\n"
                + "  @Get(':id')\n  @UseGuards(AuthGuard)\n"
                + "  async findOne(@Param('id') id: string): Promise<Cat> {\n"
                + "    return this.cats.findOne(id)\n  }\n"
                + "  @Post()\n  create(@Body() dto: CreateCatDto) { return this.cats.create(dto) }\n"
                + "}\n");
    assertThat(routes(r))
        .contains(
            "api:/api/cats#GET -> js:src/cats/cats.controller#CatsController.findAll",
            "api:/api/cats#POST -> js:src/cats/cats.controller#CatsController.create",
            "api:/api/cats/{id} -> js:src/cats/cats.controller#CatsController.findOne");
    assertThat(node(r, "api:/api/cats/{id}").attributes()).containsEntry("js.router", "nest");
  }

  @Test
  void 화면_쪽_HTTP_클라이언트_호출은_라우트가_아니다() {
    var r =
        analyze(
            "package.json",
            "{\"dependencies\":{\"react\":\"18.2.0\",\"axios\":\"1\"}}",
            "src/api.ts",
            "import axios from 'axios'\nconst api = axios.create({ baseURL: '/api' })\n"
                + "export const load = () => api.get('/users', { params: {} })\n"
                + "export const save = (u) => axios.post('/api/users', u)\n");
    assertThat(r.nodes().stream().filter(n -> n.kind() == NodeKind.ENTRYPOINT)).isEmpty();
  }

  @Test
  void Koa_라우터_prefix와_Fastify_register_prefix() {
    var r =
        analyze(
            "package.json",
            "{\"dependencies\":{\"koa\":\"2\",\"@koa/router\":\"12\",\"fastify\":\"4\"}}",
            "koa/routes.js",
            "const Router = require('@koa/router')\n"
                + "const router = new Router({ prefix: '/v1/orders' })\n"
                + "router.get('/:id', async (ctx) => { ctx.body = {} })\n"
                + "module.exports = router\n",
            "fast/server.ts",
            "import Fastify from 'fastify'\nimport { userRoutes } from './users'\n"
                + "const fastify = Fastify()\n"
                + "fastify.register(userRoutes, { prefix: '/v2' })\n",
            "fast/users.ts",
            "export async function userRoutes(app) {\n"
                + "  app.delete('/users/:id', async (req, reply) => { return {} })\n}\n");
    assertThat(routes(r))
        .contains(
            "api:/v1/orders/{id} -> js:koa/routes#GET /:id",
            "api:/v2/users/{id} -> js:fast/users#DELETE /users/:id");
  }
}
