package com.example.cloudserver.presentation

internal enum class LibraryCategory { UI, RUNTIME, DATA, TOOLING, TESTING }

internal data class ReferencedLibrary(
    val name: String,
    val artifact: String,
    val version: String,
    val license: String,
    val homepage: String,
    val descriptionZh: String,
    val descriptionEn: String,
    val category: LibraryCategory
)

private const val APACHE = "Apache-2.0"
private const val COMPOSE_BOM = "BOM 2026.02.01"

internal val referencedLibraries: List<ReferencedLibrary> = listOf(
    ReferencedLibrary(
        "Jetpack Compose BOM", "androidx.compose:compose-bom", "2026.02.01", APACHE,
        "https://developer.android.com/develop/ui/compose/bom",
        "统一全部 Compose 组件版本", "Aligns every Compose component version", LibraryCategory.UI
    ),
    ReferencedLibrary(
        "Compose UI", "androidx.compose.ui:ui · ui-graphics", COMPOSE_BOM, APACHE,
        "https://developer.android.com/jetpack/compose",
        "声明式界面与渲染核心", "Declarative UI toolkit and rendering core", LibraryCategory.UI
    ),
    ReferencedLibrary(
        "Compose Material 3", "androidx.compose.material3:material3", COMPOSE_BOM, APACHE,
        "https://m3.material.io",
        "Material You 组件与主题", "Material You components and theming", LibraryCategory.UI
    ),
    ReferencedLibrary(
        "Material Icons Extended", "androidx.compose.material:material-icons-extended", COMPOSE_BOM, APACHE,
        "https://developer.android.com/develop/ui/compose/icons",
        "界面使用的扩展图标集", "Extended icon set used across the interface", LibraryCategory.UI
    ),
    ReferencedLibrary(
        "Activity Compose", "androidx.activity:activity-compose", "1.13.0", APACHE,
        "https://developer.android.com/jetpack/androidx/releases/activity",
        "在单 Activity 中承载 Compose", "Hosts Compose in a single Activity", LibraryCategory.UI
    ),
    ReferencedLibrary(
        "Navigation Compose", "androidx.navigation:navigation-compose", "2.9.6", APACHE,
        "https://developer.android.com/guide/navigation",
        "底部导航栏与页面返回栈", "Dock routing and back stack", LibraryCategory.UI
    ),
    ReferencedLibrary(
        "AndroidX Core KTX", "androidx.core:core-ktx", "1.19.0", APACHE,
        "https://developer.android.com/jetpack/androidx/releases/core",
        "核心扩展与前台服务兼容封装", "Core extensions and service compatibility", LibraryCategory.RUNTIME
    ),
    ReferencedLibrary(
        "Lifecycle Runtime KTX", "androidx.lifecycle:lifecycle-runtime-ktx", "2.11.0", APACHE,
        "https://developer.android.com/topic/libraries/architecture/lifecycle",
        "生命周期感知的协程作用域", "Lifecycle-aware coroutine scopes", LibraryCategory.RUNTIME
    ),
    ReferencedLibrary(
        "Lifecycle Compose", "androidx.lifecycle:lifecycle-viewmodel-compose · runtime-compose", "2.10.0", APACHE,
        "https://developer.android.com/topic/libraries/architecture/viewmodel",
        "持有并订阅服务器状态 ViewModel", "Provides and observes the server-state ViewModel", LibraryCategory.RUNTIME
    ),
    ReferencedLibrary(
        "WorkManager", "androidx.work:work-runtime-ktx", "2.11.0", APACHE,
        "https://developer.android.com/topic/libraries/architecture/workmanager",
        "调度状态同步与维护任务", "Schedules state sync and maintenance jobs", LibraryCategory.RUNTIME
    ),
    ReferencedLibrary(
        "jCIFS NG", "eu.agno3.jcifs:jcifs-ng", "2.1.10", "LGPL-2.1",
        "https://github.com/AGNO3/jcifs-ng",
        "连接远程 SMB 共享并浏览、传输文件", "Connects to remote SMB shares to browse and transfer files", LibraryCategory.RUNTIME
    ),
    ReferencedLibrary(
        "SLF4J API", "org.slf4j:slf4j-api", "1.7.36", "MIT",
        "https://www.slf4j.org",
        "jCIFS NG 使用的日志门面", "Logging facade used by jCIFS NG", LibraryCategory.RUNTIME
    ),
    ReferencedLibrary(
        "Room Runtime", "androidx.room:room-runtime · room-ktx", "2.8.4", APACHE,
        "https://developer.android.com/training/data-storage/room",
        "以 SQLite 保存配置与运行日志", "Stores configs and runtime logs in SQLite", LibraryCategory.DATA
    ),
    ReferencedLibrary(
        "Room Compiler", "androidx.room:room-compiler (KSP)", "2.8.4", APACHE,
        "https://developer.android.com/training/data-storage/room",
        "构建期生成 DAO 与数据库实现", "Generates DAO and database implementations at build time", LibraryCategory.DATA
    ),
    ReferencedLibrary(
        "Kotlin", "org.jetbrains.kotlin:kotlin-stdlib · plugin.compose", "2.2.10", APACHE,
        "https://kotlinlang.org",
        "应用源码语言与 Compose 编译器插件", "Source language and the Compose compiler plugin", LibraryCategory.TOOLING
    ),
    ReferencedLibrary(
        "Android Gradle Plugin", "com.android.tools.build:gradle", "9.3.1", APACHE,
        "https://developer.android.com/build",
        "编译、打包并签名 APK", "Compiles, packages and signs the APK", LibraryCategory.TOOLING
    ),
    ReferencedLibrary(
        "KSP", "com.google.devtools.ksp", "2.3.3", APACHE,
        "https://github.com/google/ksp",
        "注解处理，驱动 Room 代码生成", "Annotation processing that drives Room codegen", LibraryCategory.TOOLING
    ),
    ReferencedLibrary(
        "JUnit", "junit:junit", "4.13.2", "EPL-1.0",
        "https://junit.org/junit4/",
        "单元测试断言", "Unit test assertions", LibraryCategory.TESTING
    ),
    ReferencedLibrary(
        "AndroidX Test · Espresso", "androidx.test.ext:junit · androidx.test.espresso:espresso-core", "1.3.0 · 3.7.0", APACHE,
        "https://developer.android.com/training/testing/espresso",
        "仪器化测试运行器与 UI 交互", "Instrumented test runner and UI interactions", LibraryCategory.TESTING
    ),
    ReferencedLibrary(
        "Compose UI Test", "androidx.compose.ui:ui-test-junit4 · ui-test-manifest", COMPOSE_BOM, APACHE,
        "https://developer.android.com/develop/ui/compose/testing",
        "基于语义树的界面断言", "Semantics-based interface assertions", LibraryCategory.TESTING
    )
)

internal fun referencedLibrarySections(): List<Pair<LibraryCategory, List<ReferencedLibrary>>> =
    LibraryCategory.entries.mapNotNull { category ->
        referencedLibraries.filter { it.category == category }.takeIf { it.isNotEmpty() }?.let { category to it }
    }
