# 0.1.6 release notes

See [WORKSHOP-0.1.6.md](docs/WORKSHOP-0.1.6.md) for current functionality, preview installation, v5 format and acceptance procedures. The implementation plan is retained separately; earlier sections below describe historical releases.

# Workshop 0.1.5
**The means of software production, in your pocket.**

Workshop is a local-first, native Android end-user programming environment. It extends the original 0.1.0 codebase rather than replacing it.

## 0.1.5 — Touch behaviors and object geometry

- In Program, create an empty named touch behavior with begin, move, end and cancel sections, or name existing rules to group them. Each handler remains event-driven. Select the group to focus its handlers.
- Gesture tap exposes peak finger count; bind finger count 2 to undo and 3 to redo if desired. There is no global undo gesture. Touch cancel restores the input surface's pre-touch drawing state before cancellation handlers run.
- Event operands expose normalized positions, displacement in dp, elapsed milliseconds, current and peak finger count, pointer IDs, incremental pan/scale/rotation and cancellation. Session values belong to a source/behavior and reset at the next touch start.
- Drawing undo and redo are separate from clear; the history is runtime-local. Saving preserves the visible strokes, not redo history.
- Select an Assemble object, then drag, pinch or rotate it; the property inspector includes exact width, height, rotation and fill-available-height. Rotation and fill sizing survive JSON and native runner export.
- Project formats 1–3 remain readable. New functionality is marked format 4 when used. No external code donors or new runtime dependencies were adopted. See [0.1.5 implementation and acceptance](docs/WORKSHOP-0.1.5.md).

## Architecture
- `:app`: authoring workspace, Room project storage, settings, APK build UI and local APK packager.
- `:runtime`: original object model, expression evaluator, event interpreter, serializers, templates, native stage renderer and game loop. Shared by both apps.
- `:runner`: minimal independently installed app that launches the embedded project without the editor.
- `tools/build-export.sh`: equivalent desktop packaging and signing path using the official Android SDK tools.
- `examples/QuickLog.workshop.json`: editable sample for import or desktop export.

A clean installation starts with one Quick Log example. Other templates are available explicitly when creating a project; new projects default to blank. Existing databases are not wiped or automatically pruned. No Gemini API key, Firebase services or accounts are required. Optional HTTPS source import uses Internet permission; creation, local source editing and APK generation do not require an internet connection.

## Build the authoring environment

Use Android Studio with a JDK suitable for the pinned Gradle/AGP versions (Gradle 9.3.1, AGP 9.1.1), Android SDK API 36.1, and Build Tools 36.1.0. On the first workstation build, these dependencies must be available from the SDK/dependency repositories. Thereafter the Gradle build can run offline with populated caches.

Open this directory as an Android Studio project, or run:

    ./gradlew :app:assembleDebug :app:testDebugUnitTest

For cached dependencies:

    ./gradlew --offline :app:assembleDebug :app:testDebugUnitTest

The app build also builds `:runner:assembleRelease` and `:sourceRunner:assembleRelease` (unsigned), and embeds both templates plus the Android API stub JAR. The authoring APK will be at `app/build/outputs/apk/debug/app-debug.apk`. Standard debug signing is used; for distribution configure your own release signing. The original AI Studio custom signing paths and cloud plugins are removed. The 0.1.6 debug build has a separate application ID suffix `.preview016` and launcher label so the prior debug installation and its private data remain intact. If an AI Studio-signed copy is on the device, Android may refuse to update it using a different key; back up project JSON before any uninstall.

## Use Workshop's build environment

1. Create a blank application, database, game, or document, or opt into a starter.
2. Assemble objects, connect data, and program rules. Run your creation to test it.
3. Go to **Extend → Build Android APK** and choose an output file.
4. The builder packages your project inside the precompiled native runtime, derives a stable application ID from the project ID, applies a display label, aligns the ZIP resource table, and signs using a per-project Android Keystore RSA key. It verifies the v2 signature and expected package identity before copying the APK to your chosen destination.
5. Open the APK using Android's installer. Android may ask you to allow installation from the app used to open the file. The installed project needs neither Workshop nor Internet to run. It stores generated records locally in its own app data.

APK export requires API 26+; the exported runner targets API 36 and supports API 24+. This is a **template-based native application packager**, not an arbitrary Kotlin compiler or full Android SDK running on the phone. It can package any creation represented by the shared Workshop runtime. A native project name is preserved inside the app; the launcher label is currently restricted to printable ASCII and a fixed maximum length because the compiled manifest is patched in place. All exports use the Workshop launcher icon and runner version 0.1.5.

Project import/export remains separate from executable APKs. Save your editable project as JSON. A project keeps the same package ID when re-exported with the same internal ID, and a given Workshop installation uses the same signing key. Importing a JSON as a new copy deliberately assigns a new identity. Android Keystore keys are non-exportable; deleting Workshop or switching to a different device loses the ability to update an existing APK signed by the old key. For long-term distribution and portable signing ownership, use the desktop workflow below with a user-managed keystore. No promise of Google Play publishing or AAB export is made by this milestone.

## Desktop packaging and portable signing

With Gradle dependencies cached, JDK, Python 3, SDK build-tools and a user-owned signing keystore:

    ./tools/build-export.sh examples/QuickLog.workshop.json QuickLog.apk /path/to/key.jks myalias

For the first dependency download, set `GRADLE_OFFLINE=0`. apksigner will prompt for the keystore password as needed. The script packages the shared runner, aligns it with zipalign, signs it, verifies the signature and alignment, then copies the APK to the requested location. Preserve your keystore and project ID for updates. On-device and desktop signing keys are distinct unless explicitly migrated in a future release.

## What changed
- Plain plum/purple surfaces, system typography, uncluttered home, one default demo, blank project default, optional learning hints.
- Unified native runtime for preview and export; retired the incomplete HTML exporter from the UI (legacy serialization code is retained for compatibility).
- Removed Google/Gemini build scaffolding and missing private debug-keystore requirement.
- Fixed home Run selection race, serialized project mutations through Room transactions, applied drag deltas to current state, persist runtime records from all event types, and drain audio cues.
- Bounded interpreter action execution and nested action imports, added project-format version and basic structural validation; missing/deleted object/table action targets are pruned in editor operations.

## Verification

    ./tests/test-packer.sh

This JVM test suite builds the actual Java packager against synthetic APK fixtures and tests package/label replacement, UTF-16 patching, resource alignment, project embedding, runtime bytecode preservation, signature stripping, stable IDs and invalid-template failure.

Android acceptance:

    ./gradlew :app:assembleDebug :app:testDebugUnitTest
    ./gradlew :app:connectedDebugAndroidTest

Install Workshop on an Android 8+ emulator or device. Create or open Quick Log, run it, add a note, stop and reopen. Edit the layout, export an APK, install the exported file, start it without Workshop, add a note, terminate/reopen, and verify the note persists. Re-export the same project and verify it updates the installed package. Export a second project and verify both can coexist. Repeat in airplane mode. The instrumentation test checks real packaging/signature/manifest identity; the final install/relaunch and visual checks require the emulator or phone.

## 0.1.2: Visual creation and source-backed projects

Use the new searchable **Components** library in Assemble. Six new components are supported by both the editor and its standalone runner: text area, checkbox, choice list, progress bar, panel and divider. Categories group controls, layout, display, data and games. Panels are decorative elements, not yet nested layout containers.

From **My projects → Import**, choose Workshop JSON, an Android source ZIP, or a public GitHub repository/default-branch archive or direct HTTPS ZIP URL. Imported projects are stored separately from visual projects, appear in the same project list, and open in the Files / Build & export workspace. Browse folders, filter filenames, inspect and edit UTF-8 files up to 1 MiB, save changes, and re-export the complete original repository structure. Binary/non-UTF-8 files are preserved without editing. Unsafe or oversized archives are rejected. ZIP only; no authenticated Git, branch checkout, TAR extraction, Git history or automatic Gradle execution.

### Local source build (experimental)
No desktop companion, cloud service, shell process or separate build app is required by the implementation. The app bundles ECJ Java compilation, D8 DEX generation, Android API stubs, a minimal unsigned native template, and the existing on-device APK signing path.

Supported profile: one Android application module with one public, non-final, programmatic Java Activity, Java 8 subset (no lambdas), no third-party dependencies, Kotlin, custom resources/assets, native libraries, permissions, services/providers/receivers or custom Application. The compiler does not execute imported Gradle scripts; it compiles Java source directly. A generated subclass becomes the launcher and the exported package has a stable Workshop-derived identity, API 26 minimum, target 36, minimal manifest, and locally generated signature. Original package/manifest semantics and arbitrary Gradle project configurations are not reproduced. Import and editing work even when the build profile is unsupported.

Test using `examples/native-java` or the supplied Hello Workshop ZIP. Import, open the Java file, change the greeting, Save, choose Build & export → Build Android APK, then Export built APK. Save an editable archive separately. Signing keys belong to the installation: preserve the original installation for future updates.

See `docs/ROADMAP.md` for the long-term design and `docs/BUILD-VALIDATION.md` for verified results and remaining device checks.

## 0.1.3: Recursive Foundations

The ordinary Assemble palette now includes Editable Canvas and Object Inspector. The editor and standalone runner share the same object mutation service and property inspector. The normal Program rule builder can create objects in a canvas, select an object, open its properties, delete it, undo changes and explicitly save its definition. The first-level canvas supports selectable, draggable children; persistence is explicit and local. The normal project format supports these components and actions without demonstration-specific runtime code.

Import `examples/RecursiveWorkshop.workshop.json` or follow [the blank-project walkthrough](docs/RECURSIVE-AUTHORING.md). Use the normal APK exporter to build your own independent Little Workshop. See the walkthrough for the current scope and device acceptance requirements. Full nested layouts, multiple screens, reusable project-defined authoring tools and recursive standalone export remain future work.

## 0.1.4 — An Expressive Environment

A truly blank project starts with no objects and uses the full available app content area in its exported native app. The screen itself is an event and drawing destination; no container object is required. A separate Drawing Surface supports contained graphics. Both use the same normalized coordinate events and reusable path actions in the editor preview and native runtime. No drawing-app template is supplied.

Assemble includes an unobtrusive default-on relationship overlay (rule-to-object edges and binding/behavior markers), a visibility toggle, and a contextual editor for objects and the screen. Hold an object or select its labeled actions button to edit properties, rules, formula connections, duplicate it or save it as a component. Program's rule list remains default; Flow nodes offers an automatically arranged view of the same rules, including explicit If/Else and editable Repeat bodies. Both views open the shared rule editor. This is not yet a free-positioned wire editor. Variable creation adds guided value categories; existing expression-backed string storage remains compatible.

See docs/EXPRESSIVE-ENVIRONMENT.md for the feature acceptance criteria and limitations.
