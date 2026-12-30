# TickCam 1.4.0 — Minecraft 1.21.11 (Fabric)

This repository contains the TickCam source project and a GitHub Actions build workflow.

## Build it with GitHub Actions

1. Create a new GitHub repository and upload the **contents** of this folder to its root. `build.gradle`, `gradle.properties`, `settings.gradle`, `src/`, and `.github/` should be visible at the top level.
2. Push/commit the files to GitHub. The workflow named **Build TickCam** starts automatically. You can also start it from the repository's **Actions** tab using **Run workflow**.
3. Open the successful workflow run and download the artifact named `tickcam-1.4.0-minecraft-1.21.11`.
4. Extract the downloaded artifact ZIP. Install `tickcam-1.4.0.jar` in the `mods` folder of a Minecraft **1.21.11 Fabric** profile.

The workflow installs Gradle 9.9.4 and Java 21 itself, so this project does not need a Gradle wrapper to build in GitHub Actions. It also checks that the built JAR contains Fabric metadata and the main mod/mixin classes before uploading it.

## Local build

With Java 21 and Gradle 9.9.4 installed, run:

```bash
gradle --no-daemon clean build
```

The distributable (remapped) JAR is `build/libs/tickcam-1.4.0.jar`. Do not install the `*-dev.jar` file if one is also present.

## Recording requirements

TickCam invokes **FFmpeg** to encode video, decode sound files, and play recordings. Install FFmpeg and make sure `ffmpeg` is available on `PATH`, or place `ffmpeg.exe` in the game's `tickcam` folder. FFmpeg is not bundled with this source project.

## Target versions

- Minecraft: 1.21.11
- Java: 21
- Fabric Loader dependency: 0.20.1
- Yarn mappings: 1.21.11+build.4
- Fabric API: 0.141.7+1.21.11
- Fabric Loom: 1.20.2

The source and workflow have been reviewed and the JSON metadata has been validated, but this environment could not download Gradle dependencies to perform a full compile. The GitHub Actions run is the actual build verification; use the JAR only if that run succeeds.
