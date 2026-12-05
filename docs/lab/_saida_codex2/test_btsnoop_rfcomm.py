import io
import json
from pathlib import Path
import struct
import subprocess
import sys
import unittest

from btsnoop_rfcomm import decode

# A fixture escreve o formato no fio, sem usar constantes do decodificador.
EPOCH = 0x00DCDDB30F2F8000
BASE = 1_700_000_000_000_000
HANDLE, LOCAL, REMOTE = 0x42, 0x43, 0x61


def u16(*values):
    return struct.pack("<" + "H" * len(values), *values)


def acl(payload, boundary=2, handle=HANDLE):
    return u16(handle | (boundary << 12), len(payload)) + payload


def l2cap(cid, payload):
    return u16(len(payload), cid) + payload


def sig(code, identifier, *words):
    return bytes([code, identifier]) + u16(2 * len(words), *words)


def uih(data, dlci=6, credit=None):
    # CRC-8 refletido sobre endereço e controle, por divisão polinomial.
    address = 3 | (dlci << 2)
    control = 0xEF if credit is None else 0xFF
    remainder = 0xFF
    for byte in (address, control):
        remainder ^= byte
        for _ in range(8):
            remainder = (remainder >> 1) ^ (0xE0 if remainder & 1 else 0)
    size = len(data)
    length = bytes([(size << 1) | 1]) if size < 128 else bytes([(size & 127) << 1, size >> 7])
    credits = b"" if credit is None else bytes([credit])
    return bytes([address, control]) + length + credits + data + bytes([255 - remainder])


class Capture:
    def __init__(self, link=1002):
        self.link = link
        self.raw = bytearray(struct.pack(">8sII", b"btsnoop\0", 1, link))

    def record(self, payload, at=0, rx=False, packet_type=2, trim=0, drops=0):
        flags = int(rx) | (2 if packet_type == 4 else 0)
        if self.link == 1002:
            payload = bytes([packet_type]) + payload
        self.raw += struct.pack(">IIIIQ", len(payload), len(payload) - trim, flags,
                                drops, EPOCH + BASE + at)
        self.raw += payload[:len(payload) - trim]

    def connect(self, psm=3, local=LOCAL, remote=REMOTE, incoming=False, at=0):
        scid, dcid = (remote, local) if incoming else (local, remote)
        self.record(acl(l2cap(1, sig(2, 7, psm, scid))), at, rx=incoming)
        self.record(acl(l2cap(1, sig(3, 7, dcid, scid, 0, 0))), at + 1, rx=not incoming)

    def frame(self, data, at, rx=False, dlci=6, credit=None, cid=None, trim=0, drops=0):
        if cid is None:
            cid = LOCAL if rx else REMOTE
        self.record(acl(l2cap(cid, uih(data, dlci, credit))), at, rx, trim=trim, drops=drops)

    def decode(self, **options):
        return decode(io.BytesIO(self.raw), **options)


def sample(link=1002):
    cap = Capture(link)
    cap.connect()
    cap.connect(psm=1, local=0x46, remote=0x69, at=2)
    cap.frame(b"IGNORAR\r", 10, cid=0x69)
    cap.frame(b"\x83\xff", 20, dlci=0)
    cap.frame(b"", 30, credit=13)
    cap.frame(b"AT", 100_000)
    pdu = l2cap(REMOTE, uih(b"Z\r", credit=13))
    cap.record(acl(pdu[:7], boundary=0), 120_000)
    cap.record(acl(pdu[7:], boundary=1), 130_000)
    cap.frame(b"ELM327 v", 180_000, rx=True)
    cap.frame(b"1.5\r\r>", 200_000, rx=True)
    cap.frame(b"01 0c\r010D\r", 300_000)
    cap.frame(b"41 0C 0F A0\r>41 0D 00\r>", 400_000, rx=True)
    cap.frame(b"010c\r", 1_800_000)
    cap.frame(b"41 0C 0F A0\r>", 1_900_000, rx=True)
    return cap


class DecodeTest(unittest.TestCase):
    def test_conversa_h4_e_h1_com_fragmentos_credito_e_cadencia(self):
        for link in (1002, 1001):
            with self.subTest(link=link):
                result = sample(link).decode()
                events = result["eventos"]
                self.assertEqual([(e["direcao"], e["texto"]) for e in events], [
                    ("TX", "ATZ"), ("RX", "ELM327 v1.5\r\r"),
                    ("TX", "01 0c"), ("TX", "010D"),
                    ("RX", "41 0C 0F A0\r"), ("RX", "41 0D 00\r"),
                    ("TX", "010c"), ("RX", "41 0C 0F A0\r"),
                ])
                self.assertEqual(events[0]["inicio_utc"], "2023-11-14T22:13:20.100000Z")
                self.assertEqual(events[0]["fim_utc"], "2023-11-14T22:13:20.130000Z")
                stats = {s["comando"]: s for s in result["comandos"]}
                self.assertEqual(stats["010C"]["contagem"], 2)
                self.assertEqual(stats["010C"]["periodo_medio_s"], 1.5)
                self.assertIsNone(stats["ATZ"]["periodo_medio_s"])
                self.assertFalse(result["avisos"])

    def test_conexao_remota_dlci_isolado_e_frames_longos(self):
        cap = Capture()
        cap.connect(incoming=True)
        cap.frame(b"AT", 1_000, dlci=6)
        cap.frame(b"ATI\r", 2_000, dlci=8)
        cap.frame(b"Z\r", 3_000, dlci=6)
        cap.frame(b"X" * 140 + b"\r>", 4_000, rx=True, credit=13)
        cap.frame(b"PARCIAL", 5_000, rx=True)
        result = cap.decode(dlci=6)
        self.assertEqual([e["texto"] for e in result["eventos"]], ["ATZ", "X" * 140 + "\r", "PARCIAL"])
        self.assertFalse(result["eventos"][-1]["completo"])

    def test_fragmentos_acl_intercalados_por_direcao(self):
        cap = Capture()
        cap.connect()
        tx = l2cap(REMOTE, uih(b"ATI\r"))
        rx = l2cap(LOCAL, uih(b"OK\r>"))
        cap.record(acl(tx[:6]), 10)
        cap.record(acl(rx[:5]), 11, rx=True)
        cap.record(acl(tx[6:], boundary=1), 12)
        cap.record(acl(rx[5:], boundary=1), 13, rx=True)
        self.assertEqual([(e["direcao"], e["texto"]) for e in cap.decode()["eventos"]],
                         [("TX", "ATI"), ("RX", "OK\r")])

    def test_erro_de_fcs_e_registro_cortado_nao_criam_comandos(self):
        cap = Capture()
        cap.connect()
        cap.frame(b"AT", 10)
        bad = uih(b"Z\r")
        cap.record(acl(l2cap(REMOTE, bad[:-1] + bytes([bad[-1] ^ 1]))), 20)
        cap.frame(b"Fake\r", 30)
        cap.frame(b"010D\r", 40, trim=2)
        cap.frame(b"suffix\rATI\r", 50)
        result = cap.decode()
        self.assertEqual([s["comando"] for s in result["comandos"]], ["ATI"])
        self.assertEqual(result["avisos"]["rfcomm_invalido"], 1)
        self.assertEqual(result["avisos"]["registro_truncado"], 1)

    def test_queda_de_pacotes_e_quadro_substituido_nao_juntam_texto(self):
        cap = Capture()
        cap.connect()
        cap.frame(b"AT", 10)
        cap.record(acl(l2cap(REMOTE, uih(b"Z\rATI\r"))), 20, drops=1)
        incomplete = l2cap(REMOTE, uih(b"ATZ\r"))
        cap.record(acl(incomplete[:5]), 30, drops=1)
        cap.record(acl(l2cap(REMOTE, uih(b"\rATI\r"))), 40, drops=1)
        cap.frame(b"ATI\r", 50, drops=1)
        result = cap.decode()
        self.assertEqual(result["comandos"], [{"comando": "ATI", "contagem": 3, "periodo_medio_s": 0.00001}])
        self.assertEqual(result["avisos"]["pacotes_perdidos"], 1)
        self.assertEqual(result["avisos"]["l2cap_incompleto"], 1)

    def test_reconexao_nao_junta_respostas_nem_calcula_intervalo_entre_sessoes(self):
        cap = Capture()
        cap.connect()
        cap.frame(b"ATI\r", 10)
        cap.frame(b"VELHO", 15, rx=True)
        cap.record(b"\x05\x04\x00" + u16(HANDLE) + b"\x13", 20, rx=True, packet_type=4)
        cap.connect(at=40)
        cap.frame(b"ATI\r", 60)
        cap.frame(b"NOVO>", 70, rx=True)
        result = cap.decode()
        self.assertEqual(result["comandos"], [{"comando": "ATI", "contagem": 2, "periodo_medio_s": None}])
        self.assertEqual([(e["texto"], e["completo"]) for e in result["eventos"] if e["direcao"] == "RX"],
                         [("VELHO", False), ("NOVO", True)])

    def test_inicio_no_meio_da_sessao_com_cids_confirmados(self):
        cap = Capture()
        cap.frame(b"010C\r", 10)
        cap.frame(b"41 0C 10 00\r>", 20, rx=True)
        self.assertEqual(cap.decode()["eventos"], [])
        result = cap.decode(handle=HANDLE, cids=(LOCAL, REMOTE))
        self.assertEqual([e["texto"] for e in result["eventos"]], ["010C", "41 0C 10 00\r"])

    def test_arquivo_invalido_ou_corte_no_fim(self):
        for data in (b"abc", struct.pack(">8sII", b"btsnoop\0", 2, 1002),
                     struct.pack(">8sII", b"btsnoop\0", 1, 2001), bytes(sample().raw[:-1])):
            with self.subTest(data=data[:16]):
                with self.assertRaises(ValueError):
                    decode(io.BytesIO(data))

    def test_cli_json_lendo_stdin(self):
        script = Path(__file__).with_name("btsnoop_rfcomm.py")
        proc = subprocess.run([sys.executable, "-B", str(script), "--json", "-"],
                              input=sample().raw, capture_output=True, check=True)
        self.assertEqual(json.loads(proc.stdout), sample().decode())


    def test_credito_com_fcs_conferido_em_vetor_publico_e_repeticao(self):
        cap = Capture()
        cap.connect()
        # FCS 0x86 para 0x0b, 0xff, conferido pela tabela CRC do Linux.
        cap.record(acl(l2cap(REMOTE, b"\x0b\xff\x09\x01ATI\r\x86")), 10)
        cap.frame(b"\r", 20, dlci=2)
        result = cap.decode()
        self.assertEqual(result["eventos"][1]["repeticao_de"], "ATI")
        self.assertEqual(result["comandos"], [{"comando": "ATI", "contagem": 2, "periodo_medio_s": 0.00001}])

    def test_quadro_cortado_antes_do_primeiro_texto(self):
        cap = Capture()
        cap.connect()
        cap.frame(b"010", 10, trim=2)
        cap.frame(b"C\rATI\r", 20)
        self.assertEqual([e["texto"] for e in cap.decode()["eventos"]], ["ATI"])


if __name__ == "__main__":
    if sys.argv[1:] == ["--gerar"]:
        sys.stdout.buffer.write(sample().raw)
    else:
        unittest.main()
