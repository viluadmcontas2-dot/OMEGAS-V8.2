# Handoff — OMEGAS 8.2 · PR #212

Updated: 2026-12-17 (continuation)

## Working state

- Repository: [viluadmcontas2-dot/OMEGAS-V8.2](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2)
- Active branch: `codex/omegas-82-autocal-guiado`
- PR: [#212](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2/pull/212), still draft/open
- Base: `feat/diario-store-hardened` at `7024dd975b1953c7c259a2c923a690ef9b3ea222`
- Feature head before the handoff commit: `4bfdfb2f14cba6e8d6509cfef0abd58e06cd1048`
- Latest code head: `58f8069d1f83c77b4cb74c9fbc5cfc8d4ba1ba03` (route fix in portrait browser test).
- Previous verified head: `3da840fde65016dcaae0648219bd5b790053af72`.
- CI at previous head: [run 50113348405](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2/actions/runs/50113348405) — Python, Kotlin/JVM, Android lint and graph passed; browser suite failed because the portrait Curva K test navigated directly to a route hidden until entering Mapas.
- Current-head CI: [run 50114373025](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2/actions/runs/50114373025), queued when this handoff was updated; poll before treating the correction as validated.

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
- Run 50113348405 failed in `tests/ui/e2e-curva-k-retrato.test.cjs` after 30s. The test attempted `T.route(app, 'curve')` without first entering `map`; `curve` is a child route hidden until the maps area is active. Commit `58f8069d` applies the same map-then-curve route sequence already used by the geometry test. Current-head CI 50114373025 is queued.
- Independent review VVM-15 found the invalid leading slash in the compact “Desmarcar” selector; fixed in commit `e0b4d309590bbd0fb84bb4109e5ab4b1b1beab11`. Its other test findings were also updated.
- Independent review VVM-16 is still pending and its brief is pinned to the earlier commit `e0b4d309`; it does not certify the current head. Re-review the final branch head after the browser timeout is resolved.
- No APK, live ECU read/write, USB behavior or vehicle use has been verified.

## Next steps

1. Poll run 50114373025. If the portrait test passes, inspect its screenshots/artifacts and check all jobs. If it fails, inspect the failing locator/stack and correct the route or UI cause.
2. Obtain independent review of exact final head. VVM-16 remains pinned to old head; VVM-21 could not start because its registered Windows Core process has no package identity. Do not claim current-head review without a refreshed review result.
3. Update the PR checklist/description with final CI and review evidence. Keep draft until those checks are green.
4. No ECU hardware, real read/write, APK, USB or in-vehicle test is available here.
5. Branch cleanup was not performed: this session’s GitHub connector exposes no branch-delete operation, and the local folder is not a clone (empty `master`, no remote). Preserve archived, evidence, open-PR, and exclusive-history refs; use the authorized GitHub branch manager after a full comparison audit.
