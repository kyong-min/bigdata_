"""Enrollment station. Only talks to the registration HTTPS endpoint."""
import base64
import hashlib
import http.client
import json
import os
import re
import ssl
import struct

if __package__:
    from . import duplicates, face_store
else:
    import duplicates, face_store


def call(action, body, ticket=""):
    if any(k.startswith("FACE_REGISTRY_") for k in os.environ):
        raise PermissionError("등록 단말에서 중앙 DB 설정을 제거하세요.")
    face_store.enrollment_access.require_admin()
    try:
        secret = face_store.registry.private_file(os.environ["REG_API_TOKEN_FILE"], 128).decode().strip()
        if not re.fullmatch("[0-9a-f]{64}", secret):
            raise ValueError("API 인증 정보 오류")
        context = ssl.create_default_context(cafile=os.environ["REG_API_CA"])
        context.load_cert_chain(os.environ["REG_API_CERT"], os.environ["REG_API_KEY"])
        conn = http.client.HTTPSConnection(os.environ["REG_API_HOST"],
            int(os.getenv("REG_API_PORT","8443")), context=context, timeout=40)
        try:
            conn.request("POST", "/v1/"+action, body,
                         {"Authorization":"Bearer "+secret, "X-Ticket":ticket})
            response = conn.getresponse()
            if response.status != 200:
                raise RuntimeError("등록 API 거부 (%d). 저장 결과가 불분명하면 중앙 이력을 확인하세요." % response.status)
            return json.loads(response.read(16*1024*1024))
        finally:
            conn.close()
    except (KeyError, OSError, http.client.HTTPException) as exc:
        raise RuntimeError("등록 API 설정 또는 연결 실패. 중앙 등록 상태를 확인하세요.") from exc


def start(emp):
    data = call("start", emp.encode("ascii"))
    if data["employee"][0] != emp or not re.fullmatch("N([ESM]N){4}", data["poses"]):
        raise ValueError("등록 요청 불일치")
    return data


def review(started, frames):
    if len(frames) != 9 or any(f.shape != frames[0].shape for f in frames):
        raise ValueError("촬영 구성이 변경되었습니다.")
    body = struct.pack(">HH", *frames[0].shape[:2]) + b"".join(f.tobytes() for f in frames)
    return call("review", body, started["token"])


def publish(path, result, jpeg):
    face_store.enrollment_access.require_admin()
    reviews = result["reviews"]
    if reviews:
        matches = [duplicates.Candidate(r["employee"], r["score"], r["branch"]) for r in reviews]
        photos = {r["employee"]: r["photo"] for r in reviews}
        duplicates.review(path.stem, jpeg, matches, lambda emp: base64.b64decode(photos[emp], validate=True))
    with duplicates.exclusive(path.parent):
        before = face_store._snapshot(path.parent)
        local = {}
        for name in before:
            old = path.parent / name
            if name.lower() == path.name.lower() or old.suffix != ".face":
                raise ValueError("기존 등록 파일 또는 이관 대상을 확인하세요.")
            local[old.stem] = hashlib.sha256(face_store.decrypt(old)).hexdigest()
        approval = dict(badge=True, clear=True, reviewed=[r["employee"] for r in reviews], local=local)

        def commit():
            saved = call("commit", json.dumps(approval).encode(), result["token"])
            if saved.get("saved") is not True:
                raise RuntimeError("등록 결과를 확인할 수 없습니다.")
        face_store._publish(path, jpeg, before, commit)
