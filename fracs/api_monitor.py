"""Independent mTLS observer for launchd and the Swing status panel."""
from datetime import datetime, timezone
import http.client
import json
import logging
from logging.handlers import RotatingFileHandler
import os
from pathlib import Path
import re
import ssl
import sys
import time
from urllib.parse import urlsplit

from cryptography import x509


def secret(key):
    path = Path(os.environ[key])
    if (not path.is_absolute() or path.is_symlink() or not path.is_file()
            or path.stat().st_mode & 0o077 or path.stat().st_size > 4096):
        raise ValueError()
    return path.read_text().strip()


def days(cert):
    return (cert.not_valid_after_utc - datetime.now(timezone.utc)).days


def inspect():
    result = dict(api="DOWN", db="UNKNOWN", ai="UNKNOWN", days=None, age=None, instance=None)
    try:
        token = secret("REG_STATUS_TOKEN_FILE")
        if not re.fullmatch("[0-9a-f]{64}", token):
            raise ValueError()
        ca, cert = os.environ["REG_API_CA"], os.environ["REG_API_CERT"]
        result["days"] = min(days(c) for path in (ca, cert)
                             for c in x509.load_pem_x509_certificates(Path(path).read_bytes()))
        ctx = ssl.create_default_context(cafile=ca)
        ctx.load_cert_chain(cert, os.environ["REG_API_KEY"])
        conn = http.client.HTTPSConnection(os.environ["REG_API_HOST"], int(os.getenv("REG_API_PORT","8443")),
                                           context=ctx, timeout=5)
        try:
            conn.connect()
            server = x509.load_der_x509_certificate(conn.sock.getpeercert(True))
            result["days"] = min(result["days"], days(server))
            conn.request("GET", "/v1/status", headers={"Authorization":"Bearer "+token})
            response = conn.getresponse()
            if response.status != 200:
                result["api"] = "DENIED" if response.status == 403 else "ERROR"
                return result
            data = json.loads(response.read(2048))
            if (not isinstance(data, dict) or not re.fullmatch("[a-f0-9]{16}", data["instance"])
                    or type(data["age"]) is not int or data["age"] < 0
                    or any(data[k] not in ("OK","FAIL","WAIT","STALE") for k in ("db","ai"))):
                raise ValueError()
            result.update(api="OK", **{k:data[k] for k in ("db","ai","age","instance")})
        finally:
            conn.close()
    except ssl.SSLError:
        result["api"] = "TLS"
    except (KeyError, ValueError, TypeError, FileNotFoundError, PermissionError):
        result["api"] = "CONFIG"
    except (OSError, http.client.HTTPException):
        pass
    return result


def send(event):
    url = urlsplit(secret("REG_ALERT_URL_FILE"))
    if url.scheme != "https" or not url.hostname or url.username or url.fragment:
        raise ValueError()
    conn = http.client.HTTPSConnection(url.hostname, url.port or 443, timeout=5)
    try:
        conn.request("POST", url.path + ("?"+url.query if url.query else ""),
                     json.dumps({"text":"FRACS registration API | " + event}),
                     {"Content-Type":"application/json"})
        if not 200 <= conn.getresponse().status < 300:
            raise RuntimeError()
    finally:
        conn.close()


def evaluate(status, previous):
    problems = [k+"="+status[k] for k in ("api","db","ai") if status[k] not in ("OK","WAIT","UNKNOWN")]
    remaining = status["days"]
    for limit in (0, 1, 7, 14, 30):
        if remaining is not None and remaining <= limit:
            problems.append("certificate_days<="+str(limit))
            break
    instance = status["instance"] or previous.get("instance")
    restart = previous.get("instance") and instance != previous["instance"]
    if "WAIT" in (status["ai"],status["db"]):
        # Do not report recovery while the first startup checks are outstanding.
        problems.extend(k for k in previous.get("issues", [])
                        if k.startswith(("ai=", "db=")) and k not in problems)
        problems.append("PROBING")
    return {"issues": problems, "instance": instance}, bool(restart)


def observe(directory, status, log):
    path = directory/"state.json"
    try:
        old = json.loads(path.read_text())
    except (FileNotFoundError, ValueError):
        old = {}
    new, restart = evaluate(status, old)
    if new["issues"] == ["PROBING"] and not old.get("issues") and not restart:
        if not old:
            log.info("PROBING")
        return
    event = ("RESTART " if restart else "") + (" ".join(new["issues"]) or "HEALTHY")
    if restart or old.get("issues") != new["issues"]:
        log.info(event)
    # Retry failed notifications and remind every 24h while an issue persists.
    last = old.get("sent", 0)
    notify = (restart or old.get("retry") or old.get("issues", []) != new["issues"]
              or (new["issues"] and time.time()-last >= 86400))
    if notify and os.getenv("REG_ALERT_URL_FILE"):
        try:
            send(event)
            last = time.time()
        except Exception:
            new["retry"] = True
            log.error("ALERT_DELIVERY_FAILED")
    new["sent"] = last
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(new))
    os.replace(tmp, path)


def main():
    os.umask(0o077)
    if sys.argv[1:] == ["gui"]:
        status = inspect()
        print(" ".join(str(status[k]) for k in ("api","db","ai","days","age")))
        return
    directory = Path(os.environ["REG_MONITOR_DIR"])
    if not directory.is_absolute() or directory.is_symlink() or directory.stat().st_mode & 0o077:
        raise ValueError("Private monitor directory required")
    log = logging.getLogger("registration")
    log.setLevel(logging.INFO)
    handler = RotatingFileHandler(directory/"events.log", maxBytes=1_000_000, backupCount=5)
    handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(message)s"))
    log.addHandler(handler)
    if not os.getenv("REG_ALERT_URL_FILE"):
        log.warning("WEBHOOK_DISABLED")
    while True:
        observe(directory, inspect(), log)
        time.sleep(60)


if __name__ == "__main__":
    main()
