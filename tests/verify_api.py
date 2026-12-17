"""Disposable mTLS integration. Only successful webcam footage is substituted."""
import base64
import hashlib
import http.client
import json
import os
from pathlib import Path
import secrets
import socket
import ssl
import subprocess
import sys
import threading
import time
import zipfile

import cv2
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]/"fracs"))
import registration_client as station


def reject(action, status):
    try:
        action()
    except RuntimeError as exc:
        assert str(status) in str(exc), str(exc)
        return
    raise AssertionError("expected rejection")


def client(root):
    assert not any(k.startswith("FACE_REGISTRY_") for k in os.environ)
    ctx = ssl.create_default_context(cafile=os.environ["REG_API_CA"])
    conn = http.client.HTTPSConnection("127.0.0.1", int(os.environ["REG_API_PORT"]), context=ctx,timeout=4)
    try:
        conn.request("POST","/v1/start",b"F")
        conn.getresponse()
    except (ssl.SSLError,ConnectionError,http.client.RemoteDisconnected):
        pass
    else:
        raise AssertionError("client certificate missing")
    finally:
        conn.close()
    token = Path(os.environ["REG_API_TOKEN_FILE"])
    valid = token.read_bytes()
    token.write_text("0"*64)
    reject(lambda:station.start("F"),403)
    token.write_bytes(valid)
    first = station.start("F")
    reject(lambda:station.call("review",b"bad",first["token"]),422)
    reject(lambda:station.call("review",b"bad",first["token"]),403)
    reject(lambda:station.call("commit",b"{}",station.start("F")["token"]),403)
    blank = np.zeros((240,320,3),np.uint8)
    started = station.start("F")
    reject(lambda:station.review(started,[blank]*9),422)
    reject(lambda:station.call("review",b"duplicate",station.start("F")["token"]),409)
    print("PASS mTLS, invalid credential, malformed capture, ticket replay, skipped review, duplicate")
    def review():
        return station.call("review",b"fixture",station.start("F")["token"])
    bad = review()
    reject(lambda:station.call("commit",b'{"local":{},"badge":false}',bad["token"]),409)
    result = review()
    assert not result["reviews"]
    path = root/"station"/"F.face"
    path.parent.mkdir()
    jpeg = base64.b64decode(result["jpeg"])
    station.publish(path,result,jpeg)
    assert station.face_store.decrypt(path)==jpeg
    reject(lambda:station.call("commit",b"{}",result["token"]),403)
    reject(lambda:station.start("F"),409)
    print("PASS API-only station, encrypted publication, duplicate ID and commit replay")


def run(root):
    import uvicorn
    import registration_api as api
    assert os.environ["FACE_REGISTRY_DB"]=="fracs_registry_test"
    assert os.environ["FACE_REGISTRY_HOST"]=="127.0.0.1"
    token = secrets.token_hex(32)
    (root/"token").write_text(token)
    (root/"local").write_bytes(os.urandom(32))
    (root/"accounts").write_text(json.dumps({hashlib.sha256(token.encode()).hexdigest():
                                              ["api_east", str(root/"dbpw")]}))
    os.environ["REG_API_ACCOUNTS"] = str(root/"accounts")
    with zipfile.ZipFile("output/att_faces.zip") as archive:
        def sample(i):
            image = cv2.imdecode(np.frombuffer(archive.read(f"s{i}/1.pgm"),np.uint8),1)
            return cv2.imencode(".jpg",cv2.resize(image,(200,200)))[1].tobytes()
        duplicate = sample(20)
        with api.registry.session(("api_east",str(root/"dbpw"))) as db:
            gallery = list(db.gallery())
            fresh = next(j for j in map(sample,range(6,40))
                         if not api.duplicates.compare(api.identity.reference(api.face_store.decode(j)),gallery))
    real = api.verify_frames
    def fixture(poses, body):
        if body == b"fixture":
            return fresh
        if body == b"duplicate":
            return duplicate
        return real(poses,body)
    api.verify_frames = fixture
    with socket.socket() as sock:
        sock.bind(("127.0.0.1",0))
        config = uvicorn.Config(api.app, ssl_certfile=str(root/"server.crt"),
            ssl_keyfile=str(root/"server.key"), ssl_ca_certs=str(root/"ca.crt"),
            ssl_cert_reqs=ssl.CERT_REQUIRED, proxy_headers=False, ws="none", access_log=False)
        server = uvicorn.Server(config)
        thread = threading.Thread(target=server.run,kwargs={"sockets":[sock]},daemon=True)
        thread.start()
        try:
            for _ in range(100):
                if server.started:
                    break
                time.sleep(.05)
            assert server.started
            env = {k:v for k,v in os.environ.items() if not k.startswith(("FACE_", "REG_API_", "MYSQL_"))}
            env.update(REG_API_HOST="127.0.0.1", REG_API_PORT=str(sock.getsockname()[1]),
                       REG_API_TOKEN_FILE=str(root/"token"), REG_API_CERT=str(root/"client.crt"),
                       REG_API_KEY=str(root/"client.key"),REG_API_CA=str(root/"ca.crt"),
                       FACE_KEY_FILE=str(root/"local"))
            subprocess.run([sys.executable,__file__,str(root),"client"],env=env,check=True,timeout=45)
        finally:
            server.should_exit=True
            thread.join(5)


if __name__ == "__main__":
    os.umask(0o077)
    (client if len(sys.argv)==3 else run)(Path(sys.argv[1]).resolve())
