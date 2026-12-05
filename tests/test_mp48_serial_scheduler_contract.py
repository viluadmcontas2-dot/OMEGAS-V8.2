#!/usr/bin/env python3
from __future__ import annotations

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ENGINE = ROOT / "app/src/main/java/com/omegas/prohub/ecu/ResponseDrivenEcuEngine.kt"
SCHEDULER = ROOT / "app/src/main/java/com/omegas/prohub/ecu/Mp48SerialScheduler.kt"
USB = ROOT / "app/src/main/java/com/omegas/prohub/usb/UsbSerialManager.kt"


class Mp48SerialSchedulerContractTest(unittest.TestCase):
    def test_only_engine_owns_protocol_transaction_outside_usb_transport(self):
        offenders = []
        source_root = ROOT / "app/src/main/java/com/omegas/prohub"
        for path in source_root.rglob("*.kt"):
            if path.name in {"UsbSerialManager.kt", "ResponseDrivenEcuEngine.kt"}:
                continue
            if "protocolTransaction(" in path.read_text(encoding="utf-8"):
                offenders.append(path.relative_to(ROOT).as_posix())
        self.assertEqual([], offenders)

    def test_usb_clears_before_starting_io_and_uses_one_locked_queue(self):
        source = USB.read_text(encoding="utf-8")
        for method in ("open", "openRecoveredPort"):
            body = source.split(f"private fun {method}(", 1)[1].split("return try {", 1)[1].split("} catch", 1)[0]
            self.assertLess(body.index("clearReceiveBuffer()"), body.index("ioExecutor.submit("))
            self.assertEqual(1, body.count("clearReceiveBuffer()"))
        self.assertNotIn("rxSize", source)
        self.assertRegex(
            source,
            r"fun receive\([^\n]+ = rxLock\.withLock \{\s*ByteArray\(rxQueue\.size\.coerceAtMost\(maxBytes\)\.coerceAtLeast\(0\)\)",
        )
        self.assertRegex(source, r"fun clearReceiveBuffer\(\) = rxLock\.withLock \{\s*rxQueue\.clear\(\)")
        self.assertRegex(source, r"fun onNewData\([^\n]+\n[^\n]+\n\s*rxLock\.withLock \{[\s\S]+?rxQueue\.addLast")

    def test_known_clients_use_scheduler_fast_ack_and_final_readback_units(self):
        kwrite = (ROOT / "app/src/main/java/com/omegas/prohub/calibration/KWriteManager.kt").read_text(encoding="utf-8")
        kfactor = (ROOT / "app/src/main/java/com/omegas/prohub/calibration/KFactorManager.kt").read_text(encoding="utf-8")
        bridge = (ROOT / "app/src/main/java/com/omegas/prohub/autocal/AutoCalJavascriptBridge.kt").read_text(encoding="utf-8")
        self.assertNotIn("UsbSerialManager", kwrite)
        self.assertNotIn("UsbSerialManager", kfactor)
        self.assertNotIn("protocolTransaction(", bridge)
        self.assertRegex(
            kwrite,
            re.compile(r"serial\.unit\([\s\S]*?writeKCell\(", re.M),
        )
        self.assertIn("BATCH_CONFIRMED", kwrite)
        self.assertIn("conferência em segundo plano Mapa K", kwrite)
        direct_start = kwrite.index('reason = "escrita direta Mapa K"')
        readback_start = kwrite.index('reason = "conferência em segundo plano Mapa K"')
        self.assertLess(direct_start, readback_start)
        direct_unit_body = kwrite[direct_start:readback_start]
        self.assertIn("writeKCell(", direct_unit_body)
        self.assertNotIn("readRow(unit,", direct_unit_body)
        self.assertRegex(
            kfactor,
            re.compile(r"serial\.unit\([\s\S]*?writeFactor\(", re.M),
        )
        self.assertIn("conferência em segundo plano Curva K", kfactor)
        self.assertIn("conferência K factor", kfactor)
        curve_start = kfactor.index('reason = "escrita direta Curva K"')
        curve_end = kfactor.index("private fun readRawPoints(request:", curve_start)
        curve_unit_body = kfactor[curve_start:curve_end]
        self.assertIn("writeFactor(", curve_unit_body)
        self.assertGreaterEqual(curve_unit_body.count("readRawPoints(unit,"), 2)
        self.assertNotIn('reason = "escrita ACK K factor[', curve_unit_body)

    def test_engine_protects_telemetry_opportunity_and_definitive_mutation_wait(self):
        source = ENGINE.read_text(encoding="utf-8")
        self.assertIn("PriorityBlockingQueue<QueuedSerialWork>", source)
        self.assertIn("thenBy { it.sequence }", source)
        self.assertRegex(
            source,
            re.compile(r"runQueued\(queued\)[\s\S]*?queued\.telemetryAfter[\s\S]*?pollTelemetry\(\)", re.M),
        )
        self.assertIn("if (workClass == Mp48WorkClass.READ_ONLY)", source)
        self.assertIn("future.get(waitTimeoutMs.coerceAtLeast(250L), TimeUnit.MILLISECONDS)", source)
        self.assertIn("future.get()", source)



if __name__ == "__main__":
    unittest.main()