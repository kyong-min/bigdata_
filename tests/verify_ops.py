"""Temporary loopback only. Run inside registry_mysql.sh after fixture enrollment."""
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import time
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]/"fracs"))
import api_monitor
import api_health


def run(root):
    assert os.environ["FACE_REGISTRY_DB"]=="fracs_registry_test"
    assert os.environ["FACE_REGISTRY_HOST"]=="127.0.0.1"
    os.umask(0o077)
    with socket.socket() as sock:
        sock.bind(("127.0.0.1",0))
        port = str(sock.getsockname()[1])
    (root/"status").write_text(secrets.token_hex(32))
    base = {k:v for k,v in os.environ.items() if not k.startswith(("FACE_", "REG_", "MYSQL_", "EMPLOYEE_DB_"))}
    base.update(REG_API_PORT=port, REG_STATUS_TOKEN_FILE=str(root/"status"))
    def credentials(name):
        return dict(REG_API_CA=str(root/"ca.crt"),REG_API_CERT=str(root/(name+".crt")),
                    REG_API_KEY=str(root/(name+".key")))
    observer = dict(base, REG_API_HOST="127.0.0.1", **credentials("client"))
    server = dict(base, REG_API_ACCOUNTS=str(root/"accounts"),REG_API_BIND="127.0.0.1",
                  **credentials("server"))
    for key in ("FACE_REGISTRY_HOST","FACE_REGISTRY_PORT","FACE_REGISTRY_DB","FACE_REGISTRY_KEY_FILE"):
        server[key] = os.environ[key]
    def probe():
        with patch.dict(os.environ, observer, clear=True):
            return api_monitor.inspect()
    previous = None
    for failure in (False, True, False):
        env = server.copy()
        if failure:
            env["FACE_REGISTRY_DB"]="fracs_missing_test"
        with subprocess.Popen([sys.executable,"fracs/registration_api.py"],env=env) as proc:
            try:
                for _ in range(120):
                    assert proc.poll() is None
                    status = probe()
                    if status["ai"]=="OK" and status["db"]!="WAIT":
                        break
                    time.sleep(.2)
                assert status["api"]=="OK" and status["days"]==0, status
                assert status["ai"]=="OK" and status["db"]==("FAIL" if failure else "OK"), status
                assert previous!=status["instance"]
                previous=status["instance"]
                if failure:
                    proc.kill()
                else:
                    if not (root/"classes").exists():
                        jdk = Path(subprocess.check_output(["/usr/libexec/java_home","-v","24"],text=True).strip())/"bin"
                        subprocess.run([jdk/"javac","--release","21","-d",root/"classes",
                            "src/admin/ApiStatus.java","src/admin/ApiStatusTest.java"],check=True)
                        subprocess.run([jdk/"java","-Djava.awt.headless=true","-cp",root/"classes",
                            "admin.ApiStatusTest"],env=observer,check=True,timeout=25)
                    with patch.dict(os.environ, dict(observer,REG_STATUS_TOKEN_FILE=str(root/"token")),clear=True):
                        assert api_monitor.inspect()["api"]=="DENIED"
            finally:
                if proc.poll() is None:
                    proc.terminate()
                proc.wait(timeout=10)
        assert probe()["api"]=="DOWN"
    print("PASS real DB/AI checks, DB failure, certificate warning, status authorization, offline and restart")


if __name__=="__main__":
    run(Path(sys.argv[1]))
