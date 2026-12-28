# Skynet v0.9: FR-27…FR-44, implementation plan

Baseline: v0.8.0 (`9a2c53e`), 506 unit tests, FR-01…26 done (`docs/FR_PLAN.md`).
Same rules as before: **TDD** (failing JVM test first) and **DRY** (one policy, one place). Every new
capability goes through `exec.Coordinator`, `exec.Risk`, `exec.Untrusted` and `core.Resources`.
None of them may add a cloud dependency: everything stays on the phone.

## Non-functional budgets (apply to every FR)

| Budget | Target | How it's checked |
|---|---|---|
| **Frame time** | Skynet screens and overlays hold **60 fps** (≤16.6 ms per frame, p95), with no frame over 32 ms during animations | Debug "Frames" readout using `FrameMetrics` / `Choreographer`; a JVM test keeps `onDraw` paths allocation-free (pure geometry helpers) |
| **Overlay cost** | Cursor overlay draws in ≤2 ms per frame; **detached** (no view, no animator) when idle | `CursorController` test: idle state holds no animator; detaches after the hide animation |
| **Air cursor latency** | Hand landmark → pointer update at the next vsync; rendering interpolates at 60 fps between camera frames (~30 fps) | `OneEuroFilter` and `PointerPredictor` unit tests with a fake clock |
| **Battery** | **Zero idle cost** for new features: no new alarms, wakelocks or polling unless the feature is active. Banking-mode polling runs only while paused, ≤1 Hz, ends after 30 min. Voice ID runs only after a wake-word hit | `PowerLedger` (Debug) counts wakeups and polls per feature; tests assert pollers stop |
| **Memory** | New models load on demand and register with `Resources` | `ResourcesTest`-style tests |

## Research basis (published, proven work we borrow from)

| Paper / source | What we take | FR |
|---|---|---|
| **ReAct** (Yao et al., ICLR 2023) | Interleaving reasoning with acting: a short thought before each screen op | 36 |
| **Reflexion** (Shinn et al., NeurIPS 2023) | After a failed step, write a one-line lesson to memory and retry with it in context | 36, 39 |
| **Mobile-Agent-v2** (Wang et al., NeurIPS 2024) | Separate planning, decision and reflection roles; track progress against the plan; recover from wrong taps | 36 |
| **AutoDroid** (Wen et al., MobiCom 2024) | App memory as UI-transition knowledge; prune the UI tree to the elements that matter (much smaller prompts, so faster prefill on-device) | 37, 39 |
| **AppAgent** (Zhang et al., 2023) | Learn an app from a human demonstration; describe elements by role/label, not coordinates | 40 |
| **Set-of-Mark prompting** (Yang et al., 2023) | Numbered marks on candidate elements; the model answers with a number, not free text | 37 |
| **Ferret-UI** (You et al., ECCV 2024) | Look only at the region that matters (icon crops) instead of the whole screen | 38 |
| **1€ (One Euro) filter** (Casiez et al., CHI 2012) | Jitter-free and low-lag pointer smoothing: an adaptive low-pass filter with a speed-based cutoff | 34 |
| **Fitts's law** (Fitts 1954; MacKenzie 1992) | Cursor travel time scales with log₂(distance/size + 1), clamped to 120–260 ms | 31 |
| **ECAPA-TDNN** (Desplanques et al., Interspeech 2020) / **WeSpeaker** (Wang et al., ICASSP 2023) | On-device speaker embeddings + cosine scoring for Voice ID (run through sherpa-onnx's speaker-embedding extractor, which is already vendored) | 41 |
| **OpenUltron / OpenPhoneUse** (README) | Screen budget + "keep going", touch to take over, auto-off when idle or locked, never type into password boxes | 30, 32, 33, 35 |

## Requirements

### G9 Coexist with banking and UPI apps
| ID | Requirement |
|---|---|
| FR-27 | A user-editable list of protected apps (default: BHIM `in.org.npci.upiapp`; one-tap suggestions for PhonePe, GPay, Paytm and installed bank apps). Skynet never navigates, reads or taps inside a protected app (Preflight blocks it with a handoff). |
| FR-28 | **Step aside:** before Skynet opens a protected app (Pay / OpenApp), and the moment one comes to the front otherwise, Skynet genuinely turns its accessibility service off (`disableSelf`). This is not hiding: the protected app sees the true state. Gestures that need accessibility pause and say why. |
| FR-29 | **Come back:** when the protected app leaves the front (UsageStatsManager events, polled ≤1 Hz only while stepped aside, at most 30 min), Skynet turns accessibility back on with the adb `WRITE_SECURE_SETTINGS` grant. Without the grant it posts one notification, "Skynet paused for BHIM · Turn back on". Logged to the audit log. |
| FR-30 | Never type into, read or speak the contents of password fields (`isPassword`) or OTP/PIN fields; hand off instead. Applies to every source. |

### G10 A visible agent you can always take over
| ID | Requirement |
|---|---|
| FR-31 | **Agent cursor:** before every screen tap, type, scroll or drag, an overlay pointer glides to the target (Fitts timing), shows a short label ("Tapping *Search*"), acts, and shows a ripple. Built-in fast actions (volume, back) show no cursor. Respects the system animation scale. 60 fps. |
| FR-32 | **Touch to take over:** any touch by the user while the agent works pauses it at once ("Your turn"), with Resume and Stop on the card. |
| FR-33 | **Auto-off:** an agent session ends after 5 min with no progress or when the screen locks, and releases its resources. |
| FR-34 | **Air cursor** (gesture mode, opt-in): the index fingertip moves the pointer (1€ filter, edge gain so the whole screen is reachable). Pinch = tap, pinch-hold = long-press or drag, two-finger up/down = scroll, fist = exit. 60 fps rendering with prediction between camera frames. Mirror-aware and rotation-aware. |

### G11 Navigate the whole phone
| ID | Requirement |
|---|---|
| FR-35 | **Screen budget:** an agent task looks at up to N screens (default 8, setting 4–20), then asks "Keep going?" by voice and on the card. |
| FR-36 | **Plan, act, reflect:** a short plan (≤5 subgoals) up front; each step checked by the existing Verifier; on a failure, one reflection line, replan, and back out of dead ends (≤2 Backs). The plan and progress are shown on the card. |
| FR-37 | **Compact, numbered screen:** prune the accessibility tree to the interactive, visible, labelled elements (plus parents for context), number them (Set-of-Mark style), and cap the tokens. Target: ≥40% fewer prompt tokens than v0.8 on the same snapshots. |
| FR-38 | **Crop-only vision (optional):** for an interactive element with no label, describe a crop of just that element with an on-device vision model if installed (Gemma 3n). Never a full screenshot, never on secure (FLAG_SECURE) or protected-app screens. Off when no vision model is installed (degrades to the current behaviour). |
| FR-39 | **Skills:** a goal the agent completed is saved as a per-app skill (steps by element role, label and id, with parameter slots such as the search text). Next time it is replayed without the AI, each step verified; on a mismatch it falls back to the AI from that step. Skills can be listed, renamed and deleted (Memory screen). Reflection lessons are stored with the skill. |
| FR-40 | **Watch me:** "watch me" / "dekho" starts recording your own taps, typing and scrolls (accessibility events, no screenshots). "Done" saves it as a skill, with the typed text turned into a parameter. Password fields are never recorded. Replay follows FR-39. |

### G12 Only your voice
| ID | Requirement |
|---|---|
| FR-41 | **Voice ID:** enrol with 3–5 phrases. After a wake-word hit, the wake audio is checked on-device against your voiceprint, which is stored only on the phone. Modes: Off / Sensitive only (default: calls, messages, payments, unlocking, routines with those) / Everything. If it's unsure, it asks for confirmation (👍 or the card) rather than refusing. Threshold calibrated from your enrolment. |

### G13 Fast, frugal and refined
| ID | Requirement |
|---|---|
| FR-42 | **60 fps:** all Skynet screens, cards and overlays meet the frame budget. Add a Baseline Profile (`androidx.profileinstaller` + `baseline-prof.txt`) for startup and screen switches; allocation-free `onDraw`; hardware layers during animations; long lists virtualised. Debug "Frames" readout. |
| FR-43 | **Battery:** every new feature meets the zero-idle-cost budget; `PowerLedger` in Debug lists wakeups, polls, camera time and model time per feature for the last 24 h. |
| FR-44 | **UI refinement:** one design-token set (spacing 4/8/12/16/24/32, type scale, colours, corner and elevation rules) used by every screen. Clearer Home hierarchy (status → talk → what's happening → shortcuts). Consistent empty and error states. Own-UI accessibility: 48 dp touch targets, content descriptions, contrast ≥4.5:1. Motion stays subtle (≤260 ms), using `ui/neo/Motion.kt`. |

## Workstreams (parallel agents, then integration)

| WS | FRs | Owns (primary files) | Hooks it exposes |
|---|---|---|---|
| 1 Banking | 27–30 | new `safety/ProtectedApps.kt`, `safety/StepAside.kt`; `actions/A11y.kt`, `actions/JarvisAccessibilityService.kt` (foreground watch), `actions/Upi.kt`, `exec/Preflight.kt` (protected-app and password checks), Setup card, manifest (`PACKAGE_USAGE_STATS`) | `ProtectedApps.isProtected(pkg)`, `Preflight` handoff reasons `PROTECTED_APP`, `SECRET_FIELD` |
| 2 Cursor | 31–34 | new `ui/cursor/` (`CursorOverlay`, `CursorView`, `CursorController`, `Fitts`, `OneEuroFilter`, `PointerPredictor`), `gestures/AirPointer.kt`, `os/Screen.kt` (a visualiser call before each act), takeover watch | `ActionVisualizer` interface (`before(target, label)`, `after(ok)`) |
| 3 Navigator | 35–38 | `os/ScreenAgent.kt`, `os/AgentProtocol.kt`, `os/AgentGuard.kt`, `os/ScreenModel.kt` (pruning + marks), new `os/Planner` prompt pieces, optional `vision/IconDescriber.kt` | `ScreenAgent` budget + "keep going" via the tracker; `AgentGuard` refuses secret fields |
| 4 Skills | 39–40 | new `skills/` (`Skill`, `SkillStore` (Room table, additive migration v2→v3), `SkillMatcher`, `DemoRecorder`), `exec/Planner.kt` (skill expansion before grammar), Memory screen section, "watch me" phrases in FastParser | `SkillLibrary.match(goal, pkg)`; `ScreenAgent` reports a completed trace via `onGoalCompleted(goal, pkg, steps)` |
| 5 Voice ID | 41 | new `voice/VoiceId.kt`, `voice/SpeakerVerifier.kt` (sherpa-onnx speaker embedding, model download with SHA-256 pinning through `NetConsent`), `voice/WakeWordDetector.kt` (keep the wake audio), `voice/VoiceSession.kt` (gate), Setup enrolment card | `VoiceId.check(audio): Verdict` used through `Risk` |
| 6 Polish (after merge) | 42–44 | design tokens, Baseline Profile, frame/power readouts, UI pass on every screen | — |

Integration order: WS 1–5 in parallel → merge (I resolve overlaps) → WS 6 on the merged tree →
full tests, emulator smoke test, README, v0.9.0.

Definition of done per FR: tests written first and passing; no new idle wakeups; frame budget met
where there is UI; `assembleDebug testDebugUnitTest` green.
