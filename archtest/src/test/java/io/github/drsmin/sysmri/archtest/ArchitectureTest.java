package io.github.drsmin.sysmri.archtest;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** 모듈 경계 규칙(docs/architecture.md). 규칙을 바꾸려면 ADR 을 같이 남긴다. */
@AnalyzeClasses(
    packages = "io.github.drsmin.sysmri",
    importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

  private static final String CORE = "..sysmri.core..";
  private static final String LANG = "..sysmri.lang..";
  private static final String STORE = "..sysmri.store..";

  @ArchTest
  static final ArchRule core는_다른_모듈을_모른다 =
      noClasses()
          .that()
          .resideInAPackage(CORE)
          .should()
          .dependOnClassesThat()
          .resideOutsideOfPackages(CORE, "java..")
          .because("core 는 언어·소비자에 독립인 그래프 스키마다");

  @ArchTest
  static final ArchRule 소비자는_언어_플러그인을_직접_모른다 =
      noClasses()
          .that()
          .resideInAnyPackage("..sysmri.mcp..", "..sysmri.web..", "..sysmri.agent..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage(LANG)
          .allowEmptyShould(true)
          .because("새 언어를 붙여도 MCP·시각화 코드는 바뀌지 않아야 한다");

  @ArchTest
  static final ArchRule 소비자는_저장소_구현을_직접_모른다 =
      noClasses()
          .that()
          .resideInAnyPackage("..sysmri.mcp..", "..sysmri.web..", "..sysmri.agent..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage(STORE)
          .allowEmptyShould(true)
          .because("저장소는 --store URL 로만 고른다(FR-77) — 소비자는 core 의 GraphStore 만 안다");

  @ArchTest
  static final ArchRule 저장소와_언어_플러그인은_서로를_모른다 =
      noClasses()
          .that()
          .resideInAPackage(STORE)
          .should()
          .dependOnClassesThat()
          .resideInAPackage(LANG)
          .orShould()
          .dependOnClassesThat()
          .resideInAnyPackage("..sysmri.mcp..", "..sysmri.web..", "..sysmri.app..")
          .because("저장소는 core 그래프만 저장한다(D-010)");

  @ArchTest
  static final ArchRule 저장소_구현끼리_서로를_모른다 =
      slices().matching("..sysmri.store.(*)..").should().notDependOnEachOther();

  @ArchTest
  static final ArchRule 언어_플러그인끼리_서로를_모른다 =
      slices().matching("..sysmri.lang.(*)..").should().notDependOnEachOther();

  @ArchTest
  static final ArchRule 에이전트는_LLM_어댑터를_직접_모른다 =
      noClasses()
          .that()
          .resideInAnyPackage(CORE, "..sysmri.agent..", "..sysmri.mcp..", "..sysmri.web..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..sysmri.llm..")
          .allowEmptyShould(true)
          .because("LLM 공급자는 ChatModelProvider 로만 고른다(D-027) — 폐쇄망이면 어댑터 모듈을 뺀다");

  @ArchTest
  static final ArchRule 결과서_PDF_어댑터는_PdfRenderer_로만_쓴다 =
      noClasses()
          .that()
          .resideInAnyPackage(CORE, "..sysmri.agent..", "..sysmri.mcp..", "..sysmri.web..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..sysmri.pdf..")
          .allowEmptyShould(true)
          .because("PDF 렌더러는 ServiceLoader 로만 찾는다(D-063) — 폐쇄망이면 report-pdf 를 빼고 HTML 인쇄로 간다");

  @ArchTest
  static final ArchRule LLM_어댑터끼리_서로를_모른다 =
      slices().matching("..sysmri.llm.(*)..").should().notDependOnEachOther();

  @ArchTest
  static final ArchRule 패키지_순환이_없다 =
      slices().matching("io.github.drsmin.sysmri.(*)..").should().beFreeOfCycles();
}
