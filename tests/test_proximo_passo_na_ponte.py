"""META 4: getEquivalence entrega a dica do próximo passo (contrato estático; o comportamento está em
EquivalenceLedgerLearningTest.kt)."""
import pathlib
import re
import unittest

BRIDGE = pathlib.Path(__file__).resolve().parents[1] / 'app/src/main/java/com/omegas/prohub/autocal/AutoCalJavascriptBridge.kt'


class ProximoPassoNaPonte(unittest.TestCase):
    def test_get_equivalence_entrega_next_step(self):
        corpo = re.search(r'fun getEquivalence\(\).*?\.toString\(\)', BRIDGE.read_text(encoding='utf-8'), re.S).group(0)
        self.assertIn('.put("nextStep", service.equivalence.nextStep())', corpo)


if __name__ == '__main__':
    unittest.main()
