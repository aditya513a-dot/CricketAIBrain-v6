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
- Step 8 (8a-8e): DONE (pure agent core + orchestrator + RecPad reward window + PLAY menu wiring).
  - `agent/PlayMode.kt` — pure PLAY menu matrix (START/PAUSE/RESUME/STOP/BLOCKED),
    `TickStateResolver` so PAUSED stays an active session (no new safety snapshot
    on resume) and a stale Volume-Down flag still freezes gestures.
  - `agent/RewardPad.kt` — pure reward-pad model: arm a shot, submit 0/1/2/3/4/6/W,
    clamp runs, reject stray taps, monotonic feedback ids.
  - `agent/RecSampler.kt` — real 16-feature REC samples from FrameBus + feature
    extractor (replaces placeholder zero state).
  - `brain/ImitationBootstrap.kt` — filtered supervised bootstrap after REC.
  - `brain/TrainingLog.kt` — separate feedback JSONL + read-back + validation.
  - `overlay/RecPadController.kt` — bounded REWARD_PAD window, ARMED/result flow,
    R3 windows for AIM + A/B/X/Y + reward pad.
  - `overlay/ModeController.kt` — REC/PLAY start-stop wiring, visual layer +
    status chip, Volume-Down pause sync, imitation on IO executor.
  - `overlay/RadialMenuController.kt` + `RadialMenuModel.kt` — dynamic menu labels
    (PLAY/PAUSE/RESUME/STOP REC/STOP PLAY) and action routing.
  - `overlay/StatusChipController.kt` + `StatusChipModel.kt` — non-touchable chip.
  - `overlay/OverlayWindowSpec.kt` / `ControlWindow.kt` — REWARD_PAD role and a
    not-touchable control option for the status chip. Also fixed a pre-existing
    CAL crash: `ControlWindow` routes the CAL role through `calScreen()` instead
    of the bounded control factory (which rejects full-screen roles).
  - `agent/AgentRuntime.kt` — tick state from PlayMode, persist active model on
    stop (keeps the live coached strategy), live status refresh on reward.
  - Tests: PlayMode, RewardPad, RecSampler, ImitationBootstrap, RadialMenuModel,
    StatusChipModel, PlaySessionSafety (snapshot-before-RL), TrainingLog feedback,
    OverlayWindowSpec REWARD_PAD/status chip. Expected +50 cases.
  - CI: PASS — run 46044981147, commit 2883379.
- Step 9: DONE (CoachAgent, CoachExecutor, PromptBuilder, StrategyConfig wiring, overlay permission launch).
  - `coach/CoachRequest.kt` — text-only payload (score, wickets, overs, last 6 balls).
  - `coach/PromptBuilder.kt` — compact prompt, no image/pixel data.
  - `coach/CoachAgent.kt` — transport abstraction, fence stripping, strict schema/type
    verification, key read at call time (never logged), fail-safe null on any error.
  - `coach/OkHttpTransport.kt` — production transport (3s connect, 5s read).
  - `coach/CoachExecutor.kt` — single-flight, own single thread, apply + persist on success.
  - `brain/StrategyConfig.kt` — number-type tolerant clamps (Number -> value).
  - `MainActivity.kt` — overlay permission check + deep-link + finish.
  - `agent/AgentRuntime.kt` — coach executor wired; requestOver fired on over completion.
  - Tests: PromptBuilder, CoachAgent, CoachExecutor, StrategyConfig (clamps/schema).
  - CI: PASS — run 46050408494.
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
- All build-order steps (1-9) complete. Ready for device testing (overlays, gestures,
  projection, coach with a runtime-entered key).

## Rule from now on
Every step: keep ./gradlew testDebugUnitTest in build_apk.yml, commit + push,
and stop only after CI is green.
