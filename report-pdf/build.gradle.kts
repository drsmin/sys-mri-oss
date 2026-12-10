// 결과서 PDF 어댑터(D-063): core 의 PdfRenderer 를 openhtmltopdf(PDFBox)로 구현하고 ServiceLoader 로 발견된다.
// 폐쇄망 배포에서 app 이 이 모듈을 빼도 결과서는 HTML(브라우저 인쇄)·xlsx·md 로 나온다.
dependencies {
    api(project(":core"))
    implementation(libs.openhtmltopdf.pdfbox)
    testImplementation(testFixtures(project(":core")))
}
