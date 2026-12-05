#!/usr/bin/env python3
"""Lê uma captura btsnoop e reconstitui texto RFCOMM. Só usa a biblioteca padrão."""

import argparse
from collections import Counter
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
import json
import struct
import sys


FILE_HEADER = struct.Struct(">8sII")
RECORD_HEADER = struct.Struct(">IIIIq")
BTSNOOP_EPOCH_US = 0x00DCDDB30F2F8000
UNIX_EPOCH = datetime(1970, 1, 1, tzinfo=timezone.utc)
HCI_ACL, HCI_EVENT = 2, 4
L2CAP_SIGNAL, RFCOMM_PSM = 1, 3
MAX_HCI_RECORD = 65_535 + 5


def le16(data, offset=0):
    return struct.unpack_from("<H", data, offset)[0]


def records(source):
    header = source.read(FILE_HEADER.size)
    if len(header) != FILE_HEADER.size:
        raise ValueError("cabeçalho btsnoop incompleto")
    magic, version, link = FILE_HEADER.unpack(header)
    if magic != b"btsnoop\0" or version != 1 or link not in (1001, 1002):
        raise ValueError("esperado btsnoop v1 com HCI H4 (1002) ou H1 (1001)")
    number = 0
    while header := source.read(RECORD_HEADER.size):
        number += 1
        if len(header) != RECORD_HEADER.size:
            raise ValueError(f"registro {number}: cabeçalho incompleto")
        original, included, flags, dropped, clock = RECORD_HEADER.unpack(header)
        if included > original or original > MAX_HCI_RECORD:
            raise ValueError(f"registro {number}: tamanho btsnoop inválido")
        data = source.read(included)
        if len(data) != included:
            raise ValueError(f"registro {number}: arquivo cortado no pacote")
        rx = bool(flags & 1)
        if link == 1002:
            kind, data = (data[0], data[1:]) if data else (0, b"")
        else:
            kind = (HCI_EVENT if rx else 1) if flags & 2 else HCI_ACL
        yield number, clock - BTSNOOP_EPOCH_US, rx, kind, data, included < original, dropped


def rfcomm_frame(data):
    if len(data) < 4 or not data[0] & 1:
        raise ValueError
    address, control, length_byte = data[:3]
    dlci, kind = address >> 2, control & 0xEF
    start, length = 3, length_byte >> 1
    if not length_byte & 1:
        start, length = 4, length | (data[3] << 7)
    is_uih = kind == 0xEF
    # Com P/F em UIH de dados, o crédito é externo ao comprimento.
    if is_uih and dlci and control & 0x10 and len(data) == start + length + 2:
        start += 1
    if len(data) != start + length + 1:
        raise ValueError
    fcs = 0xFF
    header_size = 2 if is_uih else (3 if length_byte & 1 else 4)
    for byte in data[:header_size] + data[-1:]:
        fcs ^= byte
        for _ in range(8):
            fcs = (fcs >> 1) ^ (0xE0 if fcs & 1 else 0)
    if fcs != 0xCF:
        raise ValueError
    return dlci, kind, data[start:-1]


def timestamp(us):
    return (UNIX_EPOCH + timedelta(microseconds=us)).isoformat(
        timespec="microseconds"
    ).replace("+00:00", "Z")


@dataclass
class TextBuffer:
    data: bytearray = field(default_factory=bytearray)
    start: int = 0
    end: int = 0
    record: int = 0
    seek_boundary: bool = False
    last_command: str = ""
    repeat_known: bool = False


@dataclass
class Channel:
    number: int
    handle: int
    local: int
    remote: int
    text: dict = field(default_factory=dict)
    gap_directions: set = field(default_factory=set)


@dataclass
class Fragment:
    start: int
    data: bytearray


class Decoder:
    def __init__(self, handle, dlci, cids):
        self.handle, self.dlci = handle, dlci
        self.channels = {}
        self.pending = {}
        self.fragments = {}
        self.events = []
        self.counts = Counter()
        self.interval_total = Counter()
        self.interval_count = Counter()
        self.last = {}
        self.warnings = Counter()
        self.next_channel = 0
        self.dropped = 0
        if cids:
            self.open_channel(handle, *cids)

    def open_channel(self, handle, local, remote):
        for key in ((handle, True, local), (handle, False, remote)):
            if key in self.channels:
                self.close_channel(self.channels[key])
        self.next_channel += 1
        channel = Channel(self.next_channel, handle, local, remote)
        self.channels[handle, True, local] = channel
        self.channels[handle, False, remote] = channel

    def close_channel(self, channel):
        self.close_text(channel)
        self.channels.pop((channel.handle, True, channel.local))
        self.channels.pop((channel.handle, False, channel.remote))

    def close_text(self, channel, dlci=None):
        for key in list(channel.text):
            stream_dlci, rx = key
            if dlci is None or dlci == stream_dlci:
                self.emit(channel, stream_dlci, rx, channel.text.pop(key), False)
                self.clear_intervals(channel.number, stream_dlci)

    def clear_intervals(self, channel_number, dlci):
        self.last.pop((channel_number, dlci), None)

    def gap(self, handle=None, rx=None, cid=None):
        for (link, direction, destination), channel in self.channels.items():
            if ((handle is None or link == handle) and (rx is None or direction == rx)
                    and (cid is None or cid == destination)):
                channel.gap_directions.add(direction)
                for (dlci, stream_rx), buffer in channel.text.items():
                    if stream_rx == direction:
                        self.discard_run(channel, dlci, direction, buffer)

    def discard_run(self, channel, dlci, rx, buffer):
        self.emit(channel, dlci, rx, buffer, False)
        buffer.seek_boundary = True
        buffer.repeat_known = False
        if not rx:
            self.clear_intervals(channel.number, dlci)

    def emit(self, channel, dlci, rx, buffer, complete):
        data = bytes(buffer.data)
        buffer.data.clear()
        if not data and (rx or not complete):
            return
        if not rx and not data.strip() and not buffer.repeat_known:
            return
        event = {
            "sessao": channel.number, "handle": channel.handle, "dlci": dlci,
            "cid_local": channel.local, "cid_remoto": channel.remote,
            "direcao": "RX" if rx else "TX", "inicio_utc": timestamp(buffer.start),
            "fim_utc": timestamp(buffer.end), "completo": complete,
            "texto": data.decode("ascii"),
        }
        self.events.append((buffer.record, event))
        if rx or not complete:
            return
        command = "".join(event["texto"].split()).upper()
        if command:
            buffer.last_command = command
            buffer.repeat_known = True
        else:
            command = buffer.last_command
            event["repeticao_de"] = command
        self.counts[command] += 1
        previous = self.last.setdefault((channel.number, dlci), {})
        if command in previous:
            elapsed = buffer.start - previous[command]
            if elapsed >= 0:
                self.interval_total[command] += elapsed
                self.interval_count[command] += 1
            else:
                self.warnings["relogio_retrocedeu"] += 1
        previous[command] = buffer.start

    def feed_text(self, channel, dlci, rx, data, start, end, record):
        key = (dlci, rx)
        if key not in channel.text:
            channel.text[key] = TextBuffer(seek_boundary=rx in channel.gap_directions)
        buffer = channel.text[key]
        terminator = ord(">") if rx else ord("\r")
        for byte in data:
            if buffer.seek_boundary:
                if byte == terminator:
                    buffer.seek_boundary = False
                continue
            if not rx and byte == ord("\n"):
                continue
            if byte not in (9, 10, 13) and not 32 <= byte <= 126:
                self.warnings["texto_nao_ascii"] += 1
                self.discard_run(channel, dlci, rx, buffer)
                continue
            if not buffer.data:
                buffer.start = start
            buffer.end, buffer.record = end, record
            if byte == terminator:
                self.emit(channel, dlci, rx, buffer, True)
            else:
                buffer.data.append(byte)

    def signal(self, handle, rx, data):
        offset = 0
        while len(data) - offset >= 4:
            code, identifier, size = struct.unpack_from("<BBH", data, offset)
            offset += 4
            body = data[offset:offset + size]
            offset += size
            if len(body) != size:
                self.warnings["sinal_l2cap_invalido"] += 1
                return
            if code == 2 and size == 4:
                psm, scid = struct.unpack("<HH", body)
                key = (handle, rx, identifier)
                self.pending.pop(key, None)
                if psm == RFCOMM_PSM and scid >= 0x40:
                    self.pending[key] = scid
            elif code == 3 and size == 8:
                dcid, scid, result, _status = struct.unpack("<HHHH", body)
                key = (handle, not rx, identifier)
                if self.pending.get(key) != scid or result == 1:
                    continue
                self.pending.pop(key)
                if result == 0 and dcid >= 0x40:
                    local, remote = (scid, dcid) if rx else (dcid, scid)
                    self.open_channel(handle, local, remote)
            elif code in (6, 7) and size == 4:
                dcid, scid = struct.unpack("<HH", body)
                # A resposta repete os CIDs da solicitação.
                request_rx = rx if code == 6 else not rx
                channel = self.channels.get((handle, request_rx, dcid))
                if channel and scid == (channel.remote if request_rx else channel.local):
                    self.close_channel(channel)
        if offset != len(data):
            self.warnings["sinal_l2cap_invalido"] += 1

    def pdu(self, handle, rx, cid, data, start, end, record):
        if cid == L2CAP_SIGNAL:
            self.signal(handle, rx, data)
            return
        channel = self.channels.get((handle, rx, cid))
        if channel is None:
            return
        try:
            dlci, kind, payload = rfcomm_frame(data)
        except ValueError:
            self.warnings["rfcomm_invalido"] += 1
            self.gap(handle, rx, cid)
            return
        if kind in (0x2F, 0x43):  # SABM e DISC delimitam os fluxos RFCOMM.
            self.close_text(channel, dlci or None)
            if kind == 0x2F and dlci:
                for direction in (False, True):
                    channel.text[dlci, direction] = TextBuffer()
            if dlci == 0:
                channel.gap_directions.clear()
        if kind == 0xEF and dlci and payload and (self.dlci is None or self.dlci == dlci):
            self.feed_text(channel, dlci, rx, payload, start, end, record)

    def acl(self, rx, data, clock, record, truncated):
        if len(data) < 4:
            if len(data) >= 2:
                handle = le16(data) & 0x0FFF
                self.fragments.pop((handle, rx), None)
                self.gap(handle, rx)
            else:
                self.fragments = {key: fragment for key, fragment in self.fragments.items() if key[1] != rx}
                self.gap(rx=rx)
            self.warnings["acl_invalido"] += 1
            return
        flags, size = struct.unpack_from("<HH", data)
        handle, boundary = flags & 0x0FFF, (flags >> 12) & 3
        if flags >> 14 or (self.handle is not None and self.handle != handle):
            return
        key = (handle, rx)
        payload = data[4:]
        fragment = self.fragments.pop(key, None)
        if boundary != 1 and fragment is not None:
            self.warnings["l2cap_incompleto"] += 1
            self.gap(handle, rx, le16(fragment.data, 2) if len(fragment.data) >= 4 else None)
        if truncated or len(payload) != size:
            available = (fragment.data if fragment else b"") if boundary == 1 else payload
            self.gap(handle, rx, le16(available, 2) if len(available) >= 4 else None)
            if not truncated:
                self.warnings["acl_invalido"] += 1
            return
        if boundary != 1:
            fragment = Fragment(clock, bytearray())
        if fragment is None:
            self.warnings["continuacao_acl_sem_inicio"] += 1
            self.gap(handle, rx)
            return
        fragment.data.extend(payload)
        if len(fragment.data) >= 4:
            length, cid = struct.unpack_from("<HH", fragment.data)
            if len(fragment.data) == 4 + length:
                self.pdu(handle, rx, cid, fragment.data[4:], fragment.start, clock, record)
                return
            if len(fragment.data) > 4 + length:
                self.warnings["l2cap_tamanho_invalido"] += 1
                self.gap(handle, rx, cid)
                return
        if boundary == 3:
            self.warnings["l2cap_incompleto"] += 1
            self.gap(handle, rx)
        else:
            self.fragments[key] = fragment

    def disconnect(self, handle):
        for (link, rx, _cid), channel in list(self.channels.items()):
            if link == handle and rx:
                self.close_channel(channel)
        self.pending = {key: scid for key, scid in self.pending.items() if key[0] != handle}
        for rx in (False, True):
            if self.fragments.pop((handle, rx), None):
                self.warnings["l2cap_incompleto"] += 1

    def consume(self, source):
        for record, clock, rx, kind, data, truncated, dropped in records(source):
            if dropped != self.dropped:
                self.warnings["pacotes_perdidos"] += dropped - self.dropped if dropped > self.dropped else dropped
                self.dropped = dropped
                self.fragments.clear()
                self.pending.clear()
                self.gap()
            if truncated:
                self.warnings["registro_truncado"] += 1
            if kind == HCI_ACL:
                self.acl(rx, data, clock, record, truncated)
            elif kind == HCI_EVENT and rx and not truncated and data[:3] == b"\x05\x04\x00" and len(data) == 6:
                self.disconnect(le16(data, 3))
            elif kind == 0 and truncated:
                self.fragments.clear()
                self.gap()
        for (_handle, rx, _cid), channel in list(self.channels.items()):
            if rx:
                self.close_channel(channel)
        if self.fragments:
            self.warnings["l2cap_incompleto"] += len(self.fragments)
        commands = []
        for command, count in sorted(self.counts.items()):
            intervals = self.interval_count[command]
            period = self.interval_total[command] / (intervals * 1_000_000) if intervals else None
            commands.append({"comando": command, "contagem": count, "periodo_medio_s": period})
        self.events.sort(key=lambda item: item[0])
        return {"eventos": [event for _, event in self.events],
                "comandos": commands, "avisos": dict(self.warnings)}


def decode(source, *, handle=None, dlci=None, cids=None):
    """Decodifica um arquivo binário aberto e devolve eventos, contagens e avisos."""
    return Decoder(handle, dlci, cids).consume(source)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("captura", help="btsnoop_hci.log ou - para ler da entrada padrão")
    parser.add_argument("--handle", type=lambda value: int(value, 0), help="filtra a conexão HCI")
    parser.add_argument("--dlci", type=int, help="filtra o canal RFCOMM")
    parser.add_argument("--cids", nargs=2, metavar=("LOCAL", "REMOTO"),
                        type=lambda value: int(value, 0), help="CIDs L2CAP confirmados, se faltar a abertura")
    parser.add_argument("--json", action="store_true", help="emite JSON em vez da listagem humana")
    args = parser.parse_args()
    if args.handle is not None and not 0 <= args.handle <= 0x0EFF:
        parser.error("--handle fora do intervalo HCI")
    if args.dlci is not None and not 1 <= args.dlci <= 63:
        parser.error("--dlci fora de 1–63")
    if args.cids and (args.handle is None or any(not 0x40 <= cid <= 0xFFFF for cid in args.cids)):
        parser.error("--cids requer --handle e dois CIDs dinâmicos válidos")
    options = dict(handle=args.handle, dlci=args.dlci, cids=args.cids)
    try:
        if args.captura == "-":
            result = decode(sys.stdin.buffer, **options)
        else:
            with open(args.captura, "rb") as source:
                result = decode(source, **options)
    except (OSError, ValueError, OverflowError) as exc:
        print(f"Erro: {exc}", file=sys.stderr)
        return 1
    if args.json:
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return 0
    for event in result["eventos"]:
        note = " (parcial)" if not event["completo"] else ""
        if "repeticao_de" in event:
            note = f" (repete {event['repeticao_de']})"
        print(f"{event['inicio_utc']} → {event['fim_utc']} {event['direcao']} "
              f"[sessão {event['sessao']}, HCI {event['handle']:#x}, DLCI {event['dlci']}] "
              f"{event['texto']!r}{note}")
    if not result["eventos"]:
        print("Nenhum texto RFCOMM encontrado com os filtros aplicados.")
    print("\nComando\tContagem\tPeríodo médio (s)")
    for item in result["comandos"]:
        seconds = item["periodo_medio_s"]
        period = "—" if seconds is None else f"{seconds:.6f}"
        print(f"{item['comando']}\t{item['contagem']}\t{period}")
    if result["avisos"]:
        print(f"Ocorrências na captura: {result['avisos']}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
