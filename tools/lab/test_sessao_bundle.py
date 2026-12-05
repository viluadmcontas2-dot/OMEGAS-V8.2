"""Synthetic regression test for malformed, duplicate and invalid hex input."""
import json, tempfile, unittest
from pathlib import Path
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
import sessao_bundle

class BundleTest(unittest.TestCase):
    def test_invalid_and_duplicate_records_are_counted_and_deduplicated(self):
        with tempfile.TemporaryDirectory() as td:
            root=Path(td); source=root/'input.log'; out=root/'bundle'
            good={'k':'mp48','d':{'monoNs':1000000000,'hex':'00'*34}}
            obd={'k':'obd','d':{'pid':'010C','monoNs':1000000000,'midNs':999,'wall':1000,'name':'rpm','value':800}}
            invalidhex={'k':'mp48','d':{'monoNs':2,'hex':'xyz'}}
            source.write_text('\n'.join([json.dumps(good),json.dumps(good),json.dumps(obd),json.dumps(invalidhex),'{truncated']),encoding='utf-8')
            meta=sessao_bundle.build([source],out)
            self.assertEqual(meta['counts']['mp48'],1)
            self.assertEqual(meta['counts']['obd'],1)
            self.assertEqual(meta['invalid_lines'],2)
            self.assertTrue((out/'MANIFESTO.sha256').is_file())

if __name__=='__main__': unittest.main()
