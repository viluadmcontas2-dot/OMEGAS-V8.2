from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
bridge = (ROOT / "app/src/main/java/com/omegas/prohub/autocal/AutoCalJavascriptBridge.kt").read_text(encoding="utf-8")
manager = (ROOT / "app/src/main/java/com/omegas/prohub/autocal/AutoCalNativeActionManager.kt").read_text(encoding="utf-8")
cockpit = (ROOT / "app/src/main/assets/ui/screens/autocal-cockpit.js").read_text(encoding="utf-8")
api = (ROOT / "app/src/main/assets/ui/core/autocal-api.js").read_text(encoding="utf-8")

assert "fun setAcquisitionEnabled(enabled: Boolean)" in bridge
assert "setAcquisitionEnabled: enabled => invoke('setAcquisitionEnabled'" in api
assert "this.runOperational(action)" in cockpit
assert "this.api.setAcquisitionEnabled" in cockpit
assert "if (parsed.operationalToggle)" in bridge
assert "requiresCriticalConfirmation\", !action.operationalToggle" in manager
assert "unsafeMutationReason()?.let { throw IllegalStateException(it) }" in manager
assert "unsafeMutationReason()?.let {" in manager
assert manager.count("unsafeMutationReason()?.let") >= 3
assert "if (!action.operationalToggle)" not in manager
assert "if (!current.action.operationalToggle)" not in manager
assert "if (!prepared.action.operationalToggle)" not in manager

# Destructive resets are separate from the operational enable/pause toggle,
# but they are intentionally present because the canonical ProgBase EXE proves them.
assert "RESET_PETROL(" in manager
assert "RESET_GAS(" in manager
assert "RESET_ALL(" in manager
assert 'data-autocal-action="RESET_PETROL"' in cockpit
assert 'data-autocal-action="RESET_GAS"' in cockpit
assert 'data-autocal-action="RESET_K_FACTOR"' in cockpit
assert "Continuar para confirmação Android" not in cockpit
assert "Confirmação Android aberta" not in cockpit
# Um toque (dono, 2026-10-11): preparar já executa; não existe botão de segunda confirmação.
assert "Executar agora" not in cockpit
assert "this.confirmPrepared();" in cockpit
# (dono, 2026-10-11: texto para leigo): o aviso diz "Enviado. Conferindo na central…"; "Concluído" só com o estado CONFIRMED (dado após o readback).
assert "Enviado. Conferindo na central…" in cockpit
assert "name === 'CONFIRMED' ? 'Concluído · '" in cockpit
assert "actionManager.execute(preparationId)" in bridge
assert "AlertDialog" not in bridge

print("AUTOCAL_OPERATIONAL_TOGGLE_CONTRACT=PASS")

# RESET_ALL não é exposto (AGENTS.md): nem botão na tela, nem caminho pela ponte.
assert 'data-autocal-action="RESET_ALL"' not in cockpit
bridge = (ROOT / "app/src/main/java/com/omegas/prohub/autocal/AutoCalJavascriptBridge.kt").read_text(encoding="utf-8")
assert "Action.RESET_ALL" not in bridge
