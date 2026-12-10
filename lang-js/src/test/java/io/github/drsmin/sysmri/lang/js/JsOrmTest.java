package io.github.drsmin.sysmri.lang.js;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** TypeORM·Mongoose·Drizzle·Sequelize 모델과 조작 → 테이블 CRUD(D-113). */
class JsOrmTest {

  private static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<JsAnalyzer.Parsed> p = new JsAnalyzer().pipeline();
    List<JsAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(p.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return p.link(parsed);
  }

  /** {@code 함수 -> 테이블 CRUD} 를 정렬해서. */
  private static List<String> crud(LanguageAnalyzer.Result r) {
    TreeSet<String> out = new TreeSet<>();
    for (var e : r.edges()) {
      if (e.kind() != EdgeKind.EXECUTES) {
        continue;
      }
      for (var d : r.edges()) {
        if (d.from().equals(e.to())
            && (d.kind() == EdgeKind.READS || d.kind() == EdgeKind.WRITES)) {
          String fn = e.from().substring(e.from().indexOf('#') + 1);
          out.add(
              fn + " " + d.to().substring("table:".length()) + " " + d.attributes().get("crud"));
        }
      }
    }
    return List.copyOf(out);
  }

  private static List<String> tables(LanguageAnalyzer.Result r) {
    return r.nodes().stream()
        .filter(n -> n.kind() == NodeKind.TABLE)
        .map(n -> n.name() + "/" + n.attributes().get("js.orm.lib"))
        .sorted()
        .toList();
  }

  @Test
  void TypeORM_엔티티와_주입한_저장소_조작() {
    var r =
        analyze(
            "src/user/user.entity.ts",
            "import { Entity, Column } from 'typeorm';\n@Entity('user')\nexport class UserEntity {\n"
                + "  @Column() name: string;\n}\n",
            "src/article/comment.entity.ts",
            "import { Entity } from 'typeorm';\n@Entity()\nexport class ArticleComment {}\n",
            "src/user/user.service.ts",
            "import { InjectRepository } from '@nestjs/typeorm';\n"
                + "import { Repository, getRepository } from 'typeorm';\n"
                + "import { UserEntity } from './user.entity';\n"
                + "import { ArticleComment } from '../article/comment.entity';\n"
                + "@Injectable()\nexport class UserService {\n"
                + "  constructor(\n    @InjectRepository(UserEntity)\n"
                + "    private readonly userRepository: Repository<UserEntity>,\n"
                + "    private readonly comments: Repository<ArticleComment>\n  ) {}\n"
                + "  async findAll() { return await this.userRepository.find(); }\n"
                + "  async create(dto) {\n"
                + "    const qb = await getRepository(UserEntity).createQueryBuilder('user')"
                + ".where('x');\n"
                + "    const user = await qb.getOne();\n"
                + "    return this.userRepository.save(dto);\n  }\n"
                + "  async remove(id) { await this.comments.delete({ id }); }\n"
                + "  async tx(manager) { await manager.update(UserEntity, 1, {}); }\n"
                + "  local() { const xs = []; return xs.find(x => x); }\n"
                + "}\n");
    assertThat(tables(r)).containsExactly("ARTICLE_COMMENT/typeorm", "USER/typeorm");
    assertThat(crud(r))
        .containsExactly(
            "UserService.create USER CU",
            "UserService.create USER R",
            "UserService.findAll USER R",
            "UserService.remove ARTICLE_COMMENT D",
            "UserService.tx USER U");
  }

  @Test
  void Mongoose_모델과_Express_처리_함수() {
    var r =
        analyze(
            "package.json",
            "{\"dependencies\":{\"mongoose\":\"8\"}}",
            "backend/models/userModel.js",
            "import mongoose from 'mongoose'\nconst userSchema = mongoose.Schema({ name: String })\n"
                + "const User = mongoose.model('User', userSchema)\nexport default User\n",
            "backend/models/Category.js",
            "const mongoose = require('mongoose')\n"
                + "module.exports = mongoose.model('Category', new mongoose.Schema({}))\n",
            "backend/controllers/userController.js",
            "import User from '../models/userModel.js'\nconst Cat = require('../models/Category')\n"
                + "const getUsers = async (req, res) => {\n  const users = await User.find({})\n"
                + "  res.json(users)\n}\n"
                + "const updateUser = async (req, res) => {\n"
                + "  const user = await User.findById(req.params.id)\n  user.name = 'x'\n"
                + "  const updated = await user.save()\n}\n"
                + "const addCat = async (req, res) => {\n  const c = new Cat({ name: 'a' })\n"
                + "  await c.save()\n  await Cat.deleteMany({})\n}\n"
                + "export { getUsers, updateUser, addCat }\n");
    assertThat(tables(r)).containsExactly("CATEGORIES/mongoose", "USERS/mongoose");
    assertThat(crud(r))
        .containsExactly(
            "addCat CATEGORIES CU",
            "addCat CATEGORIES D",
            "getUsers USERS R",
            "updateUser USERS CU",
            "updateUser USERS R");
  }

  @Test
  void NestJS_Mongoose_스키마와_InjectModel() {
    var r =
        analyze(
            "src/cats/schemas/cat.schema.ts",
            "import { Prop, Schema, SchemaFactory } from '@nestjs/mongoose';\n"
                + "@Schema()\nexport class Cat { @Prop() name: string; }\n"
                + "export const CatSchema = SchemaFactory.createForClass(Cat);\n",
            "src/cats/cats.service.ts",
            "import { InjectModel } from '@nestjs/mongoose';\nimport { Model } from 'mongoose';\n"
                + "import { Cat, CatDocument } from './schemas/cat.schema';\n"
                + "export class CatsService {\n"
                + "  constructor(@InjectModel(Cat.name) private catModel: Model<CatDocument>) {}\n"
                + "  async create(dto) { const c = new this.catModel(dto); return c.save(); }\n"
                + "  async findAll() { return this.catModel.find().exec(); }\n}\n");
    assertThat(tables(r)).containsExactly("CATS/mongoose");
    assertThat(crud(r)).contains("CatsService.findAll CATS R");
  }

  @Test
  void Drizzle_테이블과_질의_빌더() {
    var r =
        analyze(
            "src/db/schema.ts",
            "import { pgTable, serial, text } from 'drizzle-orm/pg-core';\n"
                + "export const users = pgTable('users', { id: serial('id'), name: text('name') });\n"
                + "export const posts = pgTable('posts', { id: serial('id') });\n",
            "src/routes/users.ts",
            "import { db } from '../db';\nimport { users, posts } from '../db/schema';\n"
                + "export async function list() {\n"
                + "  return db.select().from(users).leftJoin(posts, eq(users.id, posts.id));\n}\n"
                + "export async function add(n) { await db.insert(users).values({ name: n }); }\n"
                + "export async function drop(id) { await db.delete(posts).where(eq(posts.id, id)); }\n"
                + "export async function rel() { return db.query.users.findMany(); }\n"
                + "export function arr(xs) { return Array.from(xs); }\n");
    assertThat(tables(r)).containsExactly("POSTS/drizzle", "USERS/drizzle");
    assertThat(crud(r))
        .containsExactly(
            "add USERS C", "drop POSTS D", "list POSTS R", "list USERS R", "rel USERS R");
  }

  @Test
  void Sequelize_define과_init() {
    var r =
        analyze(
            "package.json",
            "{\"dependencies\":{\"sequelize\":\"6\"}}",
            "models/user.js",
            "module.exports = (sequelize, DataTypes) => {\n"
                + "  const User = sequelize.define('User', { name: DataTypes.STRING }, {});\n"
                + "  return User;\n};\n",
            "models/order.ts",
            "import { Model } from 'sequelize';\nexport class Order extends Model {}\n"
                + "Order.init({}, { sequelize, tableName: 'tb_order' });\n",
            "routes/users.js",
            "const db = require('../models')\nconst { Order } = require('../models/order')\n"
                + "async function list(req, res) { res.json(await db.User.findAll()) }\n"
                + "async function buy(req, res) { await Order.create({}); await db.User.destroy({}) }\n"
                + "module.exports = { list, buy }\n");
    assertThat(tables(r)).containsExactly("TB_ORDER/sequelize", "USERS/sequelize");
    assertThat(crud(r)).containsExactly("buy TB_ORDER C", "buy USERS D", "list USERS R");
  }

  @Test
  void NestJS_생성자_주입_서비스_호출을_잇는다() {
    var r =
        analyze(
            "src/user/user.entity.ts",
            "import { Entity } from 'typeorm';\n@Entity('user')\nexport class UserEntity {}\n",
            "src/user/user.service.ts",
            "import { InjectRepository } from '@nestjs/typeorm';\n"
                + "import { UserEntity } from './user.entity';\n"
                + "export class UserService {\n"
                + "  constructor(@InjectRepository(UserEntity) private repo: Repository<UserEntity>) {}\n"
                + "  async findByEmail(email) { return this.repo.findOne({ email }); }\n}\n",
            "src/user/user.controller.ts",
            "import { Controller, Get } from '@nestjs/common';\n"
                + "import { UserService } from './user.service';\n"
                + "@Controller()\nexport class UserController {\n"
                + "  private readonly log: Logger;\n"
                + "  constructor(private readonly userService: UserService) {}\n"
                + "  @Get('user')\n  async findMe(email) { return this.userService.findByEmail(email); }\n}\n");
    var call =
        r.edges().stream()
            .filter(e -> e.kind() == EdgeKind.CALLS && e.from().endsWith("UserController.findMe"))
            .findFirst()
            .orElseThrow();
    assertThat(call.to()).endsWith("UserService.findByEmail");
    assertThat(call.attributes()).doesNotContainKey("confidence");
  }

  @Test
  void 기본_테이블_이름_규칙() {
    assertThat(JsOrmScan.snake("UserProfileEntity")).isEqualTo("user_profile_entity");
    assertThat(JsOrmScan.plural("Category")).isEqualTo("Categories");
    assertThat(JsOrmScan.plural("Box")).isEqualTo("Boxes");
    assertThat(JsOrmScan.plural("News")).isEqualTo("News");
    assertThat(JsOrmScan.plural("Person")).isEqualTo("People");
  }
}
