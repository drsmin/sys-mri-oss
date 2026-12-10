// Maven Central 429(Too Many Requests) 대처: 미러를 Central 앞에 둔다(리포 빌드 파일은 그대로).
// 설치: bash scripts/env/use-maven-mirror.sh → ~/.gradle/init.d/. 미러 바꾸기: env SYSMRI_MAVEN_MIRROR.
val mirror = System.getenv("SYSMRI_MAVEN_MIRROR")
    ?: "https://maven-central.storage-download.googleapis.com/maven2/"

beforeSettings {
    pluginManagement.repositories {
        maven { name = "centralMirror"; url = uri(mirror) }
        gradlePluginPortal()
    }
}
allprojects {
    // 빌드 스크립트의 mavenCentral() 보다 먼저 들어가 먼저 조회된다.
    buildscript.repositories { maven { name = "centralMirror"; url = uri(mirror) } }
    repositories { maven { name = "centralMirror"; url = uri(mirror) } }
}
