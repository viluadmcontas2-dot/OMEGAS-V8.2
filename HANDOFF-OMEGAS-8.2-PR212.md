# Handoff — OMEGAS 8.2 · PR #212

Updated: 2026-12-17

## Working state

- Repository: [viluadmcontas2-dot/OMEGAS-V8.2](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2)
- Active branch: `codex/omegas-82-autocal-guiado`
- PR: [#212](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2/pull/212), still draft/open
- Base: `feat/diario-store-hardened` at `7024dd975b1953c7c259a2c923a690ef9b3ea222`
- Feature head before the handoff commit: `4bfdfb2f14cba6e8d6509cfef0abd58e06cd1048`
- Handoff commit: `8e3e42383a83b39aafca6400ac90c25e797a066a`
- Current CI snapshot: [run 49980545529](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2/actions/runs/49980545529) completed; Python, Kotlin/JVM, Android lint and graph passed. Browser suite failed on a 45-second timeout in `tests/ui/e2e-curva-k-geometria.test.cjs`.

## Implemented in this branch

- OMEGAS 8.2 AutoCal route redesigned around a compact live state bar and large, readable calibration chart.
- Preferences now holds frequently used calibration actions and advanced reset actions; injected buttons are bound after mount.
- Guided acquisition identifies missing gasoline/GNV zones and points to the next useful operating band.
- Selective point/zone re-learning keeps a single confirmation and uses the native batch API with current-session/readback checks.
- Anti-stall action is isolated to its explicit control, with state displayed separately.
- Overview/live telemetry and navigation preserve the existing screens and data surfaces.
- Responsive browser previews previously observed at 640×360, 800×360 and 1280×720; no physical ECU was connected.

## Verification and review

- Earlier CI runs found legacy contracts tied to the previous popover, route order and copy. Those were updated to describe the new Preferences and `overview` navigation.
- Run 49980545529 passed Python contracts, Kotlin/JVM, Android lint and graph checks; its browser suite timed out on `e2e-curva-k-geometria.test.cjs`. Determine whether this is transient by rerunning the failed job; if it repeats, inspect the browser test environment and timing.
- Independent review VVM-15 found the invalid leading slash in the compact “Desmarcar” selector; fixed in commit `e0b4d309590bbd0fb84bb4109e5ab4b1b1beab11`. Its other test findings were also updated.
- Independent review VVM-16 is still pending and its brief is pinned to the earlier commit `e0b4d309`; it does not certify the current head. Re-review the final branch head after the browser timeout is resolved.
- No APK, live ECU read/write, USB behavior or vehicle use has been verified.

## Next steps

1. Rerun the browser job for CI 49980545529; resolve the 45-second geometry-test timeout or record it as an environment flake, then rerun the full current head.
2. Re-review the exact final head, including the strengthened chart zone-label assertion.
3. Update the PR description with final CI/review results. Keep draft until those checks are green.
4. Check for any outstanding UX, interaction or responsive issue from screenshots/artifacts before considering merge.
5. Branch cleanup was not performed. The GitHub connector available in this session has no branch-delete operation; the repository contains archived, evidence and team branches whose ownership/status cannot be inferred safely from names alone. Delete only confirmed obsolete refs through an authorized GitHub branch management tool after checking associated PRs.
