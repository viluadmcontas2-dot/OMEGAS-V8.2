"""A vigilância do cabo não pode desistir: o que decide é a presença do dispositivo, não uma contagem."""
import re
import unittest
from pathlib import Path

SRC = (Path(__file__).resolve().parents[1] /
       "app/src/main/java/com/omegas/prohub/usb/UsbSerialManager.kt").read_text(encoding="utf-8")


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


if __name__ == "__main__":
    unittest.main()
