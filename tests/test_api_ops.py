import json
from pathlib import Path
import plistlib
import tempfile
import unittest
from unittest.mock import Mock, patch

from fracs import api_monitor as monitor, api_health, launch_jobs


class Operations(unittest.TestCase):
    @patch.dict("os.environ", REG_ALERT_URL_FILE="/fake")
    @patch.object(monitor, "send")
    def test_outage_recovery_restart_and_retry(self, send):
        with tempfile.TemporaryDirectory() as tmp:
            log = Mock()
            status = dict(api="OK",db="OK",ai="OK",days=40,instance="a")
            def update(**changes):
                status.update(changes)
                monitor.observe(Path(tmp),status,log)
            update()
            send.assert_not_called()
            update(days=30)
            update()
            send.assert_called_once_with("certificate_days<=30")
            update(days=7)
            send.assert_called_with("certificate_days<=7")
            update(days=50, db="FAIL")
            send.assert_called_with("db=FAIL")
            update(db="OK",ai="FAIL")
            send.assert_called_with("ai=FAIL")
            update(api="DOWN",ai="UNKNOWN",db="UNKNOWN",instance=None)
            send.assert_called_with("api=DOWN")
            update(api="OK",instance="b",ai="OK",db="OK")
            send.assert_called_with("RESTART HEALTHY")
            send.side_effect = OSError()
            update(db="FAIL")
            log.error.assert_called_once_with("ALERT_DELIVERY_FAILED")
            send.side_effect = None
            update()
            send.assert_called_with("db=FAIL")
            update(db="OK")
            send.assert_called_with("HEALTHY")

    def test_plist(self):
        config = json.loads(Path("DB/launchd.example.json").read_text())
        jobs = list(launch_jobs.jobs(config))
        self.assertEqual(len(jobs), 2)
        for job in jobs:
            self.assertTrue(job["KeepAlive"] and job["RunAtLoad"])
            self.assertEqual(plistlib.loads(plistlib.dumps(job)),job)
            self.assertNotEqual(job["UserName"],"root")
        config["monitor"]["env"]["FACE_REGISTRY_PASSWORD"]="test"
        with self.assertRaises(ValueError):
            list(launch_jobs.jobs(config))

    def test_stale(self):
        with patch.object(api_health, "updated", 0), patch.object(api_health.time, "monotonic",return_value=130):
            self.assertEqual(api_health.report()["db"],"STALE")

    @patch.object(monitor.http.client, "HTTPSConnection")
    @patch.object(monitor, "secret", return_value="https://example.invalid/event")
    def test_webhook_status_handling(self, secret, connection):
        conn = connection.return_value
        conn.getresponse.return_value.status = 204
        monitor.send("ai=FAIL")
        self.assertEqual(conn.request.call_args.args[:2], ("POST", "/event"))
        self.assertIn("ai=FAIL", json.loads(conn.request.call_args.args[2])["text"])
        conn.getresponse.return_value.status = 302
        with self.assertRaises(RuntimeError):
            monitor.send("test")
        secret.return_value = "http://example.invalid/"
        with self.assertRaises(ValueError):
            monitor.send("test")

    def test_no_premature_recovery(self):
        state = dict(api="OK",db="WAIT",ai="WAIT",days=40,instance="new")
        result, restart = monitor.evaluate(state, {"issues":["db=FAIL"],"instance":"old"})
        self.assertTrue(restart)
        self.assertIn("db=FAIL", result["issues"])
        self.assertIn("PROBING", result["issues"])
