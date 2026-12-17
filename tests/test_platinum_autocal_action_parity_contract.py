from pathlib import Path
import json

ROOT = Path(__file__).resolve().parents[1]
FIXTURE_PATH = ROOT / "tests/fixtures/platinum-autocal-action-parity-v1.json"
FIXTURE_TEXT = FIXTURE_PATH.read_text(encoding="utf-8")
FIXTURE = json.loads(FIXTURE_TEXT)
PROTOCOL = (ROOT / "app/src/main/java/com/omegas/prohub/ecu/AutoCalProtocol.kt").read_text(encoding="utf-8")
POINTS = (ROOT / "app/src/main/java/com/omegas/prohub/ecu/AutoCalPointDeleteProtocol.kt").read_text(encoding="utf-8")
MANAGER = (ROOT / "app/src/main/java/com/omegas/prohub/autocal/AutoCalNativeActionManager.kt").read_text(encoding="utf-8")
MONITOR = (ROOT / "app/src/main/java/com/omegas/prohub/autocal/NativeAutoCalMonitor.kt").read_text(encoding="utf-8")
ANALYSIS = (ROOT / "app/src/main/java/com/omegas/prohub/autocal/AutoMatchSnapshotAnalysis.kt").read_text(encoding="utf-8")
COCKPIT = (ROOT / "app/src/main/assets/ui/screens/autocal-cockpit.js").read_text(encoding="utf-8")


def test_matrix_has_no_unclassified_host_mutation():
    actions = {item["name"]: item for item in FIXTURE["actions"]}
    expected = {
        "ENABLE_AUTO_CAL", "DISABLE_AUTO_CAL", "RESET_PETROL", "RESET_GAS",
        "RESET_ALL", "MANUAL_AUTOMATCH", "FINISH_AUTOCAL", "FINISH_AUTOMATCH",
        "RESET_K_FACTOR", "DELETE_POINT_BATCH",
    }
    assert set(actions) == expected
    assert all(item["automatic"] is False for item in actions.values())


def test_exact_native_action_frames_remain_bound():
    for frame in (
        "12 4A 01 01 5E",
        "12 4A 01 00 5D",
        "02 24 04 01 2B",
        "02 24 04 02 2C",
        "02 24 04 04 2E",
        "02 24 04 08 32",
    ):
        assert frame in FIXTURE_TEXT, frame

    assert "setEnabled(true)" in MANAGER
    assert "setEnabled(false)" in MANAGER
    assert "ManualActionMode.RESET_PETROL" in MANAGER
    assert "ManualActionMode.RESET_GAS" in MANAGER
    assert "ManualActionMode.RESET_ALL" in MANAGER
    assert "ManualActionMode.MANUAL_AUTOMATCH" in MANAGER


def test_shared_progbase_actions_preserve_one_second_settle_before_readback():
    assert "HOST_MODE_SETTLE_MS = 1_000L" in MANAGER
    assert "MANUAL_AUTOMATCH, Action.RESET_PETROL, Action.RESET_GAS, Action.RESET_ALL" in MANAGER
    assert "Thread.sleep(HOST_MODE_SETTLE_MS)" in MANAGER


def test_finish_is_not_misrepresented_as_acquisition_stop():
    assert "não desabilita AUTO_CAL_ENABLE" in MANAGER
    assert "originalmente desabilitada no DFM" in MANAGER
    assert "PanelDbg oculto do ProgBase" in MANAGER
    assert 'data-autocal-action="FINISH_AUTOCAL"' not in COCKPIT
    assert 'data-autocal-action="FINISH_AUTOMATCH"' not in COCKPIT
    assert "A central faz os ajustes automáticos." in COCKPIT  # instrução de preferência explicita o comportamento automático da ECU
    assert "A aquisição continua habilitada e pode preencher novas zonas" in COCKPIT
    # (dono, 2026-10-11: texto para leigo): sem AUTO_CAL_ENABLE na tela; só o interruptor "Pausar aprendizado" pede a pausa.
    assert 'data-autocal-toggle' in COCKPIT  # pausa fica explícita no controle operacional
    assert "AUTO_CAL_ENABLE=0" not in COCKPIT
    assert 'data-autocal-action="DISABLE_AUTO_CAL"' not in COCKPIT
    assert "? 'Pausar aprendizado'" in COCKPIT
    assert "setEnabled(false)" in MANAGER


def test_reset_k_is_mul_act_30_q14_with_readback():
    assert 'Field("MUL_ACT", 0x0161' in PROTOCOL
    assert "resetKFactorMulActFrames" in PROTOCOL
    assert "writeIndexedU16(MUL_ACT.address, index, 0x4000)" in PROTOCOL
    assert "resetKFactorMulActFrames()" in MANAGER
    assert "actual.all { it == 0x4000 }" in MANAGER


def test_post_action_readback_is_scoped_to_command_witnesses():
    assert "fields: List<AutoCalProtocol.Field>" in MANAGER
    assert "val selectedFields = fields.distinctBy { it.identity }" in MANAGER
    assert "readSnapshot(prepared, AutoCalSnapshotSource.ECU_READ, actionReadbackWitnesses(prepared))" in MANAGER
    assert "expectedFields = selectedFields" in MANAGER


def test_point_reacquisition_preserves_both_full_masks_and_single_commit():
    assert "POINT_COUNT = 18" in POINTS
    assert "PETROL_DELETE_ADDRESS = 0x016D" in POINTS
    assert "GAS_DELETE_ADDRESS = 0x016E" in POINTS
    assert "KEEP = 1" in POINTS
    assert "DELETE = 0" in POINTS
    assert "writeMaskVector(Fuel.GAS" in POINTS
    assert "writeMaskVector(Fuel.PETROL" in POINTS
    assert "fun commit()" in POINTS
    assert "byteArrayOf(0x01, 0x24, 0x05)" in POINTS


def test_point_reacquisition_preserves_progbase_half_second_settle():
    assert "POINT_DELETE_SETTLE_MS = 500L" in MANAGER
    assert "Thread.sleep(POINT_DELETE_SETTLE_MS)" in MANAGER


def test_native_automatch_and_inferred_math_are_not_writers():
    for source in (MONITOR, ANALYSIS):
        assert "KFactorManager" not in source
        assert "KWriteManager" not in source
        assert "Mp48WorkClass.MANUAL_WRITE" not in source
        assert "protocolTransaction(" not in source

    assert "appAutomaticWrite" in MONITOR
    assert "false" in MONITOR
    assert FIXTURE["autonomous"][0]["host_write_allowed"] is False


def test_predictor_and_v7_suggestion_path_is_manual_review_only():
    coordinator = (ROOT / "app/src/main/java/com/omegas/prohub/calibration/V7CalibrationCoordinator.kt").read_text(encoding="utf-8")

    assert "private val ecuWriter" not in coordinator
    assert "active.applySuggestionToEcu(" not in coordinator
    assert "MANUAL_REVIEW_REQUIRED" in coordinator
    assert "automaticWriteBlocked" in coordinator
    assert "writesStarted" in coordinator
    # Adaptador sugestão -> writer apagado (dono, 16/10): não existe mais caminho compilável.
    assert not (ROOT / "app/src/main/java/com/omegas/prohub/calibration/ExistingCalibrationWriterV7.kt").exists()


if __name__ == "__main__":
    test_matrix_has_no_unclassified_host_mutation()
    test_exact_native_action_frames_remain_bound()
    test_finish_is_not_misrepresented_as_acquisition_stop()
    test_reset_k_is_mul_act_30_q14_with_readback()
    test_point_reacquisition_preserves_both_full_masks_and_single_commit()
    test_native_automatch_and_inferred_math_are_not_writers()
    test_predictor_and_v7_suggestion_path_is_manual_review_only()
    print("PLATINUM_AUTOCAL_ACTION_PARITY_CONTRACT=PASS")