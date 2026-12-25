import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java"


class NomesExportados(unittest.TestCase):
    def test_arquivos_e_textos_exportados_sem_nomes_de_ferramenta(self):
        texto = "\n".join(p.read_text(encoding="utf-8") for p in JAVA.rglob("*.kt"))
        self.assertNotIn("patch_equivalencia", texto)
        self.assertNotIn("Patch de Equivalência", texto)
        # O método da ponte (exportToAntigravityInbox) é contrato com a tela e não aparece em arquivo exportado.
        self.assertEqual([], re.findall(r'"[^"\n]*Antigravity[^"\n]*"|ao Antigravity|Pacote Antigravity', texto))


if __name__ == "__main__":
    unittest.main()
