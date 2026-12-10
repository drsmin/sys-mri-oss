package io.github.drsmin.sysmri.lang.python;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;

class PythonAnalyzerTest {

  private static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<PythonAnalyzer.Parsed> p = new PythonAnalyzer().pipeline();
    List<PythonAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(p.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return p.link(parsed);
  }

  private static List<String> edges(LanguageAnalyzer.Result r, EdgeKind kind) {
    return r.edges().stream()
        .filter(e -> e.kind() == kind)
        .map(e -> e.from() + " -> " + e.to())
        .toList();
  }

  private static CodeNode node(LanguageAnalyzer.Result r, String id) {
    return r.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
  }

  private static CodeEdge edge(LanguageAnalyzer.Result r, String from, String to) {
    return r.edges().stream()
        .filter(e -> e.from().equals(from) && e.to().equals(to))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void ServiceLoader_로_찾히고_py와_의존성_파일을_맡는다() {
    boolean found =
        ServiceLoader.load(LanguageAnalyzer.class).stream()
            .anyMatch(p -> p.type() == PythonAnalyzer.class);
    assertThat(found).isTrue();
    PythonAnalyzer a = new PythonAnalyzer();
    assertThat(a.supports(Path.of("app/views.py"))).isTrue();
    assertThat(a.supports(Path.of("requirements-dev.txt"))).isTrue();
    assertThat(a.supports(Path.of("pyproject.toml"))).isTrue();
    assertThat(a.supports(Path.of("venv/lib/site-packages/x.py"))).isFalse();
    assertThat(a.supports(Path.of("README.md"))).isFalse();
  }

  @Test
  void Flask_블루프린트_라우트와_SQL을_잇는다() {
    var r =
        analyze(
            "flaskr/__init__.py",
            """
            from flask import Flask

            def create_app():
                app = Flask(__name__)
                from . import blog
                app.register_blueprint(blog.bp)
                return app
            """,
            "flaskr/db.py",
            """
            def get_db():
                return connect()
            """,
            "flaskr/blog.py",
            """
            from flask import Blueprint
            from flaskr.db import get_db

            bp = Blueprint("blog", __name__, url_prefix="/blog")

            @bp.route("/<int:id>/update", methods=("GET", "POST"))
            def update(id):
                db = get_db()
                for tag in tags:
                    db.execute(
                        "UPDATE post SET title = ?, body = ?"
                        " WHERE id = ?", (title, body, id)
                    )
                post = get_db().execute(
                    f"SELECT p.id, title FROM post p JOIN user u ON p.author_id = u.id WHERE p.id = {id}"
                ).fetchone()
                return post
            """);
    String fn = "python:flaskr.blog#update";
    assertThat(edges(r, EdgeKind.ROUTES_TO)).contains("api:/blog/<int:id>/update -> " + fn);
    CodeNode entry = node(r, "api:/blog/<int:id>/update");
    assertThat(entry.attributes())
        .containsEntry("http.verbs", "GET,POST")
        .containsEntry("entry.type", "api");
    assertThat(edges(r, EdgeKind.CALLS)).contains(fn + " -> python:flaskr.db#get_db");
    assertThat(node(r, fn).attributes()).containsEntry("py.handler", "true");

    List<String> exec = edges(r, EdgeKind.EXECUTES);
    assertThat(exec).hasSize(2);
    CodeEdge update = edge(r, fn, "sql:flaskr.blog#update@10");
    assertThat(update.attributes()).containsEntry("loop", "flaskr/blog.py:9");
    assertThat(edges(r, EdgeKind.WRITES)).contains("sql:flaskr.blog#update@10 -> table:POST");
    CodeNode select = node(r, "sql:flaskr.blog#update@14");
    assertThat(select.attributes())
        .containsEntry("sql.type", "SELECT")
        .containsEntry("sql.dynamic", "1");
    assertThat(edges(r, EdgeKind.READS))
        .contains(
            "sql:flaskr.blog#update@14 -> table:POST", "sql:flaskr.blog#update@14 -> table:USER");
  }

  @Test
  void 타입_주석과_self_속성으로_메서드_호출을_잇는다() {
    var r =
        analyze(
            "app/repo.py",
            """
            USER_SQL = \"\"\"
                SELECT id, name FROM users WHERE id = %(id)s
            \"\"\"

            class UserRepository:
                def find(self, uid):
                    return self.conn.execute(USER_SQL, {"id": uid})
            """,
            "app/service.py",
            """
            from app.repo import UserRepository

            class UserService:
                def __init__(self, repo: UserRepository):
                    self.repo = repo

                def get(self, uid):
                    return self._load(uid)

                def _load(self, uid):
                    return self.repo.find(uid)
            """,
            "app/main.py",
            """
            from fastapi import APIRouter, Depends
            from app.service import UserService

            router = APIRouter(prefix="/users")

            @router.get("/{uid}")
            def read_user(uid: int, svc: UserService = Depends()):
                return svc.get(uid)
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .contains("api:/users/{uid} -> python:app.main#read_user");
    assertThat(edges(r, EdgeKind.CALLS))
        .contains(
            "python:app.main#read_user -> python:app.service.UserService#get",
            "python:app.service.UserService#get -> python:app.service.UserService#_load",
            "python:app.service.UserService#_load -> python:app.repo.UserRepository#find");
    assertThat(
            edge(r, "python:app.service.UserService#_load", "python:app.repo.UserRepository#find")
                .attributes())
        .containsEntry("confidence", "medium");
    assertThat(edges(r, EdgeKind.EXECUTES))
        .contains("python:app.repo.UserRepository#find -> sql:app.repo.USER_SQL");
    assertThat(edges(r, EdgeKind.READS)).contains("sql:app.repo.USER_SQL -> table:USERS");
  }

  @Test
  void Django_urls_include를_따라_접두를_잇고_클래스_뷰는_메서드마다() {
    var r =
        analyze(
            "mysite/settings.py",
            "ROOT_URLCONF = 'mysite.urls'\n",
            "mysite/__init__.py",
            "",
            "mysite/urls.py",
            """
            from django.urls import include, path
            urlpatterns = [
                path("polls/", include("polls.urls")),
            ]
            """,
            "polls/__init__.py",
            "",
            "polls/urls.py",
            """
            from django.urls import path
            from . import views
            urlpatterns = [
                path("", views.index, name="index"),
                path("<int:pk>/", views.DetailView.as_view(), name="detail"),
            ]
            """,
            "polls/views.py",
            """
            from django.views import generic

            def index(request):
                return render(request)

            class DetailView(generic.View):
                def get(self, request, pk):
                    return self.helper()

                def helper(self):
                    pass

                class Meta:
                    db_table = "polls_question"
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .contains(
            "api:/polls/ -> python:polls.views#index",
            "api:/polls/<int:pk>/ -> python:polls.views.DetailView#get");
    assertThat(edges(r, EdgeKind.CALLS))
        .contains("python:polls.views.DetailView#get -> python:polls.views.DetailView#helper");
    assertThat(node(r, "table:POLLS_QUESTION").attributes()).containsEntry("table.kind", "orm");
  }

  @Test
  void 메인_블록과_관리_명령은_배치_진입점() {
    var r =
        analyze(
            "jobs/nightly.py",
            """
            def run():
                pass

            if __name__ == "__main__":
                run()
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .contains("batch:jobs.nightly -> python:jobs.nightly#__main__");
    assertThat(edges(r, EdgeKind.CALLS))
        .contains("python:jobs.nightly#__main__ -> python:jobs.nightly#run");
  }

  @Test
  void 의존성_파일에서_PyPI_좌표와_고정_버전을_읽는다() {
    var r =
        analyze(
            "requirements.txt",
            "Django==3.2.10\nrequests>=2.0  # http\n-r base.txt\n",
            "pyproject.toml",
            """
            [project]
            requires-python = ">=3.8"
            dependencies = [
              "SQLAlchemy==1.3.24",
              "python_dateutil",
            ]
            """);
    List<CodeNode> stack =
        r.nodes().stream()
            .filter(n -> n.kind() == NodeKind.CONTAINER && n.id().contains(":stack:"))
            .toList();
    assertThat(stack)
        .extracting(CodeNode::name)
        .contains(
            "Django 3.2.10", "requests", "Python 3.8", "SQLAlchemy 1.3.24", "python-dateutil");
    assertThat(
            stack.stream()
                .filter(n -> n.name().equals("Django 3.2.10"))
                .findFirst()
                .orElseThrow()
                .attributes())
        .containsEntry("stack.coord", "PyPI:django")
        .containsEntry("stack.category", "FRAMEWORK");
  }

  @Test
  void 파이썬2_문법이면_문법_수준_2x() {
    var r = analyze("old.py", "def f():\n    print \"hi\"\n");
    assertThat(r.nodes()).extracting(CodeNode::name).contains("Python 문법 수준 2.x");
  }

  @Test
  void ORM_조작을_모델_테이블의_CRUD로_잇고_설정_상수_접두를_푼다() {
    var r =
        analyze(
            "app/__init__.py",
            "",
            "app/config.py",
            """
            class Settings:
                API_V1_STR: str = "/api/v1"

            settings = Settings()
            """,
            "app/models.py",
            """
            class Item(SQLModel, table=True):
                id: int
            """,
            "app/main.py",
            """
            from fastapi import FastAPI, APIRouter
            from sqlmodel import select
            from app.config import settings
            from app.models import Item

            app = FastAPI()
            router = APIRouter(prefix="/items")

            @router.put("/{id}")
            def update_item(session: SessionDep, id: int):
                item = session.get(Item, id)
                session.add(item)
                return session.exec(select(Item)).all()

            @router.post("/")
            def create_item(session: SessionDep):
                item = Item.model_validate({})
                session.add(item)

            app.include_router(router, prefix=settings.API_V1_STR)
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .contains(
            "api:/api/v1/items/{id} -> python:app.main#update_item",
            "api:/api/v1/items/ -> python:app.main#create_item");
    List<String> crud =
        r.edges().stream()
            .filter(e -> e.to().equals("table:ITEM"))
            .map(e -> e.from().substring(e.from().indexOf('#')) + " " + e.attributes().get("crud"))
            .sorted()
            .toList();
    assertThat(crud)
        .containsExactly(
            "#create_item@18:Item C",
            "#update_item@11:Item R",
            "#update_item@12:Item U",
            "#update_item@13:Item R");
    assertThat(node(r, "orm:app.main#update_item@13:Item").attributes())
        .containsEntry("sql.type", "ORM");
  }

  @Test
  void 괄호_없는_except_여러_개는_3_14_문법이고_파이썬2가_아니다() {
    var r = analyze("new.py", "try:\n    f()\nexcept ValueError, TypeError:\n    pass\n");
    assertThat(r.nodes()).extracting(CodeNode::name).contains("Python 문법 수준 3.14");
  }
}
