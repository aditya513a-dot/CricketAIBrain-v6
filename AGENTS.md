# AGENTS.md — CricketAI Brain v6.0

> Place this file in the **project root**. OpenCode reads it automatically as project instructions.
> Language of the owner: Hinglish (Hindi in Roman script + English). Reply to the owner in simple Hinglish; keep code, comments and identifiers in English.

---

## 1. What we are building

An **Android app (Kotlin)** that automatically plays a cricket mobile game on the same phone:

- **Sees** the game screen (MediaProjection → VirtualDisplay → ImageReader).
- **Decides** each shot with a small on-device RL neural network (**ReflexBrain**, <5 ms per decision).
- **Acts** by sending touch gestures through an **AccessibilityService** (`dispatchGesture`).
- **Learns**: first from the owner's recorded gameplay (REC mode, imitation), then online from per-ball rewards (runs / wickets read from the score).
- **Coach (optional)**: a text-only LLM that gets a tiny match summary once per over and returns a strictly validated strategy JSON. It never touches the real-time path and never sees a screenshot.

Target: **Android 16 (API 36)**, built to an **APK via GitHub Actions**. Package: `com.cricketai.brain`.

Intended use: the owner's own device, single-player/offline play. Do not add anything aimed at online/multiplayer anti-cheat evasion.

---

## 2. How you (the coding agent) must work

1. **Work in the 9 steps of Section 16, in order.** Finish and verify one step before starting the next.
2. **After every step, build.** Run `./gradlew assembleDebug --stacktrace` (or `gradle assembleDebug` if no wrapper). Read the errors and fix them yourself. Do not report a step as done until the build passes.
3. **Never invent Android/AndroidX APIs.** If unsure about a signature or API level, check the official docs or the SDK sources, or write the simplest API you are certain exists. Keep `minSdk 30` in mind; guard newer APIs with `Build.VERSION.SDK_INT`.
4. **Compile-safe Kotlin only.** No truncated lines, no placeholder `TODO()` that is reachable at runtime, no unused leftovers.
5. **Small, reviewable changes.** One step = one logical commit with a clear message. Do not rewrite files that already work.
6. **Never change** the Hard Rules (Section 3), the clamps (Section 11.5) or the security rules (Section 12) without asking the owner.
7. **Ask the owner** (one short question) only when a decision is truly missing. Otherwise state your assumption in one line and continue.
8. At the end of each step, give the owner a **3–5 line Hinglish summary**: what was added, what was tested, what to check on the phone.
9. If you cannot test on a device, say so clearly and list what the owner should test manually.

---

## 3. The 6 Hard Rules (these make the old "screen glitch + touch dead" bug impossible)

- **R1** Only **one** full-screen touchable window may ever exist: the CAL (calibration) screen, and only during calibration. When CAL ends, the window is removed.
- **R2** The visual layer (REC pad graphics, crosshair, status) is **always** `FLAG_NOT_TOUCHABLE`. Never toggle that flag.
- **R3** Every interactive control (bubble, radial menu, AIM pad, A/B/X/Y, dialogs) is its **own small window**, exactly the size of the control. Touches outside a control must always reach the game.
- **R4** VirtualDisplay is recreated only when width/height change by **> 8 px** AND **≥ 2 s** have passed since the last recreate. Mismatched frames are simply closed.
- **R5** Every gesture sequence carries a **monotonic token** (`sequenceToken.incrementAndGet()`). A mode change or reset cancels all stale sequences. Service destroy cancels everything.
- **R6** **Volume Down = instant pause/resume.** AI gestures stop; vision keeps running.

Also: never toggle `FLAG_NOT_TOUCHABLE` around gestures (`dispatchGesture` bypasses overlays, so it is not needed).

---

## 4. Tech stack and versions (locked)

| Item | Value |
|---|---|
| Language | Kotlin 2.0.21 |
| Android Gradle Plugin | 8.7.0 |
| Gradle | 8.10.2 |
| JDK | 17 (Temurin) |
| compileSdk / targetSdk | 36 |
| minSdk | 30 |
| namespace | `com.cricketai.brain` |
| versionCode / versionName | 6 / "6.0" |
| UI | Plain Views / WindowManager overlays. **No Compose, no XML-heavy screens, no native/NDK code.** |

`gradle.properties` additions:
```properties
android.nonTransitiveRClass=true
android.defaults.buildfeatures.buildconfig=true
```

Dependencies (keep it minimal):
```groovy
implementation 'androidx.core:core-ktx:1.15.0'
implementation 'androidx.activity:activity-ktx:1.9.3'
implementation 'androidx.appcompat:appcompat:1.7.0'
implementation 'com.google.android.material:material:1.12.0'
implementation 'androidx.security:security-crypto:1.1.0-alpha06'   // SecureKeyStore
implementation 'com.squareup.okhttp3:okhttp:4.12.0'                  // Coach HTTP
```
The neural network is hand-written Kotlin (small float arrays). **Do not add TensorFlow/PyTorch/ML libraries.** If an OCR library is ever needed for `ScoreOcr`, ask the owner first (default is lightweight pixel-diff/digit template matching on the score region).

---

## 5. Architecture

```
MainActivity (transparent, one-shot)
  → permission checks → start BubbleService → finish()

BubbleService (foreground)
  └─ BubbleController: small draggable bubble; tap = radial menu (own small window)

HumanTouchAccessibilityService
  ├─ GestureSequencer   (sequenced dispatch + tokens)
  ├─ VisionEngine       (MediaProjection, single VirtualDisplay)
  ├─ AgentLoop          (30 FPS decide loop on its own HandlerThread)
  └─ Volume-Down kill switch (flagRequestFilterKeyEvents)

OverlayManager — single owner of ALL windows
  ├─ VisualLayer        full-screen, NEVER touchable
  ├─ ControlWindow      factory for small touchable windows
  ├─ RecPadController   AIM + A/B/X/Y as separate windows
  └─ CalibrateController modal, only in CAL mode

ReflexBrain  (thread-safe singleton): RL policy · REC bootstrap · reward updates
CoachAgent   (text-only LLM): per-over summary → strict JSON → clamp → apply
```

### Overlay window map
| Window | Size | Touchable | Exists |
|---|---|---|---|
| Bubble | 64×64 dp | yes | always |
| Radial menu | menu bounds only | yes | on bubble tap, removed on dismiss |
| CAL screen | full-screen | yes | **only in CAL mode** (sole R1 exception) |
| Visual layer | full-screen | **never** | during REC/PLAY |
| AIM pad | AIM rect only | yes | REC mode |
| A / B / X / Y | button size only | yes | REC mode |
| Status chip | small | no | during PLAY/REC |

### Threading
- **Main thread**: UI only (bubble, menus, CAL).
- **Vision thread** (HandlerThread): ImageReader callbacks → pixel reads → latest frame into an `AtomicReference`. No heavy work.
- **Agent thread** (HandlerThread): 30 FPS loop → read latest frame → features → brain → gesture dispatch.
- **IO executor**: model save/load, CSV append, backups.
- **CoachExecutor** (single thread): all coach network calls, fire-and-forget, never blocks AgentLoop.
- **ReflexBrain**: `@Volatile` instance + double-checked locking in `getInstance(context)`; every public method `synchronized`.

### State machine
```
IDLE → CALIBRATING → IDLE
IDLE → RECORDING → IDLE          (samples saved + imitation training)
IDLE → PLAYING ⇄ PAUSED          (Volume Down toggles)
any state → EXIT via bubble      (all windows + projection cleaned up)
```

---

## 6. ReflexBrain (RL)

- **State**: 16 features — meter color/position, ball trajectory, shot history, score, wickets, over, run-rate (`FeatureExtractor`).
- **Actions**: 8 discrete shots — `2` defend, `3` straight, `4` off, `5` leg, `6` loft cut, `7` loft drive, `8` leg flick, `9` straight ground.
- **Network**: small MLP (16 → 8 hidden → 8 softmax). Hand-written forward/backward in Kotlin.
- **Bootstrap**: REC-mode samples → supervised/imitation training.
- **Online RL**: `policyGradientUpdate(state, action, reward)` after every confirmed ball. `lr = 0.001`, `γ = 0.95`. Exploration ε-greedy, `ε = 0.1` while learning.
- **Persistence**: `cricket_brain_weights_v6.bin` + JSON metadata (over count, runs, wickets, lr, ε).
- **How the Coach strategy is applied (decided):**
  - Action selection uses *biased* probabilities: `p'[a] ∝ p[a] × shot_bias[a]`, then renormalise.
  - `aggression` shifts probability mass between loft shots (6, 7) and ground shots (2, 3, 4, 5, 8, 9).
  - `timing_offset_ms` is added to the gesture release time.
  - **The RL update must use the raw (unbiased) policy output**, never the biased one, otherwise the brain "learns" the coach's bias.
- Per-decision budget: **< 5 ms**. No allocations in the hot path where avoidable.

---

## 7. RewardDetector (noise-hardened)

- **2-frame debounce**: a score sample is confirmed only when two consecutive reads (~500 ms apart) are identical. One bad OCR frame must never touch the weights.
- **Impossible-delta guard**: a confirmed jump of **> 7 runs** on one ball is rejected and logged ("suspicious score jump").
- **Wicket detection**: the stumps-region change must also persist for 2 consecutive frames before the −50 penalty applies.
- **Reward** = `+runs` (score diff) · `−50` per confirmed wicket · small timing bonus/penalty from meter quality.
- The score region is an extra calibration point (`SCORE_REGION`) marked by the owner in CAL mode.

---

## 8. ModelStore (backup / safety)

```
filesDir/models/
  ├─ active/
  │   ├─ weights.bin
  │   ├─ strategy.json
  │   └─ metadata.json
  ├─ named/                    user-named manual saves
  └─ pre_rl_safety-<ts>/       auto safety snapshots (keep last 3)
```
- When PLAY starts, take a safety snapshot **before the first RL update of the session**.
- Model Manager has **"Undo last training"** = one-tap restore of the latest safety snapshot.
- Rotate: keep only the 3 most recent safety snapshots.

---

## 9. Coach (text-only LLM)

### Privacy contract
- Never send screenshots, frames, pixels or weights. Payload = score, wickets, overs, last 6 balls only.

### Request model
```kotlin
data class CoachRequest(
    val score: Int,
    val wickets: Int,
    val overs: Float,
    val lastSix: List<BallOutcome>
)
data class BallOutcome(
    val shot: Int,
    val runs: Int,
    val wicket: Boolean,
    val timingErrorMs: Int   // signed avg meter timing error for that ball; gives timing_offset_ms real meaning
)
```

### Prompt template
```
T20 match. Score: {score}/{wickets} in {overs} overs.
Last 6 balls (shot code -> runs, W=wicket, timing error in ms):
ball 1: {shot} -> {runs} ({timingErrorMs} ms)
...
ball 6: {shot} -> {runs} ({timingErrorMs} ms)

Reply ONLY as JSON, no prose, no markdown:
{"timing_offset_ms": <int>, "aggression": <double>,
 "shot_bias": {"2":<w>,"3":<w>,"4":<w>,"5":<w>,"6":<w>,"7":<w>,"8":<w>,"9":<w>}}
```

### Strict schema
Every field required, every type verified. Missing or wrong-typed anything → **reject the whole response**. Strip ```json fences before parsing.

### Hard clamps (applied AFTER parsing, in `StrategyConfig`)
| Field | Range | Fallback |
|---|---|---|
| `timing_offset_ms` | −50 … +50 | 0 |
| `aggression` | 0.0 … 1.0 | 0.5 |
| `shot_bias[w]` | 0.0 … 3.0 | 1.0 |
| NaN / Infinity | reject field | default |

### Fail-safe
- Parse fail / schema fail / clamp exception / timeout / network error → **nothing changes**; previous strategy keeps running; only a log line is written.
- On app start, load the last saved `strategy.json`. If none ever succeeded: `Strategy.DEFAULT` (offset 0, aggression 0.5, all biases 1.0). **The app must work fully without the coach.**

### Async rules
- `AgentLoop` only does a `@Volatile` read of `StrategyConfig.current()`.
- On over completion, `GameState` fires a request into `CoachExecutor` (fire-and-forget).
- **Single-flight**: at most one call in flight; a new over while one is pending skips the new request.
- OkHttp: `connectTimeout 3 s`, `readTimeout 5 s`.
- Accepted response → `StrategyConfig.applyCandidate(json)` → validate → clamp → activate → persist.
- Provider-agnostic: keep the API URL and model name as plain constants in one place so they are easy to change (Gemini Flash / GPT-4o-mini class model).

---

## 10. Security — API key

- The key **never** enters the APK, the repo, GitHub Actions, `BuildConfig`, or any `BuildVars.kt`.
- The owner enters it once at runtime via the radial-menu **"Coach Key"** option (small overlay dialog with EditText + Save, its own small window per R3).
- Stored in `EncryptedSharedPreferences` (`core/SecureKeyStore.kt`, AES-256-GCM via Android Keystore).
- `CoachAgent` reads the key at call time; if missing, skip the call and show a short message via the bubble.
- Never log the key. Never put it in crash/log buffers.

---

## 11. Android 16 (API 36) specifics

1. **Foreground service type is mandatory.**
   ```xml
   <service android:name=".vision.VisionEngine"
       android:foregroundServiceType="mediaProjection"
       android:exported="false" />
   ```
   ```kotlin
   startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
   ```
   Also declare the matching foreground-service permissions in the manifest.
2. **MediaProjection consent is single-use**: each session needs a fresh `createScreenCaptureIntent()` result and registers its own `MediaProjection.Callback` (`onStop` → full cleanup).
3. **Overlay permission**: check on first run; if missing, deep-link to `ACTION_MANAGE_OVERLAY_PERMISSION`.
4. **Edge-to-edge enforced**: overlays use `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS`.
5. **Predictive back**: `android:enableOnBackInvokedCallback="true"` in the manifest (needed for the CAL screen).
6. Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`.
7. `accessibility_config.xml`: `canPerformGestures="true"`, `flagRequestFilterKeyEvents` (Volume Down kill switch), no window-content retrieval unless truly needed.

---

## 12. Build and CI

Because the owner now works in VS Code with a real terminal, **generate the Gradle wrapper locally** and use it:
```bash
gradle wrapper --gradle-version 8.10.2 --distribution-type bin
git add gradlew gradlew.bat gradle/wrapper/
git update-index --chmod=+x gradlew
```
Then CI should use `./gradlew assembleDebug`. If Gradle is not installed locally, fall back to `gradle assembleDebug` in CI with `setup-gradle` (`gradle-version: '8.10.2'`).

`.github/workflows/build_apk.yml`:
```yaml
name: Build CricketAI APK
on:
  push:
    branches: [ main, master ]
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          java-version: '17'
          distribution: 'temurin'
      - name: Setup Android SDK
        uses: android-actions/setup-android@v3
      - name: Setup Gradle
        uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.10.2'
      - name: Build Debug APK
        run: ./gradlew assembleDebug --stacktrace
      - name: Upload APK
        uses: actions/upload-artifact@v4
        with:
          name: CricketAIBrain-APK
          path: app/build/outputs/apk/debug/app-debug.apk
          if-no-files-found: error
```
No CI secrets are needed (the coach key is entered at runtime).

---

## 13. File plan

```
CricketAIBrain/
├─ AGENTS.md
├─ .github/workflows/build_apk.yml
├─ settings.gradle
├─ build.gradle
├─ gradle.properties
└─ app/
   ├─ build.gradle
   └─ src/main/
      ├─ AndroidManifest.xml
      ├─ java/com/cricketai/brain/
      │  ├─ MainActivity.kt
      │  ├─ core/        AppState.kt · LogBuffer.kt (400-line ring buffer + share) · Prefs.kt · SecureKeyStore.kt
      │  ├─ accessibility/ HumanTouchAccessibilityService.kt
      │  ├─ vision/      VisionEngine.kt · FrameAnalyzer.kt · Calibration.kt (+SCORE_REGION) · ScoreOcr.kt
      │  ├─ overlay/     OverlayManager.kt · ControlWindow.kt · VisualLayer.kt · BubbleController.kt
      │  │               RadialMenuController.kt (+ "Coach Key") · CalibrateController.kt · RecPadController.kt
      │  ├─ brain/       ReflexBrain.kt · FeatureExtractor.kt · ModelStore.kt · TrainingLog.kt
      │  ├─ agent/       AgentLoop.kt · GestureSequencer.kt · GameState.kt (over tracking, last-6 ring buffer) · RewardDetector.kt
      │  └─ coach/       CoachAgent.kt · CoachExecutor.kt · PromptBuilder.kt · StrategyConfig.kt
      └─ res/            layouts, values, xml/accessibility_config.xml, ic_launcher
```

---

## 14. Build order (do these in order; build + verify after each)

| Step | Files | Done when |
|---|---|---|
| **1** | `settings.gradle`, root `build.gradle`, `gradle.properties`, `app/build.gradle`, `AndroidManifest.xml`, `accessibility_config.xml`, `build_apk.yml`, Gradle wrapper | Empty app builds: `./gradlew assembleDebug` passes |
| **2** | `core/*` (AppState, LogBuffer, Prefs, SecureKeyStore) + `ReflexBrain.kt` | Builds; unit tests for forward pass, softmax sums to 1, save/load round-trip |
| **3** | `HumanTouchAccessibilityService.kt` + `GestureSequencer.kt` | Builds; token cancel-all logic covered by a unit test |
| **4** | `VisionEngine.kt`, `FrameAnalyzer.kt`, `Calibration.kt`, `ScoreOcr.kt` | Builds; R4 (8 px + 2 s) logic isolated and unit-tested |
| **5** | `OverlayManager`, `ControlWindow`, `VisualLayer`, `BubbleController`, `RadialMenuController` (+ Coach Key dialog) | Builds; R1–R3 verifiable by reading the window flags |
| **6** | `CalibrateController` (incl. score region, SKIP POINT) | Builds; CAL window removed on finish |
| **7** | `RecPadController`, `TrainingLog`, `ModelStore` (safety backups + rollback) | Builds; backup rotation (keep 3) unit-tested |
| **8** | `AgentLoop`, `GameState`, `RewardDetector` (debounce + guards) | Builds; debounce and >7-run guard unit-tested |
| **9** | `CoachAgent`, `CoachExecutor`, `PromptBuilder`, `StrategyConfig`, `MainActivity`, res files, final wiring | Builds; StrategyConfig clamp + schema tests pass; app runs without a key |

Unit-test the pure logic (brain math, clamps, schema validation, debounce, backup rotation, token cancel). Anything needing a real device (overlays, gestures, projection) is listed for the owner to test manually.

---

## 15. Code conventions

- Kotlin official style, 4-space indent, meaningful names, small functions.
- No global mutable state except the documented singletons (`ReflexBrain`, `StrategyConfig`, `OverlayManager`).
- Every `WindowManager.addView` has a matching `removeView` path; clean up on mode change and on service destroy.
- Every `HandlerThread`, `ImageReader`, `VirtualDisplay`, `MediaProjection` is released in a single, ordered `cleanup()`.
- No blocking calls on the main thread or the agent thread.
- Log through `LogBuffer` (never `println`). Never log secrets.
- Comments in English, short, explain *why* not *what*.

## 16. Never do

- Never add a full-screen touchable window outside CAL mode.
- Never toggle `FLAG_NOT_TOUCHABLE`.
- Never send images, frames or weights to any network service.
- Never put an API key anywhere except `SecureKeyStore`.
- Never let a coach response change anything without validation + clamping.
- Never let an RL update run without a safety snapshot for that session.
- Never add heavy ML/OCR libraries or native code without asking.
- Never push, force-push or delete branches without the owner's OK.

## 17. First task for you

Start at **Step 1**. Create the project skeleton, generate the Gradle wrapper, make `./gradlew assembleDebug` pass, then summarise in Hinglish and wait for the owner's go-ahead before Step 2.
