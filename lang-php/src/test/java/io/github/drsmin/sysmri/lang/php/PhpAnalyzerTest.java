package io.github.drsmin.sysmri.lang.php;

import static org.assertj.core.api.Assertions.assertThat;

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

class PhpAnalyzerTest {

  static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<PhpAnalyzer.Parsed> p = new PhpAnalyzer().pipeline();
    List<PhpAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(p.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return p.link(parsed);
  }

  static List<String> edges(LanguageAnalyzer.Result r, EdgeKind kind) {
    return r.edges().stream()
        .filter(e -> e.kind() == kind)
        .map(e -> e.from() + " -> " + e.to())
        .toList();
  }

  static CodeNode node(LanguageAnalyzer.Result r, String id) {
    return r.nodes().stream()
        .filter(n -> n.id().equals(id))
        .findFirst()
        .orElseThrow(() -> new AssertionError(id + " 없음: " + ids(r)));
  }

  static List<String> ids(LanguageAnalyzer.Result r) {
    return r.nodes().stream().map(CodeNode::id).toList();
  }

  @Test
  void ServiceLoader_로_찾히고_php와_composer_파일을_맡는다() {
    boolean found =
        ServiceLoader.load(LanguageAnalyzer.class).stream()
            .anyMatch(p -> p.type() == PhpAnalyzer.class);
    assertThat(found).isTrue();
    PhpAnalyzer a = new PhpAnalyzer();
    assertThat(a.supports(Path.of("app/Http/Controllers/UserController.php"))).isTrue();
    assertThat(a.supports(Path.of("composer.lock"))).isTrue();
    assertThat(a.supports(Path.of("vendor/laravel/framework/src/X.php"))).isFalse();
    assertThat(a.supports(Path.of("tests/Feature/UserTest.php"))).isFalse();
    assertThat(a.supports(Path.of("README.md"))).isFalse();
  }

  @Test
  void Laravel_라우트_묶음_접두와_문자열_액션_resource_를_컨트롤러에_잇는다() {
    var r =
        analyze(
            "routes/api.php",
            """
            <?php
            use App\\Http\\Controllers\\TagController;
            Route::group(['namespace' => 'Api'], function () {
                Route::post('users/login', 'AuthController@login');
                Route::prefix('v2')->group(function () {
                    Route::get('tags', [TagController::class, 'index']);
                });
                Route::resource('articles', 'ArticleController', ['except' => ['create', 'edit']]);
            });
            """,
            "app/Http/Controllers/Api/AuthController.php",
            """
            <?php
            namespace App\\Http\\Controllers\\Api;
            class AuthController { public function login() { return 1; } }
            """,
            "app/Http/Controllers/Api/ArticleController.php",
            """
            <?php
            namespace App\\Http\\Controllers\\Api;
            class ArticleController {
                public function index() {}
                public function store() {}
                public function create() {}
                public function destroy() {}
            }
            """,
            "app/Http/Controllers/TagController.php",
            """
            <?php
            namespace App\\Http\\Controllers;
            class TagController { public function index() {} }
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .contains(
            "api:/api/users/login -> php:App\\Http\\Controllers\\Api\\AuthController#login",
            "api:/api/v2/tags -> php:App\\Http\\Controllers\\TagController#index",
            "api:/api/articles#GET:index -> php:App\\Http\\Controllers\\Api\\ArticleController#index",
            "api:/api/articles/{id} -> php:App\\Http\\Controllers\\Api\\ArticleController#destroy")
        .noneMatch(e -> e.endsWith("#create"));
    assertThat(node(r, "api:/api/users/login").attributes())
        .containsEntry("entry.type", "api")
        .containsEntry("http.verbs", "POST");
    assertThat(node(r, "php:App\\Http\\Controllers\\Api\\AuthController#login").attributes())
        .containsEntry("php.handler", "true");
  }

  @Test
  void 생성자_승격_주입_서비스와_Eloquent_DB_파사드를_테이블까지_잇는다() {
    var r =
        analyze(
            "routes/web.php",
            """
            <?php
            use App\\Http\\Controllers\\OrderController;
            Route::post('/orders', [OrderController::class, 'store']);
            """,
            "app/Http/Controllers/OrderController.php",
            """
            <?php
            namespace App\\Http\\Controllers;
            use App\\Services\\OrderService;
            class OrderController {
                public function __construct(private OrderService $orders) {}
                public function store() { return $this->orders->place(1); }
            }
            """,
            "app/Services/OrderService.php",
            """
            <?php
            namespace App\\Services;
            use App\\Models\\Order;
            use Illuminate\\Support\\Facades\\DB;
            class OrderService {
                public function place(int $userId) {
                    $order = Order::create(['user_id' => $userId]);
                    DB::table('order_logs')->insert(['id' => $order->id]);
                    $rows = DB::select("SELECT * FROM stock WHERE user_id = ?", [$userId]);
                    foreach ($rows as $row) { $order->items()->create([]); }
                    return $order;
                }
            }
            """,
            "app/Models/Order.php",
            """
            <?php
            namespace App\\Models;
            use Illuminate\\Database\\Eloquent\\Model;
            class Order extends Model {
                protected $table = 'tb_order';
                public function items() { return $this->hasMany(OrderItem::class); }
            }
            """,
            "app/Models/OrderItem.php",
            """
            <?php
            namespace App\\Models;
            use Illuminate\\Database\\Eloquent\\Model;
            class OrderItem extends Model {}
            """);
    String svc = "php:App\\Services\\OrderService#place";
    assertThat(edges(r, EdgeKind.CALLS))
        .contains("php:App\\Http\\Controllers\\OrderController#store -> " + svc);
    assertThat(edges(r, EdgeKind.WRITES))
        .contains(
            "orm:App\\Services\\OrderService#place@7:Order -> table:TB_ORDER",
            "orm:App\\Services\\OrderService#place@8:ORDER_LOGS -> table:ORDER_LOGS",
            "orm:App\\Services\\OrderService#place@10:OrderItem -> table:ORDER_ITEMS");
    assertThat(edges(r, EdgeKind.READS))
        .contains("sql:App\\Services\\OrderService#place@9 -> table:STOCK");
    var loop =
        r.edges().stream()
            .filter(e -> e.kind() == EdgeKind.EXECUTES && e.to().endsWith("@10:OrderItem"))
            .findFirst()
            .orElseThrow();
    assertThat(loop.attributes()).containsKey("loop");
  }

  @Test
  void Symfony_속성_라우트와_Doctrine_리포지토리_persist를_잇는다() {
    var r =
        analyze(
            "src/Controller/PostController.php",
            """
            <?php
            namespace App\\Controller;
            use App\\Entity\\Post;
            use App\\Repository\\PostRepository;
            use Doctrine\\ORM\\EntityManagerInterface;
            use Symfony\\Component\\Routing\\Attribute\\Route;
            #[Route('/blog')]
            final class PostController {
                #[Route('/', name: 'blog_index', methods: ['GET'])]
                public function index(PostRepository $posts): array { return $posts->findLatest(); }
                #[Route('/new', methods: ['POST'])]
                public function create(EntityManagerInterface $em): void {
                    $post = new Post();
                    $em->persist($post);
                    $em->flush();
                }
                /**
                 * @Route("/old/{id}", methods={"GET"})
                 */
                public function old(PostRepository $posts) { return $posts->find(1); }
            }
            """,
            "src/Repository/PostRepository.php",
            """
            <?php
            namespace App\\Repository;
            use App\\Entity\\Post;
            use Doctrine\\Bundle\\DoctrineBundle\\Repository\\ServiceEntityRepository;
            class PostRepository extends ServiceEntityRepository {
                public function __construct(ManagerRegistry $registry) { parent::__construct($registry, Post::class); }
                public function findLatest(): array { return $this->createQueryBuilder('p')->getQuery()->getResult(); }
            }
            """,
            "src/Entity/Post.php",
            """
            <?php
            namespace App\\Entity;
            use Doctrine\\ORM\\Mapping as ORM;
            #[ORM\\Entity(repositoryClass: PostRepository::class)]
            #[ORM\\Table(name: 'symfony_demo_post')]
            class Post {}
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .contains(
            "api:/blog -> php:App\\Controller\\PostController#index",
            "api:/blog/new -> php:App\\Controller\\PostController#create",
            "api:/blog/old/{id} -> php:App\\Controller\\PostController#old");
    assertThat(node(r, "api:/blog").attributes()).containsEntry("http.verbs", "GET");
    assertThat(edges(r, EdgeKind.CALLS))
        .contains(
            "php:App\\Controller\\PostController#index -> php:App\\Repository\\PostRepository#findLatest");
    assertThat(edges(r, EdgeKind.READS))
        .contains(
            "orm:App\\Repository\\PostRepository#findLatest@7:Post -> table:SYMFONY_DEMO_POST",
            "orm:App\\Controller\\PostController#old@20:Post -> table:SYMFONY_DEMO_POST");
    assertThat(edges(r, EdgeKind.WRITES))
        .contains("orm:App\\Controller\\PostController#create@14:Post -> table:SYMFONY_DEMO_POST");
  }

  @Test
  void 관례_라우팅_컨트롤러와_PDO_prepare_변수_SQL() {
    var r =
        analyze(
            "application/Controller/SongsController.php",
            """
            <?php
            namespace Mini\\Controller;
            use Mini\\Model\\Song;
            class SongsController {
                public function index() { $song = new Song(); $songs = $song->getAllSongs(); }
            }
            """,
            "application/Model/Song.php",
            """
            <?php
            namespace Mini\\Model;
            class Song {
                public $db;
                public function getAllSongs() {
                    $sql = "SELECT id, artist FROM song";
                    $sql .= " WHERE id > 0";
                    $query = $this->db->prepare($sql);
                    $query->execute();
                    return $query->fetchAll();
                }
            }
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .contains("api:/songs/index -> php:Mini\\Controller\\SongsController#index");
    assertThat(edges(r, EdgeKind.CALLS))
        .contains(
            "php:Mini\\Controller\\SongsController#index -> php:Mini\\Model\\Song#getAllSongs");
    CodeNode q = node(r, "sql:Mini\\Model\\Song#getAllSongs@8");
    assertThat(q.attributes())
        .containsEntry("text.sql", "SELECT id, artist FROM song WHERE id > 0")
        .doesNotContainKey("sql.dynamic");
    assertThat(edges(r, EdgeKind.READS))
        .contains("sql:Mini\\Model\\Song#getAllSongs@8 -> table:SONG");
  }

  @Test
  void 옛_스크립트_페이지는_파일이_진입점이고_입력을_이은_SQL은_보안_소견() {
    var r =
        analyze(
            "board/view.php",
            """
            <html><body>
            <?php
            $id = $_GET['id'];
            $res = mysqli_query($conn, "SELECT * FROM board WHERE id = " . $id);
            while ($row = mysqli_fetch_assoc($res)) { ?>
              <td><?= $row['title'] ?></td>
            <?php } ?>
            </body></html>
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .contains("api:/board/view.php -> php:board/view.php#__main__");
    CodeNode q = node(r, "sql:board/view.php#__main__@4");
    assertThat(q.attributes()).containsEntry("sql.dynamic", "1");
    assertThat(edges(r, EdgeKind.READS)).contains("sql:board/view.php#__main__@4 -> table:BOARD");
    assertThat(r.nodes())
        .anyMatch(
            n ->
                n.id().startsWith("sast:")
                    && n.id().contains("sql.injection")
                    && n.location().equals("board/view.php:4"));
  }

  @Test
  void composer_lock_은_Packagist_좌표와_정확한_판_composer_json_은_PHP_판() {
    var r =
        analyze(
            "composer.json",
            """
            {"require": {"php": "^8.1", "laravel/framework": "^10.0", "guzzlehttp/guzzle": "7.8.1"},
             "require-dev": {"phpunit/phpunit": "^10"}}
            """,
            "composer.lock",
            """
            {"packages": [{"name": "laravel/framework", "version": "v10.48.4"}],
             "packages-dev": [{"name": "phpunit/phpunit", "version": "10.5.0"}]}
            """);
    List<CodeNode> stack =
        r.nodes().stream().filter(n -> n.attributes().containsKey("stack.category")).toList();
    assertThat(stack)
        .anyMatch(
            n ->
                n.attributes().get("stack.name").equals("Laravel")
                    && n.attributes().get("stack.version").equals("10.48.4")
                    && n.attributes().get("stack.coord").equals("Packagist:laravel/framework"))
        .anyMatch(
            n ->
                n.attributes().get("stack.name").equals("PHP")
                    && n.attributes().get("stack.version").equals("8.1"))
        .anyMatch(
            n ->
                n.attributes().get("stack.name").equals("Guzzle")
                    && n.attributes().get("stack.version").equals("7.8.1"))
        .noneMatch(n -> n.attributes().get("stack.name").contains("phpunit"));
    assertThat(r.nodes()).noneMatch(n -> n.kind() == NodeKind.ENTRYPOINT);
  }

  @Test
  void Laravel_명령과_Symfony_AsCommand_는_배치_진입점() {
    var r =
        analyze(
            "app/Console/Commands/SendMail.php",
            """
            <?php
            namespace App\\Console\\Commands;
            use Illuminate\\Console\\Command;
            class SendMail extends Command {
                protected $signature = 'mail:send {user}';
                public function handle() {}
            }
            """,
            "src/Command/AddUser.php",
            """
            <?php
            namespace App\\Command;
            use Symfony\\Component\\Console\\Attribute\\AsCommand;
            #[AsCommand(name: 'app:add-user')]
            class AddUser { protected function execute() {} }
            """);
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .contains(
            "batch:mail:send -> php:App\\Console\\Commands\\SendMail#handle",
            "batch:app:add-user -> php:App\\Command\\AddUser#execute");
  }
}
