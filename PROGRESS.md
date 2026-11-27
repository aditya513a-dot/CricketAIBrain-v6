# PROGRESS — CricketAI Brain v6.0
Updated: 2026-11-27

## Status
- Step 1: DONE (skeleton, Gradle wrapper, manifest, resources, CI workflow).
- Step 2: DONE (core/AppState, LogBuffer, Prefs, SecureKeyStore + brain/ReflexBrain).
  - Tests: 21 JVM unit tests green (softmax sum, forward pass, zero-weight uniform,
    save/load round-trip, ring buffer cap 400, AppState transitions).
  - CI: PASS — run 45796030758.
- Step 3: DONE (HumanTouchAccessibilityService + GestureSequencer, R5 token cancel-all).
  CI: PASS — run 45810345008, commit abf84b5.
- Step 4: DONE (VisionEngine, Calibration, FrameAnalyzer with R4 throttle, ScoreOcr).
  CI: PASS — run 45812262327.
- Step 5: DONE (OverlayManager, ControlWindow, VisualLayer, BubbleController,
  RadialMenuController + Coach Key EncryptedSharedPreferences dialog).
  CI: PASS — run 45859796463.
- Step 6: DONE (CalibrateController with SCORE_REGION + SKIP POINT).
  CI: PASS — run 45875991176.
- Step 7: DONE (RecPadController, TrainingLog, ModelStore, StrategyConfig + unit tests).
  - Tests run without any Android Context: File baseDir constructors, real org.json
    on the unit-test classpath, ModelStore.awaitIdle() for deterministic IO.
  - CI: PASS — run 45888622425, commit cb0fb8d.
- Step 8a: DONE (pure agent core, no Android imports).
  - `agent/FrameBus.kt` — `GameFrame` + single-slot FrameBus (vision → agent bridge,
    rowStride-safe pixel reads).
  - `brain/FeatureExtractor.kt` — 16-feature state vector (meter position/RGB, ball
    x/y/dx/dy, last shot/runs/wicket, score, wickets, overs, run rate, balls since wicket).
  - `agent/GameState.kt` — over tracking, last-6 ring buffer, wicket counters,
    `Prefs` persistence, monotonic `ballId` duplicate guard.
  - `agent/RewardDetector.kt` — 2-frame score debounce, >7-run reject + log,
    3-repeat baseline resync, backwards-score resync, 2-frame edge-triggered wicket,
    reward = runs − 50×wicket ± timing bonus, `armDotBall()`.
  - `agent/ShotPlanner.kt` — coach-biased ε-greedy selection, unbiased `rawProbs`
    kept for RL, 4×2 shot grid, clamped `timing_offset_ms`.
  - `agent/AgentLoop.kt` — pure `AgentCycle`/`AgentPhase`/`AgentStep` (one DECIDE per
    ball, min gap, pause → CANCEL). Android orchestrator comes in 8c.
  - `CalibrationData` gained a trailing `meterRegion` default (old callers unaffected).
  - Tests: 61 new JVM cases (FrameBus 7, FeatureExtractor 9, GameState 10,
    RewardDetector 19, ShotPlanner 8, AgentCycle 8) → 120 total.
  - CI: PASS — run 45953258258, commit 3b5e77b.
- Step 8b/8c: DONE (AgentLoop orchestrator, FrameBus, PauseSync).
  - `core/AppState.kt` — process-wide `AppState.shared` singleton (+ test reset hook);
    CAL and radial-menu controllers now share it.
  - `core/PauseSync.kt` — pure Volume-Down ↔ AppState bridge (R6).
  - `vision/Calibration.kt` — `saveToPrefs` / `fromPrefs` / `isCalibrated` for every
    region plus screen dimensions; CAL now persists the same shape the agent reads.
  - `brain/ModelStore.kt` — `createSafetySnapshot(..., onComplete)` reports the
    snapshot dir on the IO thread, null on failure/shutdown.
  - `vision/VisionEngine.kt` — publishes packed frames into `FrameBus`, clears it on
    cleanup, notification channel + manifest `mediaProjection` service declaration.
  - `agent/FrameBus.kt` — `FramePacker` handles row padding / pixel strides.
  - `agent/AgentEngine.kt` — pure PLAY-session core: one decision per ball, reward
    polling, RL deferred until the safety snapshot succeeds (stale tokens ignored,
    retry backoff), pause/cancel/resume, over tracking, meter timing error.
  - `agent/AgentRuntime.kt` — Android `AgentLoop` (HandlerThread + 30 FPS tick),
    `GestureSink` / `AccessibilityGestureSink`, AppState lifecycle wiring.
  - `accessibility/HumanTouchAccessibilityService.kt` — owns the AgentLoop, Volume
    Down drives both the pause flag and the shared state machine.
  - `vision/ScoreOcr.kt` — deprecated in favour of `RewardDetector`.
  - Tests: SharedState/PauseSync, Calibration prefs round-trip, FramePacker,
    AgentEngine (snapshot gating, deferred RL, stale tokens, retry, pause, stray
    reward, dot ball, wicket, over completion, meter timing), ModelStore callback.
  - CI: PASS — run 46014377862, commit 743c026.
- Repo: aditya513a-dot/CricketAIBrain-v6 (private). Old public repo untouched.

## CI note (differs from AGENTS.md)
android-actions/setup-android@v3 is broken on current runners ("tools" package
removed). Workflow finds sdkmanager, exports ANDROID_HOME/ANDROID_SDK_ROOT,
accepts licenses, installs platforms;android-36 + build-tools;36.0.0, then runs
./gradlew assembleDebug and ./gradlew testDebugUnitTest.

## Next
- Step 8d/8e (RecPad reward window, PLAY menu wiring) as agreed.
- Step 9: CoachAgent, CoachExecutor, PromptBuilder, StrategyConfig wiring, res files.

## Rule from now on
Every step: keep ./gradlew testDebugUnitTest in build_apk.yml, commit + push,
and stop only after CI is green.
