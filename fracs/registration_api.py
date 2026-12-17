"""Single-process TLS registration service. Credentials never come from request fields."""
import asyncio
import base64
from contextlib import asynccontextmanager
from dataclasses import dataclass
import hashlib
import json
import os
import re
import secrets
import ssl
import struct
import time

import numpy as np
from fastapi import FastAPI, HTTPException, Request
from starlette.concurrency import run_in_threadpool

if __package__:
    from . import registry, duplicates, enrollment, identity, face_store, api_health
    from .face_common import is_valid_employee_id
else:
    import registry, duplicates, enrollment, identity, face_store, api_health
    from face_common import is_valid_employee_id

async def expire():
    while True:
        await asyncio.sleep(5)
        async with gate:
            for token, ticket in list(pending.items()):
                if ticket.deadline <= time.monotonic():
                    del pending[token]


@asynccontextmanager
async def lifespan(app):
    tasks = [asyncio.create_task(expire())]
    if os.environ.get("REG_STATUS_TOKEN_FILE"):
        tasks.append(asyncio.create_task(api_health.refresh()))
    try:
        yield
    finally:
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)
        pending.clear()


app = FastAPI(lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)
gate = asyncio.Lock()
MAX_BYTES = 4 + 9*720*720*3


@dataclass
class Ticket:
    account: tuple
    employee: tuple
    poses: str
    deadline: float
    jpeg: bytes = b""
    snapshot: tuple = ()
    candidates: tuple = ()


pending = {}


def authorize(header):
    if not re.fullmatch(r"Bearer [0-9a-f]{64}", header):
        raise HTTPException(401)
    digest = hashlib.sha256(header[7:].encode()).hexdigest()
    accounts = json.loads(registry.private_file(os.environ["REG_API_ACCOUNTS"], 262144))
    entry = accounts.get(digest)
    if not entry or not re.fullmatch(r"api_[A-Za-z0-9_]{1,28}", entry[0]) or not entry[1]:
        raise HTTPException(403)
    return tuple(entry)


def issue(ticket, lifetime):
    now = time.monotonic()
    for key, old in list(pending.items()):
        if old.deadline <= now or old.account == ticket.account:
            del pending[key]
    if len(pending) >= 64:
        raise HTTPException(429)
    token = secrets.token_hex(32)
    ticket.deadline = now + lifetime
    pending[token] = ticket
    return token


def consume(account, token, review):
    ticket = pending.get(token)
    if not ticket or ticket.account != account or bool(ticket.jpeg) != review:
        raise HTTPException(403)
    del pending[token]
    if time.monotonic() >= ticket.deadline:
        raise HTTPException(410)
    return ticket


def verify_frames(poses, body):
    h, w = struct.unpack(">HH", body[:4])
    if not 120 <= min(h,w) <= max(h,w) <= 720 or len(body) != 4+9*h*w*3:
        raise ValueError("frame size")
    frames = np.frombuffer(body, dtype=np.uint8, offset=4).reshape(9,h,w,3)
    capture = enrollment.Capture()
    capture.poses = poses
    with enrollment.liveness.open_model() as model:
        for frame in frames:
            if capture.accept(model, frame) is not None:
                raise ValueError("capture")
    return capture.jpeg


def compare(db, jpeg):
    vector = identity.reference(face_store.decode(jpeg))
    matches = duplicates.compare(vector, db.gallery())
    if matches and matches[0].score >= identity.THRESHOLD:
        raise HTTPException(409, "동일인 의심으로 등록이 차단됐습니다.")
    if len(matches) > 8:
        raise HTTPException(409, "검토 대상이 많습니다. 관리자에게 문의하세요.")
    return vector, matches


def b64(data):
    return base64.b64encode(data).decode("ascii")


def process(account, action, token, body):
    if action == "start":
        emp = body.decode("ascii")
        if not is_valid_employee_id(emp):
            raise ValueError()
        with registry.session(account) as db:
            if any(old.lower() == emp.lower() for old in db.rows):
                raise HTTPException(409, "이미 등록된 사번입니다.")
            info = db.employee(emp)
            ticket = Ticket(account, info, enrollment.Capture().poses, 0)
            return dict(token=issue(ticket, 75), employee=info, poses=ticket.poses)

    ticket = consume(account, token, action == "commit")
    emp = ticket.employee[0]
    if action == "review":
        ticket.jpeg = verify_frames(ticket.poses, body)
    with registry.session(account) as db:
        if db.employee(emp) != ticket.employee or any(e.lower() == emp.lower() for e in db.rows):
            raise HTTPException(409)
        snapshot = tuple(sorted((k,v[1]) for k,v in db.rows.items()))
        vector, matches = compare(db, ticket.jpeg)
        candidates = tuple(m.employee for m in matches)
        if action == "review":
            ticket.snapshot, ticket.candidates = snapshot, candidates
            reviews = [dict(employee=m.employee, branch=db.rows[m.employee][0],
                            score=m.score, photo=b64(db.photo(m.employee))) for m in matches]
            return dict(token=issue(ticket, 300), jpeg=b64(ticket.jpeg), reviews=reviews)
        approval = json.loads(body)
        if not isinstance(approval, dict):
            raise HTTPException(400)
        local = approval.pop("local", None)
        if not isinstance(local, dict):
            raise HTTPException(400)
        for old, digest in local.items():
            if (old not in db.rows or db.rows[old][0] != db.branch
                    or hashlib.sha256(db.photo(old)).hexdigest() != digest):
                raise HTTPException(409, "지점 파일과 중앙 자료가 다릅니다.")
        if (snapshot != ticket.snapshot or candidates != ticket.candidates
                or approval != dict(badge=True, clear=True, reviewed=list(candidates))
                or approval["badge"] is not True or approval["clear"] is not True):
            raise HTTPException(409)
        db.commit(emp, ticket.jpeg, vector, matches, ticket.employee)
        return {"saved": True}


@app.get("/v1/status")
async def status(request: Request):
    path = os.getenv("REG_STATUS_TOKEN_FILE")
    if not path or request.url.scheme != "https":
        raise HTTPException(404)
    try:
        token = registry.private_file(path, 128).strip()
    except (ValueError, OSError):
        raise HTTPException(503) from None
    supplied = request.headers.get("authorization", "").encode()
    if not re.fullmatch(rb"[a-f0-9]{64}", token) or not secrets.compare_digest(supplied, b"Bearer " + token):
        raise HTTPException(403)
    from fastapi.responses import JSONResponse
    return JSONResponse(api_health.report(), headers={"Cache-Control": "no-store"})


@app.post("/v1/{action}")
async def register(action: str, request: Request):
    try:
        if request.url.scheme != "https" or action not in ("start","review","commit"):
            raise HTTPException(404)
        account = authorize(request.headers.get("authorization",""))
        limit = {"start":20, "review":MAX_BYTES, "commit":2*1024*1024}[action]
        size = int(request.headers.get("content-length","0"))
        if not 0 < size <= limit or "transfer-encoding" in request.headers:
            raise HTTPException(413)
        if gate.locked():
            raise HTTPException(429)
        # OpenCV's cached detector has mutable input size. Serialize inference and tickets.
        async with gate:
            body = await asyncio.wait_for(request.body(), timeout=20)
            if len(body) != size:
                raise HTTPException(400)
            return await run_in_threadpool(process, account, action,
                                           request.headers.get("x-ticket",""), body)
    except HTTPException:
        raise
    except (ValueError, PermissionError, struct.error):
        raise HTTPException(422, "인사 정보, 권한 또는 촬영 검증 실패") from None
    except Exception:
        raise HTTPException(503, "등록 서비스를 확인하세요.") from None


if __name__ == "__main__":
    import uvicorn
    uvicorn.run(app, host=os.getenv("REG_API_BIND","127.0.0.1"),
                port=int(os.getenv("REG_API_PORT","8443")), workers=1, access_log=False,
                proxy_headers=False, limit_concurrency=16, ws="none",
                ssl_certfile=os.environ["REG_API_CERT"], ssl_keyfile=os.environ["REG_API_KEY"],
                ssl_ca_certs=os.environ["REG_API_CA"], ssl_cert_reqs=ssl.CERT_REQUIRED)
