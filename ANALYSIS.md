# CSL2 (CS Launcher Plus) — Codebase Analysis

> Repo: https://github.com/JoooaoooDVD/CSL2 · Cloned: 2026-12-20 · Branch: `main` · 218 commits

---

## 1. Ye project hai kya?

**CS Launcher Plus** — ek Android app jo **Minecraft: Java Edition** ko phone/tablet par chalata hai.
Ye **PojavLauncher family** ka fork hai: PojavLauncher → Amethyst → MojoLauncher → yeh project
(README khud PojavLauncher/Amethyst ko credit karta hai, aur `AGENTS.md` upstream contribution ke
liye `MojoLauncher/MojoLauncher` reference karta hai).

**Version 1.6** (current) — isme 2 game engines hain:
1. **Java engine** — classic LWJGL/GLFW/SDL path (Pojav-style), Android 5.0+, saare versions rd-132211 → 26.x
2. **CS Rust Edition** ("CS Engine") — Minecraft 26.3 client jo **Rust me rewrite** hai, **Vulkan** se render hota hai, Horizon project se derive (MIT), prebuilt `.so` release se fetch hota hai

---

## 2. Repository Structure

```
CSL2/
├── app_cs/                  # Main Android app (launcher ka poora code)
│   ├── build.gradle         # AGP 8.11.1, compileSdk 36, versionName "1.6"
│   ├── libs/                # AAR/JAR deps (MobileGlues, angle, discord SDK, gson…)
│   └── src/main/
│       ├── java/…/          # ~610 Java files (Java UI + logic)
│       ├── jni/             # Native C/C++ (pojavexec, AWT, csrelay, discord bridge)
│       │   └── CMakeLists.txt
│       ├── res/             # 1127 XML (layouts, strings, drawables)
│       └── AndroidManifest.xml
├── sdl/                     # SDL3 (vendored, WSI layer for games)
├── glfw/                    # GLFW (vendored, Android build) + jni_bindings
├── jreexec/                 # EGL/Vulkan handle sharing + JRE launching logic
├── cs_host_agent/           # Gradle module (host agent — thin, build.gradle only)
├── forge_installer/         # Gradle module (Forge install support)
├── scripts/
│   └── fetch_horizon_engine.sh   # CS Rust Edition engine ko GitHub release se laata hai
├── tools/                   # branding-harness, hinglish.py, tutorial string gen
├── docs/                    # DISCORD_PRESENCE, DYNAMIC_BRANDING, crash-autofix etc.
├── assets/                  # Readme screenshots, licenses
├── .github/workflows/android.yml  # CI: auto build + auto release
├── AGENTS.md / CLAUDE.md    # LLM agent policy files
└── README.md / README_RU.md
```

**Size:** 347 MB total (133 MB `.git`) · **4567 files**

---

## 3. Code Stats

| Layer | Quantity |
|---|---|
| Java (main) | ~610 files · **94,786 LOC** |
| Native C/C++ + headers (JNI) | **~19,530 LOC** |
| XML (layouts/strings/resources) | 1127 files · **~60,157 LOC** |
| Unit tests | 11 files (sirf `crash/autofix` package) |
| TODO/FIXME | 32 |
| Commits | 218 (Oct 2026 → Nov 2026) |

**Contributors:** CS Launcher Plus (95), JoooaoooDVD (53), ROHIT/ROHIT_45 (66), + AI agents
(CSL2 Agent, Freecode Agent, CSL2 bot) — development me LLM agents actively use ho rahe hain.

---

## 4. Architecture Highlights

### 4.1 Dual Engine System
- **Java engine:** `GameActivity` → JNI `pojavexec` → GLFW/SDL3 WSI → game JVM (JRE launcher,
  `jreexec` EGL/Vulkan handle share karta hai). AWT `pojavexec_awt` + `caciocavallo` se implement.
- **CS Rust Engine:** `engine/horizon/` package (13 files) — `HorizonEngine`, `HorizonLaunch`,
  `HorizonGameActivity`, `HorizonMic` (voice), `HorizonKeyMap`, skin support. Prebuilt
  `libcs_engine.so` + `engine-data.zip` `scripts/fetch_horizon_engine.sh` se
  `JoooaoooDVD/cs-engine` GitHub release se download + SHA256 verify hote hain.

### 4.2 Renderer System (`game/renderer/`)
`GameRenderer` ek factory hai jo ~10 renderers map karti hai:
GL4ES (GLES2 fallback) · LTW · Zink · Freedreno · Mesa/Mesa-Ext · LegacyZink ·
**MobileGlues** · **CSGE** (Craft Studio Graphics Engine — MobileGlues ka 26.3-fixed fork) · SFPEW.
Har renderer ka apna `RenderSpec` hai; docs me "kaise naya renderer add karein" ka guide bhi hai.

### 4.3 Native Layer (`jni/`)
- `pojavexec.so` — JRE launcher, ELF hinter, JVM hooks (lwjgl dlopen, EMUI fixes, exit/chmod hooks)
- `pojavexec_awt.so` — AWT window/input/clipboard/mapper
- `csrelay/libcsrelay.so` — **CS Relay** multiplayer tunnel (pure C, pthreads + sockets, yamux
  multiplexing). Comment me clearly likha hai: Java socket I/O ko ART ke saath chalane se SIGPIPE/
  signal-handler crash hota tha — isliye deliberately C me likha. Door policy (player limit,
  blocked names, kick, MOTD splice) native side me hi enforce hoti hai.
- `discord_bridge.cpp` — Discord Rich Presence (prebuilt `libdiscord_partner_sdk.so`)

### 4.4 Major Feature Modules (Java packages)
| Package | Kaam |
|---|---|
| `fragments/` (43) | UI screens — installers (Forge/Fabric/Quilt/NeoForge/OptiFine), mods browser, settings, logs |
| `input/` (50 files) | Mouse, gamepad, handleview, buttons, keybinds — dono engines ke liye |
| `game/crash/autofix/` | Crash classifier + auto-repair engine (backup, Modrinth dependency resolver, JVM args sanitizer, log redactor) — **isi module me saare 11 tests hain** |
| `friends/` | CS account, friends API/client, join-world invites, remote skins, UI panels |
| `e4mc/` | e4mc + CS Relay native bindings, host settings |
| `modding/` | Modrinth + CurseForge API clients, modpacks, OptiFine, image cache |
| `authenticator/` | Microsoft OAuth, Ely.by, Yggdrasil (authlib-injector) |
| `game/branding/` | Dynamic branding packs (title screen, logos — docs/DYNAMIC_BRANDING.md) |
| `engine/horizon/` | CS Rust Edition integration |
| `downloader/`, `tasks/`, `progresskeeper/` | Download manager + progress system |
| `com/kdt/mcgui` | Custom control GUI widgets (Pojav legacy) |

### 4.5 Backend/Services (hardcoded endpoints)
- **Modrinth** `api.modrinth.com/v2`, **CurseForge** `api.curseforge.com/v1`
- **Mojang** piston-meta version manifest + resources
- **Supabase** (`ygteavpkursyeyfthlxm.supabase.co`) — CS skins backend + functions (`cs-skin`)
- **CS Relay** `india-02.unsafehost.xyz:25565` (Minecraft default port — hosted worlds show no port)
- mclo.gs (crash log upload), playerdb, Xbox Live auth (Microsoft login)
- OPTL partner integration, Discord rich presence

---

## 5. Build & CI

- **Gradle modules:** `app_cs`, `forge_installer`, `cs_host_agent`, `glfw:jni_bindings`,
  `jreexec:jni_bindings`, `sdl:jni_bindings`
- **Variants:** `full` / `noruntime` × `debug` / `pubRelease` (signed release optional secrets se)
- **CI (`.github/workflows/android.yml`):**
  1. LTW AAR `MojoLauncher/LTW` se, Mesa AAR `CopperLauncher/Mesa-AAR-Builder` se download
  2. Horizon engine `scripts/fetch_horizon_engine.sh` se (SHA256 verified, `HORIZON_REQUIRED=1`)
  3. JDK 17 + Gradle 8.14.3 se build
  4. Push par auto "latest" prerelease publish, `v*` tag par proper GitHub Release
  5. Release notes git log se auto-generate + in-app update metadata
     (`cs-update:` / `cs-apk:` markers — in-app OTA checker padhta hai)

---

## 6. Strengths ✅

1. **Architecture saaf hai** — clear package separation, renderer factory pattern, dual-engine
   abstraction (`HorizonBackend` vs Java path)
2. **Native code well-documented** — `csrelay.c` jaise files me engineering rationale likha hai
   (kyun C me likha, signal handler kaise maarte the)
3. **Crash auto-fix system mature hai** — classifier → repair actions → backup → history, aur
   **yehi ek jagha unit tests hain** (11 test files)
4. **CI/CD solid** — checksum-verified engine fetch, auto releases, release notes automation
5. **Commit hygiene acchi** — `Fix[scope]: / Feat[scope]: / Upd[scope]:` convention consistently
   followed (218 commits)
6. **Docs** — AGENTS.md/CLAUDE.md (agent policy), docs/ folder me system-specific docs,
   crash-autofix.md, dynamic branding guide
7. **License compliance** — LGPL-3.0 + MIT, NOTICE/licenses assets, in-app open-source notices

## 7. Concerns / Issues ⚠️

1. **Hardcoded CurseForge API key** `app_cs/build.gradle` me (line ~44) — client apps me yeh
   key waise bhi exposed hoti hai, but env/file fallback ke saath default me baked in hai
2. **Supabase URL + endpoints hardcoded** Java code me — config drift ka risk
3. **Test coverage bahut low** — ~95k LOC Java me sirf 11 tests, sirf ek package me
   (`crash/autofix`). Input, downloader, auth, renderer paths untested
4. **`.gitmodules` nahi hai** — `sdl/`, `glfw/`, `jreexec/` repo me **vendored** (submodule nahi),
   matlab upstream fixes manually merge karne honge; git history me inka source-track nahi
5. **AI-generated commits** (CSL2 Agent, Freecode Agent) — `AGENTS.md` ke policy ke according
   generated code upstream contribute karna forbidden hai; human rewrite ka expectation hai
6. **`build.gradle` root file me sirf 1 byte** — odd (settings.gradle se modules link hote hain)
7. **Branding/legal** — "CS"/"Craft Studio" branding Mojang se unrelated hai (disclaimer README me
   hai, theek hai), lekin `AGENTS.md` me branding-change ban hai (LLM agents ke liye policy)
8. **Old-style UI stack** — Fragment/View (Compose nahi) — deliberately compatibility ke liye,
   documented hai; future maintenance me cost hai

---

## 8. Verdict

Ye ek **large, actively-developed, production-oriented Android game launcher** hai —
PojavLauncher lineage ka heavily customized fork jo apna **dusra Rust/Vulkan engine** (CS Engine),
**apna multiplayer relay** (CS Relay, pure C me), **friends system**, **crash auto-fix**, aur
**mod browser** le aaya hai. Code quality overall achhi hai (clean packages, consistent commits,
solid CI), native layer especially well-reasoned hai. Major gaps: **test coverage** aur
**config/secrets handling**.

**Build karne ke liye:** `bash scripts/fetch_horizon_engine.sh` (engine chahiye) →
`gradle :app_cs:assembleFullDebug` (JDK 17, Android SDK, Gradle 8.14.3 required).

---

## 9. Session Work Log (2026-12-20)

### 9.1 26.3 / 26.4 crash fix — engine substitution layer

**Root cause:** MC 26.3/26.4 ke version JSONs LWJGL ko `3.4.3-mojang` (sare 11 modules) aur
`lwjgl-freetype:3.4.3-mojang-2.15.0` par le gaye, lekin `assets/substitutions.json` ke
`artifactMapping` me in alias keys ki kami thi. Result: `findSubstitution` miss →
`MoJsonDownloader` ne vanilla **glibc `natives-linux`** jars download kiye (Linux rules Android
par pass hote hain) → runtime pe `UnsatisfiedLinkError` → game crash.

**Fix (applied + verified, build pending by request):**
1. `substitutions.json` → `artifactMapping` me **21 naye alias** (69 total): har bare-module key
   + `:natives-linux` classifier key, e.g. `org.lwjgl:lwjgl:3.4.3-mojang` → `org.lwjgl:lwjgl:3.4.3`.
2. `value/SubstitutionMap.java` rewrite: exact hit → **base-version strip** (first `-` tak) →
   `closestForModule` fallback (highest known ≤ wanted, numeric per-dot compare). Ab future
   `3.4.4-mojang` jaise versions bhi khud map ho jayenge.

**Verified:** stub-javac exit 0 + functional TestSub run (26.3/26.4 sab HIT; purane versions
unaffected; gson → null; lwjgl2 → `2.9.4-mojo`). Java 25 launcher me already maujood hai — Java
blocker nahi tha.

### 9.2 CS Relay shift → `india-02.unsafehost.xyz:25565` (code-only scope)

Server already live hai (DNS 13.126.18.37, TCP 25565 par CS Relay handshake verified:
`HOST x` → `OK x.cscloud.cyou`, **no port** — hosted worlds me port show nahi hoga).
Launcher-code edits (no SSH / no API, as scoped):

- `jni/csrelay/csrelay.c` — default host/port, header comment, aur join-address block:
  relay OK-line ka address **as-is** (bina port ke, jab 25565 ho), warna `host:port`.
- `e4mc/CsRelayNative.java` — `DEFAULT_HOST = india-02.unsafehost.xyz`, `DEFAULT_PORT = 25565` + javadocs.
- `res/values/strings_friends.xml` — tunnel hint ab default-port wording ke saath.

`gcc -fsyntax-only` (JDK11 include path) → **SYNTAX OK**; repo-wide sweep me purana
`play.craftstudios.site:25210` ab sirf isi document me tha (fixed above). Panel `cscloud.cyou`,
SSH creds aur API token user ke scope ke bahar the — use nahi kiye.

### 9.3 Notification Center (full scope)

Naya `notify/` subsystem (details: `docs/NOTIFY_SYSTEM.md`):

- **`NotifyCenter`** — SharedPreferences history (cap 100, id-dedupe), unread counts,
  per-category shade toggles (`announcements|friends|updates|downloads|crash`); history kabhi
  gated nahi hoti — toggle sirf system shade ko chup karata hai. `record()` / `recordAndNotify()`
  (sirf naye entry par ek baar shade).
- **`NotificationCenterFragment`** + layouts — list UI (mark-all, category dialog, clear,
  unread dots, relative time), tap → URL / Updates / crash screen / friend chat.
- **Home banner bell** (`fragment_right_pane_home.xml`) + unread badge (`9+` cap),
  `RightPaneHomeFragment` onResume par refresh.
- **Sources hooked:** `NotificationSync.sync` (announcements, always recorded),
  `FriendsNotifier.show` (friends), `UpdateManager.showPopup` (updates, once per versionCode),
  `Downloader.runDownloads` (sirf real network fetches — `mNetworkFetches` counter),
  `GameCrashActivity` (Auto Fix FIXED/FAILED/ROLLBACK_INCOMPLETE).
- **Routing:** `NotificationSync.handleIntent` + `EXTRA_OPEN` → Updates/Center/Crash;
  system notifications par "View all" action; naya `cs_activity` channel.
- **Toggles:** category dialog inside the center (multi-choice); default sab ON.

**Verification:** javac syntax pass (no SDK → symbol errors expected only), XML well-formed,
R.string/R.id cross-refs complete, no duplicate string names, docs updated. Full build
(`gradle :app_cs:assembleFullDebug`) user request par roka hua hai.

### 9.4 JNA boot fix for 26.3/26.4 (runtime crash found by on-device test)

Device test (Realme RMX3660, Android 15) showed 26.4 now boots past Fabric/mixin/authlib —
substitution fix holds — but dies in `NativeLibrariesBootstrap.loadJNA`:

`UnsatisfiedLinkError: .../files/.cache/JNA/temp/jnaXXX.tmp ... is not accessible for the namespace "clns-7"`

**Chain:** 26.4 ships `net.java.dev.jna:jna:5.19.1-mojang` → `preProcessLibrary`'s old
`>=5.13 keep` rule left it untouched → `scheduleAarDownload` asked Maven Central for
`jna-5.19.1-mojang.aar` (404 — Mojang builds aren't on Central) → no Android
`libjnidispatch.so` in the natives dir → JNA's `jna.boot.library.path` found nothing →
classpath fallback extracted the jar's **glibc** `aarch64-linux` .so into external
`java.io.tmpdir` (`TMPDIR` = `files/.cache`) → Android's ART **classloader namespace
(clns-7)** (the in-process JVM's libjvm context) rejects `/storage/emulated/...` paths →
fatal. (Same failure documented upstream: ZalithLauncher2 #2140.)

**Fix (2 edits):**
1. `Tools.preProcessLibrary` — pin **every** jna jar (incl. `-mojang`) to `5.13.0`, matching
   the `libjnidispatch.so` the APK already ships in `jniLibs` (JNA's `isCompatibleVersion`
   requires native minor ≥ expected minor; 5.19.1 jar + 5.13.0 native = Error).
2. `GameRunner` — `-Djna.boot.library.path` now **always** ends with `Tools.NATIVE_LIB_DIR`
   (APK `nativeLibraryDir`, `useLegacyPackaging=true` → real dir, permitted for clns-*),
   also in the else-branch when the version natives dir doesn't exist yet.

JNA's loader checks `jna.boot.library.path` **before** classpath extraction (verified in
JNA 5.19.1 `Native.java`), so the Android .so now loads from a permitted path and the
extraction fallback never runs. oshi's FFM `setutxent` warnings are non-fatal (handled by
`SystemReport.ignoreErrors`).

### 9.5 26.4 blocker #3: SPIRV-Tools missing (`spvSoftwareVersionString`)

The run-233 build boots past JNA, loads the full LWJGL stack (SDL/Vulkan/Turnip), compiles the
UI shaders with shaderc — then dies in `Minecraft.loadCriticalShaders → PipelineValidator
.validateSPIRV → SPV.spvContextCreate`: `SPV$Functions.<clinit>` throws
`NullPointerException: A required function is missing: spvSoftwareVersionString`.

**Root cause.** LWJGL's `SPV` class binds against a *SPIRV-Tools-exporting* shaderc build, but the
shaderc library the Android stack resolves exports only the `shaderc_*` API (the standard upstream
`libshaderc.so` keeps SPIRV-Tools static/hidden). MC 26.4's `validateSPIRV` is a straight
`spvContextCreate(23) → spvValidateBinary → spvDestroy` with **no skip flag** (javap-verified), and
it is the *only* place in the client that touches `spv*` — `GlslCompiler` (shaderc compile) and
`SPIRVModule` (SPIRV-Cross reflection) use different libraries that do resolve.

**Fix (2 edits):**
1. `cs_host_agent/HostAgent.java` — the existing load-time ASM agent now also matches
   `com/mojang/renderpearl/frontend/shaders/PipelineValidator` by class name and guts
   `validateSPIRV(String, ByteBuffer, ShaderType)` down to a bare `RETURN` (instructions,
   try/catch and local-variable tables cleared; `COMPUTE_MAXS`). Validation is advisory — a
   genuinely broken SPIR-V still fails at pipeline creation. Recipe verified locally against the
   real 26.4 class (ASM 9.11.1 structural check) and a synthetic class (define + invoke).
2. `JavaRunner` — `-Dorg.lwjgl.spvc.libname` now points at `<nativeLibraryDir>/libcsge.so`
   instead of the bare name `spirv-cross-c-shared`: libcsge ships the **complete** SPIRV-Cross
   C API (all 168 functions LWJGL's `Spvc$Functions` requires resolve against it) and has no
   `JNI_OnLoad`, so the redirect is side-effect-free whether or not it is already loaded.

shaderc itself was left untouched: `GlslCompiler.compileToSpv` demonstrably succeeds on-device
(the crash happens *after* the SPIR-V bytes exist), so the resolved `libshaderc.so` is good for
everything MC actually calls.

### 9.6 VulkanMod (26.1.2): `liblwjgl_vma.so` UnsatisfiedLinkError

User log: `fabric-loader-0.20.1-26.1.2` + `vulkanmod 0.6.8+26.1.2` dies at
`Vulkan.createVma → LibVma.<clinit>` with `Failed to locate library: liblwjgl_vma.so`.
Root cause: VulkanMod's classpath carries `org_lwjgl_lwjgl-vma_natives-linux` (glibc x64
only); LWJGL looks for `linux/arm64/...`, finds nothing, and Android has no bionic build
in the graph. Official `natives-linux-arm64` jars are glibc (`libc.so.6`, `GLIBC_2.17`) —
unloadable on Android. The CurseForge/Modrinth "vulkan-add-libs" mod repackages the same
glibc jars, so it cannot work either.

Fix (launcher-side, no mod changes needed):
- Ship bionic LWJGL 3.4.1 builds in `jniLibs/arm64-v8a/`: `liblwjgl_vma.so`
  (71/72 JNI exports vs `Vma.java` — the missing one is `nvmaGetMemoryWin32Handle`,
  Win32-only, lazily resolved) and `libshaderc.so` (bionic, exports
  `shaderc_compiler_initialize` — the API LWJGL 3.4.1's `Shaderc.java` resolves; loaded
  via FFM function addresses, no JNI needed). Source: the prebuilt
  `lwjgl3-natives-release.aar` from hackfireoffical/ZalithLauncher (built from LWJGL
  3.4.1 + shaderc v2026.1 with NDK, same recipe as their `minecraft26-android.yml`).
- `JavaRunner`: `-Dorg.lwjgl.librarypath=<nativeLibraryDir>` — vma has no libname
  override, and `Library.loadSystem` tries librarypath exactly when the classpath has no
  arm64 resource (the failure path here). Flat `findFile` also matches, which is why the
  jniLibs layout works. `-Dorg.lwjgl.shaderc.libname=<abs libshaderc.so>` — shaderc has a
  Configuration override and takes METHOD 1 (absolute path), so vanilla 26.4's shaderc
  resolves deterministically too (replaces the previously mysterious device-side
  libshaderc.so).
- Regression analysis: librarypath is only consulted when a classpath resource is
  missing (or after extraction), so modules that already resolve keep their path. The
  only other flat match in nativeLibraryDir is `libfreetype.so`, and LWJGL-freetype is
  FFM-based (`getFunctionAddress`, zero `static native`) — a plain bionic freetype is a
  valid target. `checkHash` is skipped naturally (no `META-INF/linux/arm64/*.sha1`
  exists on the classpath).

### 9.7 VulkanMod follow-up: stale libshaderc.so (`shaderc_compile_options_set_max_id_bound`)

c57e0d8 shipped `libshaderc.so` from a prebuilt AAR that was built from shaderc
**older than v2026.1** (the tag where `shaderc_compile_options_set_max_id_bound`
appears — verified against google/shaderc tags: v2025.3 lacks it, v2026.1+ have it).
VulkanMod 0.6.8+26.1.2 got past VMA (the bionic liblwjgl_vma.so works) and died at
`Shaderc$Functions.<clinit>` — LWJGL 3.4.x resolves **all 45** shaderc functions at
class-init and any missing one throws "A required function is missing".

Evidence that45 is the complete real-world surface:
- LWJGL 3.4.1 and 3.4.3-mojang required lists are byte-identical (45 shaderc +
  41 glslang + 55 spv).
- vanilla 26.4 references `util/shaderc/Shaderc` in3 classes (NativeLibrariesBootstrap,
  GlslCompiler, ShaderSource), `util/shaderc/SPV` only in PipelineValidator (whose
  validateSPIRV the host agent guts → SPV class never initializes → fuzz/reducer
  exports never needed), and `util/shaderc/GLSLang` in0 classes.
- VulkanMod's SPIRVUtils only uses compiler/options/result functions, never
  set_max_id_bound itself.

Fix (CI, not a committed binary): `android.yml` now builds libshaderc.so from
shaderc **v2026.3** with the NDK (static shaderc_combined, -fvisibility=default —
the proven hackfire/Zalith recipe), caches it (`actions/cache`, key includes the
shaderc tag), and a verify step asserts **all 45** LWJGL-required symbols before
gradle runs (dry-run validated: fails on the stale binary with exactly
set_max_id_bound, passes on LWJGL's official full-surface build). The stale
committed .so was removed from jniLibs so it can never ship again; if the cache
misses and the build fails, the job fails instead of packaging a broken lib.

## 9.8 — Vanilla 26.1.2 (no VulkanMod): "EGL: Failed to find support for OpenGL ES 2 or later" → No supported graphics backend

**Reported (device log uploaded_latest2.log):** MC 26.1.2 + Fabric 0.20.1, 77 mods (axolotlclient+fabric-api), NO VulkanMod, LWJGL 3.4.1-snapshot. Flow: `[CS Mobile] Window failed.` → retries (relaxed profile / via EGL) → `First GLFW error: [GLFW 0x10006] EGL: Failed to find support for OpenGL ES 2 or later` (glfw/src/egl_context.c:225) → `BackendCreationException: Driver does not support OpenGL` → `No supported graphics backend was found. - Tried OpenGL:`.

**Architecture trace (this session):**
1. Renderer setup: `GLESRenderSpec.setupRenderer()` → `JreExec.prepareEgl(library(), nsBypass, use_gles=true, glesVersion)` — the **renderer lib itself IS the EGL implementation** (`libltw.so` / `libgl4es_114.so`); log confirms `JreExec: Loaded EGL libltw.so (in namespace: 0)`. Provider prefs (use_angle/use_system_angle=true) resolve via `getGlesProvider` → SystemAngle unsupported on this device → **NativeGLESProvider** (namespace:0) — irrelevant to which lib answers, since `prepareEgl(library())` gets the RENDERER lib path, not the provider's.
2. `_glfwLoadEglAndroid()` (android_init.c) = `jreexec_acq_egl_handle()` → **all GLFW egl\* entry points resolve through the shim's handle** (internal.h macros → `_glfw.egl.*`).
3. `android_reconfigure_context` (android_window.c:394): `jreexec_renderspec.force_gles_context` (set only on prepareEgl SUCCESS) forces `client=GLFW_OPENGL_ES_API, major=override(2|3)` → `chooseEGLConfig` requests `apiBit=EGL_OPENGL_ES2_BIT` (0x4; GLFW never asks for the ES3 bit).
4. **The observed error string is only produced in the `wrongApiAvailable` branch** → proven: configs exist, pass RGB+WINDOW_BIT filters, but **NONE advertise the requested renderable bit** → the shim's `eglGetConfigAttrib(EGL_RENDERABLE_TYPE)` returns 0/EGL_FALSE (or ES3-only 0x40) → `usableCount==0` → `EGL: Failed to find support for OpenGL ES 2 or later`. Desktop-GL message ("Failed to find support for OpenGL") was NOT printed ⇒ `client==ES` ⇒ force_gles active ⇒ prepareEgl succeeded (also excludes "no shim loaded" theories).

**Not a regression from recent work:** d488737/50cd970/c57e0d8 touch jniLibs, JavaRunner props (`org.lwjgl.librarypath`/`shaderc.libname` only affect LWJGL Java-side native resolution, not native `dlopen("libEGL.so")`/shim handles) and CI. glfw/ + jreexec/ untouched since the squash root. Failure = pre-existing **OpenLTW-shim ↔ GLFW chooseConfig contract gap**, first surfaced by running vanilla (GL path) — VulkanMod runs take the Vulkan window path (never calls chooseEGLConfig), and 26.3/26.4 use lwjgl-sdl (different EGL request code path) so both were unaffected.

**Fix (this session, `glfw/`):**
- `internal.h`: added `#define EGL_OPENGL_ES3_BIT_KHR 0x0040` (constants are hand-defined in this tree; no system EGL headers).
- `egl_context.c` `chooseEGLConfig`: read `EGL_RENDERABLE_TYPE` via `eglGetConfigAttrib` (checking the return; failure → 0). For `client==ES && major>1`: accept the config when `renderable==0` OR it carries any of ES/ES2/**ES3** bits (shim-created ES contexts are valid regardless of the advertised bit). All other cases (desktop-GL requests, ES1) keep the original strict `apiBit` check → zero behavior change for healthy implementations (system EGL/GL4ES report 0x4 and were already accepted).
- Why this is safe: the check only ever rejected configs in scenarios that were already 100% broken; 26.3+/SDL and Vulkan paths never enter this function.

**Device test plan:** install CI APK → same instance (axolotlclient 26.1.2) WITHOUT VulkanMod → expect window creation → main menu. If a NEW error appears after chooseConfig (e.g. `eglCreateContext`/NATIVE_VISUAL_ID on the shim), iterate from the next log line — those are downstream of this fix.
