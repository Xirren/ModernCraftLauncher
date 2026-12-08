<div align="center">
  <img src="assets/logo.svg" alt="ModernCraftLauncher Logo" width="120" height="120" />
  <h1>ModernCraftLauncher</h1>
  <p>面向现代高版本 Minecraft 的轻量级 Android 启动器，基于 <strong>OpenJDK 25 + LWJGL 3.4.3 + SDL3 + Vulkan</strong> 纯原生运行时，采用 <strong>Jetpack Compose (Material 3)</strong> 构建界面。</p>
</div>

## 模块结构

- `:app` — 启动器主界面、游戏界面（`GameActivity`）、可视化触控按键编辑器（`ControlEditorActivity`）及独立安装器进程（`:installer`）
- `:core-minecraft` — 版本下载、HMCL `patches` 单目录实例管理、Fabric / NeoForge 加载器安装与卸载、独立实例配置存储及启动参数构建
- `:runtime-sdl-vulkan` — SDL3 窗口/输入桥接、Vulkan 探测与 `vkshim` 兼容层、OpenAL 音频及 JVM 原生启动封装（`arm64-v8a`）

## 主要特性

- **原生现代运行时**：内置 OpenJDK 25、纯净官方版 LWJGL 3.4.3、SDL3 3.4.22、OpenAL 1.24.3 与 Vulkan 后端
- **单目录独立实例**：新建实例支持自定义名称，支持原版、Fabric 与 NeoForge，自动复用本地同 SHA-1 客户端 JAR
- **独立实例设置**：每个实例独立配置 `-Xmx` / `-Xms` 内存、版本隔离、自定义 JVM/游戏参数、直连服务器，并支持随时安装/更换/卸载加载器及重命名/删除实例
- **触控按键编辑**：内置可视化触控布局编辑器，支持游戏内与设置页实时调整

## 构建

需要 Android SDK（`compileSdk = 37`, `buildTools = 36.0.0`, `NDK = 28.2.13676358`）与 JDK 17/21（Gradle 8.14.4）。构建时会自动从 [ModernCraftLauncher-Natives](https://github.com/Xirren/ModernCraftLauncher-Natives) 的 Release 下载并缓存预编译原生库与精简版 OpenJDK 25（版本由 `gradle.properties` 中的 `mcl.natives.tag` 指定）：

```bash
./gradlew :app:assembleDebug
```

## 鸣谢

本项目在开发过程中参考或使用了以下优秀的开源项目与服务，特此致谢：

- [HMCL (Hello Minecraft! Launcher)](https://github.com/HMCL-dev/HMCL) — 单目录 `patches` 版本格式、依赖库维护与加载器管理设计参考
- [FoldCraftLauncher (FCL)](https://github.com/FCL-Team/FoldCraftLauncher) — 触控按键布局格式与 Android 端 Minecraft 启动器实践参考
- [PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher) — Android 端 JVM 启动与运行环境封装思路参考
- [SDL3](https://github.com/libsdl-org/SDL) — 跨平台窗口、事件输入与 Android 桥接层
- [LWJGL 3](https://github.com/LWJGL/lwjgl3) — 官方 Java 图形/音频原生绑定
- [ByteHook](https://github.com/bytedance/bhook) — Android PLT Hook 框架
- [OpenAL Soft](https://github.com/kcat/openal-soft)、[FreeType](https://freetype.org/)、[shaderc](https://github.com/google/shaderc)、[SPIRV-Cross](https://github.com/KhronosGroup/SPIRV-Cross)、[JNA](https://github.com/java-native-access/jna) — 音频、字体、着色器与本地调用组件
- [Fabric](https://fabricmc.net/)、[NeoForge](https://neoforged.net/)、[BMCLAPI](https://bmclapidoc.bangbang93.com/) — 模组加载器与镜像下载服务

## 许可证

本项目基于 [GNU General Public License v3.0](LICENSE) 开源。内置及依赖的第三方开源组件许可声明见 [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)。


