# Video horizontal mirror rendering correction

## Goal and approval

User reported that commit `57831cb71455f4312ada6fb6913c80fe9c4edf7b` changed neither EXO nor MPV pixels. User confirmed horizontal mirror is needed only for EXO in this delivery. Preserve menu/subtitle/OSD direction and all protected pre-existing dirty paths; do not add MPV mirror behavior.

## Evidence and bounded design

- Previous Leanback/Mobile implementation only set `View.scaleX` on `PlayerView.getVideoSurfaceView()`. Device preferences showed Surface output (`render=0`) and EXO enhanced compatibility; native engines force Surface in `PlaybackActivity.getRender()`. These facts support the observed ineffective View transform; no pixel-success claim was made for that version.
- Bundled Media3 source `third_party/maven/androidx/media3/media3-effect/1.11.0-alpha01-fongmi/*sources.jar`, `ScaleAndRotateTransformation` implements a frame vertex-matrix transform and accepts negative horizontal scale. Use this existing effect, independently composed with the requested LUT chain in `ExoPlayerEngine`.
- Alternatives: retain View negative scaling (already failed on the reported device); flip entire PlayerView or swap native output blindly (can mirror subtitle/UI); add MPV filter and output transitions (extra native lifecycle/performance surface). Selected approach uses existing public Media3 effects for EXO only; MPV remains unchanged.

## Implementation

- UI button delegates to `PlayerManager` and syncs button state from the active service after Surface attachment. Removes the ineffective View transform.
- EXO adds horizontal frame transform to its own effect chain; LUT add/clear cannot erase mirror. Tunneling is disabled only for the mirror session using the existing per-build fallback argument. Mirror requests Texture output without persisting render preferences; a normal rebuild restores the original route when disabled.
- EXO receives a Media3 frame transform and manages it independently from LUT effects. Only EXO exposes the mirror action; MPV and IJK behavior remains unchanged.
- EXO mirror sessions use the existing output rebuild path to avoid applying video effects to an unsupported tunneled session. Closing mirror returns to the user's configured render mode without persisting an output preference.
- No dependency, native binary, package ID, namespace, workflow or permanent playback preference changes.

## Verification status / acceptance

- Focused Java compilation passed for both Android products with the repository's existing environment-only Chaquopy setup task excluded: `:app:compileLeanbackArm64_v8aDebugJavaWithJavac` and `:app:compileMobileArm64_v8aDebugJavaWithJavac`.
- These were Java/resource compile targets, not full APK/native builds. No new APK was built or installed.
- Required real-device acceptance: EXO displays an asymmetric frame mirrored/restored, subtitles/OSD/menu remain upright; test toggling while playing/paused, LUT updates, closing restores configured output, and changing to MPV/IJK hides/does not expose mirror. No visual success is asserted until device testing.

## Recovery anchor

Base: `57831cb71455f4312ada6fb6913c80fe9c4edf7b` on main. Rollback by reverting the atomic mirror-render-fix commit, leaving the prior button implementation intact. Protected initial dirty files: README.md, docs/mobile-player-netdisk.md and seven .codex tracked deletions. Native assets unchanged.

Current status: EXO-only mirror and netdisk implementation committed together as `f78ad3d4b550cb26cfd4ae8b10568c99951dbed1`, with annotated local tag `recovery/mirror-render-fix/20261215031924-f78ad3d4b550`. Leanback and Mobile Java compilation passed. APK build, installation, and pixel-level/device acceptance remain pending. No push performed.

Rollback anchor: original mirror-button implementation is commit `57831cb71455f4312ada6fb6913c80fe9c4edf7b`. Reverting the whole new commit also removes netdisk changes; disabling only the mirror requires a targeted follow-up patch rather than reverting the entire commit. Preserve the protected initial dirty paths.
