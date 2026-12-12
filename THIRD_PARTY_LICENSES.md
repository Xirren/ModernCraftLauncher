# Third-Party Licenses

ModernCraftLauncher is licensed under the **GNU General Public License v3.0 (GPL-3.0)** (see [LICENSE](LICENSE)).

The distributed application bundles or links against the following third-party open-source components, each governed by its own license:

| Component | License | Upstream / Source |
| :--- | :--- | :--- |
| **OpenJDK 25** (built via [FCL-Team/Android-OpenJDK-Build](https://github.com/FCL-Team/Android-OpenJDK-Build)) | GPL-2.0 with Classpath Exception | https://openjdk.org/ & https://github.com/Xirren/ModernCraftLauncher-Natives |
| **OpenAL Soft** (`libopenal.so`, dynamically linked) | LGPL-2.0-or-later | https://github.com/kcat/openal-soft & https://github.com/Xirren/ModernCraftLauncher-Natives |
| **FreeType** | FreeType License (FTL) | https://freetype.org/ |
| **SDL3** (native library & `org.libsdl.app.*` Android Java bridge) | zlib License | https://github.com/libsdl-org/SDL |
| **LWJGL 3** | BSD-3-Clause | https://github.com/LWJGL/lwjgl3 |
| **ByteHook** | MIT License | https://github.com/bytedance/bhook |
| **libadrenotools / liblinkernsbypass** | BSD-2-Clause | https://github.com/bylaws/libadrenotools |
| **Mesa Turnip** (bundled via [whitebelyash/AdrenoToolsDrivers](https://github.com/whitebelyash/AdrenoToolsDrivers)) | MIT License | https://mesa3d.org/ & https://github.com/whitebelyash/AdrenoToolsDrivers |
| **Mesa PanVK** (bundled via [faux123/panvk-faux123-driver-ace](https://github.com/faux123/panvk-faux123-driver-ace), based on [zenithblue-oss/panvk-kbase-android](https://github.com/zenithblue-oss/panvk-kbase-android)) | MIT License (with Linux `mali_kbase` UAPI headers under GPL-2.0 WITH Linux-syscall-note) | https://mesa3d.org/ & https://canonspike.com/drivers/ |
| **shaderc** | Apache-2.0 | https://github.com/google/shaderc |
| **SPIRV-Cross / SPIRV-Tools / SPIRV-Headers / glslang** | Apache-2.0 / MIT / BSD | https://github.com/KhronosGroup |
| **libffi** | MIT License | https://github.com/libffi/libffi |
| **JNA (Java Native Access)** | Apache-2.0 (dual-licensed LGPL-2.1 / Apache-2.0) | https://github.com/java-native-access/jna |
| **AndroidX / Jetpack Compose / Material Components** | Apache-2.0 | https://developer.android.com/jetpack |
| **Kotlin / kotlinx.coroutines / kotlinx.serialization** | Apache-2.0 | https://github.com/JetBrains/kotlin |
| **Apache Commons Compress** | Apache-2.0 | https://commons.apache.org/proper/commons-compress/ |
| **XZ for Java (Tukaani)** | 0BSD / Public Domain | https://tukaani.org/xz/java.html |

## Notices

- **FreeType**: Portions of this software are copyright © The FreeType Project (www.freetype.org). All rights reserved.
- **OpenAL Soft (LGPL-2.0-or-later)** & **OpenJDK 25 (GPL-2.0 with Classpath Exception)**: Complete corresponding build scripts and upstream commit references used to build the bundled native libraries and JRE 25 runtime are published at https://github.com/Xirren/ModernCraftLauncher-Natives.
