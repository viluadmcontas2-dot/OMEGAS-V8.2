"""A vigilância do cabo não pode desistir: o que decide é a presença do dispositivo, não uma contagem."""
import re
import unittest
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[1] / "app/src/main/java/com/omegas/prohub"
SRC = (RAIZ / "usb/UsbSerialManager.kt").read_text(encoding="utf-8")


def corpo(nome):
    inicio = SRC.index(f"private fun {nome}(")
    return SRC[inicio:SRC.index("\n    }\n", inicio)]


class ReconexaoDoCaboTest(unittest.TestCase):
    def test_vigilancia_nao_desiste_apos_falhas_seguidas(self):
        self.assertIsNone(re.search(r"watchConnectFailures\s*>=", SRC), "trava 1: desiste após N falhas")

    def test_pedido_pendente_nao_esconde_que_o_cabo_saiu(self):
        tick = corpo("attachWatchTick")
        antes_da_busca = tick[:tick.index("usbManager.deviceList")]
        self.assertNotIn("if (permissionPending) return", antes_da_busca,
                         "trava 2: pedido pendente impede ver que o cabo saiu e voltou")

    def test_recusa_ou_espera_de_permissao_nao_avisa_mudanca(self):
        # healthTick reage ao aviso chamando connect() de novo: avisar sem ter mudado nada vira laço sem fim.
        connect = SRC[SRC.index("fun connect(requestedDeviceName"):SRC.index("private fun open(device")]
        repetidos = connect[connect.index("if (permissionPending && activeDeviceName"):
                            connect.index("permissionPending = true")]
        self.assertNotIn("onStateChanged()", repetidos)

    def test_porta_que_falha_ao_configurar_nao_avisa_nem_reagenda(self):
        falha = corpo("openFailed")
        self.assertIn("scheduleReconnect = false, notify = wasConnected", falha)
        self.assertNotIn("scheduleReconnect = true", corpo("open"))

    def test_botao_desconectar_deixa_a_vigilancia_ver_o_cabo_sair(self):
        desconectar = SRC[SRC.index("fun disconnect() {"):SRC.index("fun reconfigure()")]
        self.assertNotIn("attachWatchTask?.cancel", desconectar)
        tick = corpo("attachWatchTick")
        self.assertNotIn("if (manualDisconnect ||", tick)
        self.assertIn("manualDisconnect = false", tick)
        aviso = SRC[SRC.index("ACTION_USB_DEVICE_DETACHED ->"):SRC.index("ACTION_USB_DEVICE_ATTACHED ->")]
        self.assertIn("manualDisconnect = false", aviso)


class CentralMudaTest(unittest.TestCase):
    """Cabo ligado e central sem resposta (chave desligada): não há evento USB quando a chave liga."""

    def test_nucleo_nao_desiste_de_perguntar(self):
        engine = (RAIZ / "ecu/ResponseDrivenEcuEngine.kt").read_text(encoding="utf-8")
        falha = engine[engine.index("private fun handshakeFailed("):engine.index("private fun handshakeBackoffMs(")]
        self.assertNotIn("stop(", falha)

    def test_espera_entre_perguntas_tem_teto_e_recusa_da_central_bloqueia(self):
        engine = (RAIZ / "ecu/ResponseDrivenEcuEngine.kt").read_text(encoding="utf-8")
        self.assertIn("HANDSHAKE_BACKOFF_MAX_MS = 5_000L", engine)
        self.assertIn("coerceAtMost(HANDSHAKE_BACKOFF_MAX_MS)", engine)
        self.assertIn("if (handshakeNonRetryable) {", engine)
        self.assertIn("val wait = backoff - (now - lastHandshakeAttemptMs)", engine)

    def test_nucleo_preso_que_encerra_depois_da_volta_e_reavaliado(self):
        nucleo = (RAIZ / "ecu/NativeRuntimeManager.kt").read_text(encoding="utf-8")
        self.assertIn("if (lateStop || (wasRunning && !intentionalStop)) reportExit(crashed)", nucleo)
        servico = (RAIZ / "service/TelemetryForegroundService.kt").read_text(encoding="utf-8")
        saida = servico[servico.index("private fun onEngineExited("):]
        self.assertIn("executeOnScheduler { healthTick() }", saida[:400])

    def test_reabertura_volta_a_valer_quando_o_cabo_cai(self):
        servico = (RAIZ / "service/TelemetryForegroundService.kt").read_text(encoding="utf-8")
        queda = servico[servico.index('sessionRecorder.noteLifecycle("usb_disconnected"'):
                        servico.index("private fun startEngine(")]
        self.assertIn("readTransportReopenAttempted.set(false)", queda)


if __name__ == "__main__":
    unittest.main()
